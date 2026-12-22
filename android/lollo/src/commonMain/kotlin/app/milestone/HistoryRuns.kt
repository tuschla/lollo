package app.milestone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.history_bar_is_day
import app.milestone.resources.history_bar_is_week
import app.milestone.resources.history_best_effort_open
import app.milestone.resources.history_effort_value
import app.milestone.resources.history_exercise_open
import app.milestone.resources.history_longest_run
import app.milestone.resources.history_progress_days
import app.milestone.resources.history_progress_overline
import app.milestone.resources.history_progress_weeks
import app.milestone.resources.history_records
import app.milestone.resources.history_records_show_all
import app.milestone.resources.history_row_join
import app.milestone.resources.history_run_weekday
import app.milestone.resources.main_run
import app.milestone.resources.main_set
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

/**
 * The run's title: the user's own run-type tag when set ("Tempo run"), so the title
 * always matches the RUN TYPE chip in its detail; else the local weekday it started
 * ("Tuesday run"), so an untagged list doesn't repeat one name; else "Run" for an
 * undated row. User data and a clock reading only: no coaching judgment.
 */
@Composable
internal fun runTitle(r: RunResultView): String = runTitle(r.workout_type, r.started_at)

/** [runTitle] of a run of type [type] that started at [startedAt] (unix seconds, 0 undated). */
@Composable
internal fun runTitle(type: WorkoutType?, startedAt: Long): String {
    type?.let { return stringResource(it.labels.title) }
    if (startedAt <= 0L) return stringResource(Res.string.main_run)
    val weekday = weekdayName(
        Instant.fromEpochSeconds(startedAt).toLocalDateTime(TimeZone.currentSystemDefault()).dayOfWeek,
        WeekdayWidth.Full,
        currentAppLocale(),
    )
    return stringResource(Res.string.history_run_weekday, weekday)
}

/**
 * The date chip beside a run's title: "Today", "Yesterday", "3 days ago", then the
 * absolute date, on every run row alike (an imported or untagged run included), so
 * the list reads at one rhythm. Dated by the day the run STARTED, the day
 * [runTitle] names, so a run across midnight never reads "Sunday run · <a Monday>".
 */
internal fun runDateChip(r: RunResultView, nowMillis: Long): String = formatLogDate(runDaySec(r), nowMillis)

/** The stamp a run is dated by everywhere the shell names or groups its day (title,
 *  date chip, History's month headers and newest-first order, week rows, daily
 *  distance, records, coach summary): its start, or its logged stamp for a row
 *  without one. One rule: a run belongs to the local day it STARTED, so a run from
 *  Sun 23:40 to Mon 00:20 is Sunday's everywhere. 0 = undated. */
internal fun runDaySec(r: RunResultView): Long = r.started_at.takeIf { it > 0L } ?: r.observed_at

/** The local calendar day a run belongs to ([runDaySec] in [zone]); null when undated. */
internal fun runLocalDay(r: RunResultView, zone: TimeZone): Long? =
    runDaySec(r).takeIf { it > 0L }?.let { localEpochDay(it, zone) }

/** History's run stream, newest first by [runDaySec] (the core lists runs by their
 *  logged stamp): the month headers bucket by start, so the stream must be in start
 *  order or two overlapping runs could split a month and repeat its header key.
 *  Stable, so equal starts keep the core's newest-first order; undated rows last. */
internal fun historyRunStream(runs: List<RunResultView>): List<RunResultView> =
    runs.asReversed().sortedByDescending { runDaySec(it) }

/** The latest-logged run that started on local [day] (its day in the week rows opens it), or null. */
internal fun latestRunOnDay(runs: List<RunResultView>, day: Long, zone: TimeZone): RunResultView? =
    runs.lastOrNull { runLocalDay(it, zone) == day }

/** Total distance per local day the runs started on (undated and zero-distance rows
 *  left out): History's daily distance chart. */
internal fun runKmByDay(runs: List<RunResultView>, zone: TimeZone): Map<Long, Double> {
    val m = HashMap<Long, Double>()
    for (r in runs) {
        if (r.distance_km <= 0.0) continue
        val day = runLocalDay(r, zone) ?: continue
        m[day] = (m[day] ?: 0.0) + r.distance_km
    }
    return m
}

/** The run a record cell names (the core keys a record by the run's entry_id, null
 *  for the longest run, and `observed_at`), or null if it is no longer listed. */
internal fun recordRun(runs: List<RunResultView>, entryId: Long?, observedAt: Long): RunResultView? =
    runs.firstOrNull { (entryId == null || it.entry_id == entryId) && it.observed_at == observedAt }

/** The run's face line in the display unit: "8.05 km, 5:34 /km, 44:12". The time is
 *  the same clock Today and the Finish review show for a run. */
