package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.history_block_day_cd
import app.milestone.resources.history_block_done_cd
import app.milestone.resources.history_block_lighter
import app.milestone.resources.history_block_planned_cd
import app.milestone.resources.history_block_row
import app.milestone.resources.history_block_row_cd
import app.milestone.resources.history_block_row_empty_cd
import app.milestone.resources.history_block_show_all
import app.milestone.resources.history_block_show_fewer
import app.milestone.resources.history_block_title
import app.milestone.resources.history_block_week
import app.milestone.resources.history_last_7_days_empty
import app.milestone.resources.history_set_count
import app.milestone.resources.history_weeks_title
import app.milestone.resources.main_stat_running
import app.milestone.resources.main_stat_sets
import app.milestone.resources.main_stat_tonnage
import app.milestone.resources.main_unit_klb
import app.milestone.resources.main_unit_sets
import app.milestone.resources.main_unit_t
import app.milestone.resources.trace_kind_lift
import app.milestone.resources.trace_kind_run
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// The top of History: what the last seven days hold, and the training block (or the
// last weeks) as a row per week.

/** What was logged today and on the six days before it, in the user's zone. A run counts
 *  by its start ([runDaySec]), as everywhere else that dates it. */
internal class LastSevenDays(val sets: Int, val liftKg: Double, val runs: Int, val runKm: Double)

internal fun lastSevenDays(lifts: List<LiftResultView>, runs: List<RunResultView>, today: Long, zone: TimeZone): LastSevenDays {
    val windowStart = LocalDate.fromEpochDays(today - 6).atStartOfDayIn(zone).epochSeconds
    val weekLifts = lifts.filter { it.observed_at >= windowStart }
    val weekRuns = runs.filter { runDaySec(it) >= windowStart }
    return LastSevenDays(weekLifts.size, weekLifts.sumOf { it.tonnage_kg }, weekRuns.size, weekRuns.sumOf { it.distance_km })
}

/**
 * The last seven days as large figures, the run distance first, each over its mark
 * and what it counts. Work without weight shows its set count. A side the user trains
 * ([showRuns], [showLifts]) but did not do reads "—"; a quiet week is one line.
 */
@Composable
internal fun WeekFigures(week: LastSevenDays, showLifts: Boolean, showRuns: Boolean, weightUnit: WeightUnit, distanceUnit: DistanceUnit) {
    if (week.sets == 0 && week.runs == 0) {
        Text(stringResource(Res.string.history_last_7_days_empty), color = OnBgMuted, style = Type.Body)
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.Screen.dp)) {
        if (showRuns) {
            val km = week.runKm.takeIf { it > 0.0 }
            WeekFigure(
                km?.let { formatFixed(metersToDisplay(it * 1000.0, distanceUnit), 1) },
                distanceUnit.distanceLabel, TraceKind.Run, stringResource(Res.string.main_stat_running), Modifier.weight(1f),
            )
        }
        if (showLifts) {
            if (week.liftKg > 0.0 || week.sets == 0) {
                // Metric tonnes for kg, thousands of pounds for lb: a week's total in
                // pounds runs to six digits.
                val lb = weightUnit == WeightUnit.Lb
                val thousands = (if (lb) kgToLb(week.liftKg) else week.liftKg) / 1000.0
                WeekFigure(
                    thousands.takeIf { it > 0.0 }?.let { formatFixed(it, 1) },
                    stringResource(if (lb) Res.string.main_unit_klb else Res.string.main_unit_t),
                    TraceKind.Lift, stringResource(Res.string.main_stat_tonnage), Modifier.weight(1f), glossaryKey = "tonnage",
                )
            } else {
                WeekFigure(
                    "${week.sets}", pluralStringResource(Res.plurals.main_unit_sets, week.sets),
                    TraceKind.Lift, stringResource(Res.string.main_stat_sets), Modifier.weight(1f),
                )
            }
        }
    }
}

/** One figure of [WeekFigures]; null for nothing logged. A traversal group, so
 *  TalkBack reads figure and label together before the next figure. */