@Composable
internal fun runFaceLine(r: RunResultView, unit: DistanceUnit): String {
    val pace = stringResource(Res.string.history_row_join, runDistLabel(r.distance_km, unit), runPaceLabel(r.distance_km, r.duration_min, unit))
    return if (r.duration_min > 0.0) stringResource(Res.string.history_row_join, pace, formatElapsed((r.duration_min * 60.0).roundOrZero())) else pace
}

/** A record in the run detail's header ("Fastest 5K"). */
@Composable
internal fun RecordChip(text: String, modifier: Modifier = Modifier) = Tag(text, TagTone.Record, modifier)

/** "Effort 7 of 10" on a run's row once the run is rated; nothing when unrated. */
@Composable
internal fun RunEffortLine(r: RunResultView) {
    val rpe = r.session_rpe ?: return
    Text(
        stringResource(Res.string.history_effort_value, rpe),
        color = OnBgMuted,
        style = Type.Caption,
    )
}

/**
 * A History segment (Lifts or Runs) with nothing logged yet: one line saying it
 * is empty, then the action that fills it ([primaryLabel]) and an optional
 * second way in ([secondaryLabel], e.g. importing past runs) as a start-aligned
 * [TextAction], never a second slab beside the button. No empty
 * chart or zero tiles.
 */
@Composable
internal fun HistoryEmptyState(
    text: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: () -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = Space.Md.dp),
        verticalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        Text(text, color = OnBgMuted, style = Type.Body)
        PrimaryButton(primaryLabel, onClick = onPrimary, modifier = Modifier.fillMaxWidth())
        if (secondaryLabel != null) {
            TextAction(secondaryLabel, onClick = onSecondary, modifier = Modifier.offset(x = -TextActionInset), chevron = true)
        }
    }
}

/** Which distance chart the Runs progress block shows. */
internal enum class RunProgressWindow { Weeks, Days }

/** Height of the distance chart. */
private val PROGRESS_CHART_HEIGHT = 112.dp

/** Window of the daily-distance chart. */
private const val PROGRESS_DAYS = 14

/**
 * The distance run, one chart in one card: the core's 16 weeks, with this week's
 * planned distance as an outline, or the last [PROGRESS_DAYS] days ([kmByDay], km per
 * local day), switched by a compact segment beside the line that says what a bar is.
 * All figures in the user's distance [unit].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RunProgressSection(
    progress: RunProgressView,
    kmByDay: Map<Long, Double>,
    todayLocalDay: Long,
    unit: DistanceUnit,
) {
    val weekly = progress.weekly
    val kmByWeek = remember(weekly) { weekly.associate { it.week_start_epoch_day to it.km } }
    var window by rememberSaveable { mutableStateOf(RunProgressWindow.Weeks) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        SectionTitle(stringResource(Res.string.history_progress_overline))
        PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
            val bar = stringResource(if (window == RunProgressWindow.Weeks) Res.string.history_bar_is_week else Res.string.history_bar_is_day)
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(bar, color = OnBgBody, style = Type.BodyBold)
                TwoSegmentRow(
                    stringResource(Res.string.history_progress_weeks, weekly.size),
                    stringResource(Res.string.history_progress_days, PROGRESS_DAYS),
                    selectedIndex = window.ordinal,
                    compact = true,
                ) { window = RunProgressWindow.entries[it] }
            }
            when (window) {
                RunProgressWindow.Weeks -> WeeklyDistanceChart(kmByWeek, progress.planned_weekly_km, unit, chartHeight = PROGRESS_CHART_HEIGHT)
                RunProgressWindow.Days -> RunDistanceBars(
                    kmByDay, todayLocalDay, unit = unit, days = PROGRESS_DAYS, chartHeight = PROGRESS_CHART_HEIGHT,
                )
            }
        }
    }
}

/** The run records ([RecordGrid]): the longest run, then the best efforts 1K/5K/10K/half,
 *  each with its figure in the user's distance [unit] and the day it was set (the day
 *  its run STARTED, [recordDaySec]); a cell opens the run holding it ([onOpenRun],
 *  resolved in [runs]). */
@Composable
internal fun RunRecordsSection(
    progress: RunProgressView,
    runs: List<RunResultView>,
    unit: DistanceUnit,
    nowMillis: Long,
    onOpenRun: (RunResultView) -> Unit,
) {
    val cells = buildList {
        if (progress.longest_run_km > 0.0) {
            // A one-decimal summary figure ("13.1 mi"), distinct from the run row's
            // two-decimal measured distance.
            val run = recordRun(runs, null, progress.longest_run_observed_at)
            add(
                RecordCell(
                    label = stringResource(Res.string.history_longest_run),
                    value = "${trimDecimal(metersToDisplay(progress.longest_run_km * 1000.0, unit))} ${unit.distanceLabel}",
                    date = formatLogDate(recordDaySec(run, progress.longest_run_observed_at), nowMillis),
                    onOpen = { run?.let(onOpenRun) },
                ),
            )
        }
        // Time plus the day it was set; pace lives in the run sheet the cell opens.
        progress.best_efforts.forEach { b ->
            val run = recordRun(runs, b.entry_id, b.observed_at)
            add(RecordCell(b.label, b.time_label, formatLogDate(recordDaySec(run, b.observed_at), nowMillis)) { run?.let(onOpenRun) })
        }
    }
    RecordGrid(cells, stringResource(Res.string.history_best_effort_open))
}

/** Lift records shown before "Show all 12 exercises". */
private const val LiftRecordsShown = 6

/** The lift records ([RecordGrid]): each exercise's best with what it measures and its
 *  day, the exercises in use first (the core's order); a cell opens the exercise's page. */
@Composable
internal fun LiftRecordsSection(records: List<LiftRecordView>, nowMillis: Long, onOpenExercise: (key: String) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = if (all) records else records.take(LiftRecordsShown)
    val cells = shown.map { r ->
        RecordCell(
            label = r.exercise.ifBlank { stringResource(Res.string.main_set) },
            value = r.value.line(),
            measure = stringResource(r.kind.label),
            date = formatLogDate(r.observed_at, nowMillis),
            onOpen = { onOpenExercise(r.key) },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
        RecordGrid(cells, stringResource(Res.string.history_exercise_open))
        if (shown.size < records.size) {
            TextAction(
                stringResource(Res.string.history_records_show_all, records.size),
                onClick = { all = true },
                modifier = Modifier.offset(x = -TextActionInset),
            )
        }
    }
}

/**
 * "Records" over one card: a two-column grid of record cells split by a hairline
 * cross. An odd last cell spans both columns. One column instead while a word of a
 * cell would not fit a half-width cell (a narrow window or a large font), so no name
 * breaks inside a word.
 */
@Composable
private fun RecordGrid(cells: List<RecordCell>, openLabel: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        SectionTitle(stringResource(Res.string.history_records))
        PlainCard(contentPadding = PaddingValues(0.dp), spacing = 0.dp) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val half = (maxWidth - 1.dp) / 2 - Space.Sheet.dp * 2
                val perRow = if (recordWordsFit(cells, half)) 2 else 1
                Column {
                    cells.chunked(perRow).forEachIndexed { row, pair ->
                        if (row > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                            pair.forEachIndexed { col, cell ->
                                if (col > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Hairline))
                                RecordGridCell(cell, openLabel, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One record, with what its figure measures where the [label] does not say it;
 *  [onOpen] does nothing once its run is no longer listed. */
private class RecordCell(val label: String, val value: String, val date: String, val measure: String = "", val onOpen: () -> Unit)

/** The stamp a record cell dates itself by: its [run]'s start ([runDaySec]), else the
 *  record's own logged stamp [observedAt] when the run is not listed. */
internal fun recordDaySec(run: RunResultView?, observedAt: Long): Long = run?.let(::runDaySec) ?: observedAt

/** Text styles of a [RecordGridCell]'s figure and date. */
private val RecordValueStyle = Type.Title
private val RecordDateStyle = Type.Caption

/** Whether every word of every [cells] label, figure and date fits on one line
 *  [room] wide, measured in the style its [RecordGridCell] renders it. */
@Composable
private fun recordWordsFit(cells: List<RecordCell>, room: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val roomPx = with(LocalDensity.current) { room.toPx() }
    fun fits(text: String, style: TextStyle) =
        text.split(' ').all { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width <= roomPx }
    return cells.all { fits(it.label, Type.CaptionBold) && fits(it.value, RecordValueStyle) && fits(it.date, RecordDateStyle) && fits(it.measure, RecordDateStyle) }
}

@Composable
private fun RecordGridCell(cell: RecordCell, openLabel: String, modifier: Modifier) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = ActionMinHeight)
            .clickable(
                role = Role.Button,
                onClickLabel = openLabel,
                onClick = cell.onOpen,
            )
            .testTag("history-record")
            .padding(horizontal = Space.Sheet.dp, vertical = Space.Card.dp),
        verticalArrangement = Arrangement.spacedBy(Space.Sm.dp),
    ) {
        TileOverline(cell.label, OnBgMuted)
        Text(cell.value, color = OnBgBody, style = RecordValueStyle)
        if (cell.measure.isNotEmpty()) Text(cell.measure, color = OnBgMuted, style = RecordDateStyle)
        if (cell.date.isNotBlank()) {
            Text(cell.date, color = OnBgMuted, style = RecordDateStyle)
        }
    }
}