@Composable
private fun WeekFigure(value: String?, unit: String, kind: TraceKind, label: String, modifier: Modifier, glossaryKey: String? = null) {
    val ink = rememberTraceInk(BgTop)
    Column(modifier.traversalGroup(), verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
        FigureText(value ?: EmptyValuePlaceholder, Type.FigureMd, unit = unit.takeIf { value != null }, color = if (value == null) OnBgFaint else OnBgBody)
        Row(
            // The height of the "?", so the labels of both figures share a line.
            Modifier.heightIn(min = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp),
        ) {
            Canvas(Modifier.size(12.dp)) { drawDisc(center, 5 * density, 0f, ink.of(kind), ink.ground, ink.square(kind)) }
            Text(label, color = OnBgMuted, style = Type.Caption, modifier = Modifier.weight(1f, fill = false))
            glossaryKey?.let { GlossaryInfo(it) }
        }
    }
}

/** Rows shown without a plan, and of a long block until all are asked for. */
internal const val ShownWeeks = 6
/** A block up to this long is never folded. */
private const val FoldWeeksAbove = 8

/**
 * The last [count] weeks from logged sessions alone, oldest first, in the shape the
 * core sends a block's weeks. Empty when none of them has a session.
 */
internal fun loggedWeeks(
    sessions: List<LiftSession>,
    runs: List<RunResultView>,
    today: Long,
    zone: TimeZone,
    unit: DistanceUnit,
    count: Int = ShownWeeks,
): List<WeekTraceView> {
    val thisMonday = mondayOf(today)
    val first = thisMonday - (count - 1) * 7L
    val sets = HashMap<Long, Int>()
    for (s in sessions) {
        val day = s.epochDay ?: continue
        if (day in first..today) sets[day] = s.sets.size
    }
    val runsByDay = runs.groupBy { runLocalDay(it, zone) }.filterKeys { it != null && it in first..today }
    if (sets.isEmpty() && runsByDay.isEmpty()) return emptyList()
    return (0 until count).map { w ->
        val monday = first + w * 7L
        val days = (monday..monday + 6).map { day ->
            DayTraceView(
                epoch_day = day,
                done = listOfNotNull(
                    sets[day]?.let { WorkView(WorkKind.Lift, sets = it) },
                    runsByDay[day]?.let { r -> WorkView(WorkKind.Run, km = r.sumOf { it.distance_km }, minutes = r.sumOf { it.duration_min }) },
                ),
            )
        }
        val km = days.sumOf { d -> d.done.sumOf { it.km } }
        WeekTraceView(
            monday_epoch_day = monday,
            current = monday == thisMonday,
            done_label = if (km > 0.0) "${trimDecimal(metersToDisplay(km * 1000.0, unit))} ${unit.distanceLabel}" else "",
            days = days,
        )
    }
}

private fun PlannedSessionView.kind() = if (session_type.discipline == SessionDiscipline.Run) TraceKind.Run else TraceKind.Lift

private fun WorkKind.trace() = if (this == WorkKind.Run) TraceKind.Run else TraceKind.Lift

/** The session of [day] that is still ahead: planned, not finished, and with nothing
 *  of its kind logged that day. */
private fun openPlan(day: DayTraceView): TraceKind? {
    val p = day.planned ?: return null
    if (p.status == SessionStatus.Done || p.status == SessionStatus.DoneLighter) return null
    return p.kind().takeIf { kind -> day.done.none { it.kind.trace() == kind } }
}

/** The size of a mark that is still ahead: the core knows no distance for a run in a
 *  later week, so every outline is one size. */
private const val PlannedSize = 0.25f

/** The days of [weeks] as marks, sets and distances each beside the longest shown
 *  (time where a run has no distance). */
internal fun blockMarks(weeks: List<WeekTraceView>): List<List<List<BlockSession>>> {
    val done = weeks.flatMap { w -> w.days.flatMap { it.done } }
    val maxSets = done.maxOfOrNull { it.sets } ?: 0
    val maxKm = done.maxOfOrNull { it.km } ?: 0.0
    val maxMin = done.maxOfOrNull { it.minutes } ?: 0.0
    fun size(w: WorkView): Double = when {
        w.kind == WorkKind.Lift -> w.sets.toDouble() / maxSets.coerceAtLeast(1)
        w.km > 0.0 -> w.km / maxKm
        maxMin > 0.0 -> w.minutes / maxMin
        else -> 0.0
    }
    return weeks.map { w ->
        w.days.map { day ->
            day.done.map { BlockSession(it.kind.trace(), size(it).toFloat(), done = true) } +
                listOfNotNull(openPlan(day)?.let { BlockSession(it, PlannedSize, done = false) })
        }
    }
}

/**
 * The training block ([block]) as [BlockRows], or the [logged] weeks when there is no
 * plan. A block longer than [FoldWeeksAbove] weeks opens on the [ShownWeeks] around
 * this one. [onOpenDay] gets the epoch day of a tapped day with a done session.
 */
@Composable
internal fun BlockSection(block: BlockView?, logged: List<WeekTraceView>, unit: DistanceUnit, onOpenDay: (Long) -> Unit) {
    val all = block?.weeks ?: logged
    if (all.isEmpty()) return
    var unfolded by rememberSaveable { mutableStateOf(false) }
    val folds = all.size > FoldWeeksAbove
    val weeks = remember(all, unfolded) {
        if (!folds || unfolded) {
            all
        } else {
            val from = (all.indexOfFirst { it.current } - 2).coerceIn(0, all.size - ShownWeeks)
            all.subList(from, from + ShownWeeks)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        if (block != null) {
            SectionTitle(stringResource(Res.string.history_block_title), stringResource(Res.string.history_block_week, block.week, block.weeks_total))
        } else {
            SectionTitle(stringResource(Res.string.history_weeks_title, all.size))
        }
        val marks = remember(weeks) { blockMarks(weeks) }
        val rows = weeks.mapIndexed { i, w -> blockRow(w, marks[i], unit) }
        BlockRows(rows) { week, day -> onOpenDay(weeks[week].days[day].epoch_day) }
        if (folds) {
            TextAction(
                if (unfolded) stringResource(Res.string.history_block_show_fewer) else stringResource(Res.string.history_block_show_all, all.size),
                onClick = { unfolded = !unfolded },
                modifier = Modifier.offset(x = -TextActionInset),
            )
        }
    }
}

@Composable
private fun blockRow(w: WeekTraceView, marks: List<List<BlockSession>>, unit: DistanceUnit): BlockWeek {
    val locale = currentAppLocale()
    val dates = remember(locale) { localizedDayFormatter("MMMd", locale) }
    val monday = dates.formatEpochDay(w.monday_epoch_day)
    val number = w.number
    val sets = w.days.sumOf { d -> d.done.sumOf { it.sets } }
    val total = when {
        w.done_label.isNotEmpty() -> w.done_label
        sets > 0 -> pluralStringResource(Res.plurals.history_set_count, sets, sets)
        // A week ahead states when it starts.
        number != null && w.attempts == 0 -> monday
        else -> EmptyValuePlaceholder
    }
    return BlockWeek(
        label = when {
            number == null -> monday
            w.lighter -> stringResource(Res.string.history_block_lighter)
            else -> stringResource(Res.string.history_block_row, number)
        },
        total = total,
        spoken = blockRowSpoken(w, monday, unit),
        days = marks,
        current = w.current,
    )
}

/** "Week of Dec 14: 3 of 5 sessions done, Monday Run 8 kilometers, Friday Lift planned". */
@Composable
private fun blockRowSpoken(w: WeekTraceView, monday: String, unit: DistanceUnit): String {
    val res = currentResources()
    val locale = currentAppLocale()
    return remember(w, monday, unit, res, locale) {
        fun kind(k: TraceKind) = res.getString(if (k == TraceKind.Run) Res.string.trace_kind_run else Res.string.trace_kind_lift)
        val days = w.days.flatMapIndexed { i, day ->
            val name = weekdayName(DayOfWeek(i + 1), WeekdayWidth.Full, locale)
            val done = day.done.map {
                val size = when {
                    it.kind == WorkKind.Lift -> res.getQuantityString(Res.plurals.history_set_count, it.sets, it.sets)
                    it.km > 0.0 -> spokenDistance(res, trimDecimal(metersToDisplay(it.km * 1000.0, unit)), unit)
                    else -> it.label
                }
                res.getString(Res.string.history_block_day_cd, name, kind(it.kind.trace()), size).trim()
            }
            done + listOfNotNull(
                openPlan(day)?.let { res.getString(Res.string.history_block_day_cd, name, kind(it), res.getString(Res.string.history_block_planned_cd)) },
            )
        }
        val counted = if (w.sessions_planned > 0) {
            listOf(res.getString(Res.string.history_block_done_cd, w.sessions_done, w.sessions_planned))
        } else {
            emptyList()
        }
        val facts = (counted + days).ifEmpty { listOf(res.getString(Res.string.history_block_row_empty_cd)) }
        res.getString(Res.string.history_block_row_cd, monday, facts.joinToString(", "))
    }
}
