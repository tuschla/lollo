package app.milestone

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.log_ok
import app.milestone.resources.log_unit_min
import app.milestone.resources.main_a11y_today_prefix
import app.milestone.resources.main_cancel
import app.milestone.resources.main_consistency_share
import app.milestone.resources.main_consistency_subject
import app.milestone.resources.main_log_run_title
import app.milestone.resources.main_move_blocked_title
import app.milestone.resources.main_move_session
import app.milestone.resources.main_move_session_body
import app.milestone.resources.main_move_session_title
import app.milestone.resources.main_move_short
import app.milestone.resources.main_move_to_day
import app.milestone.resources.main_move_today
import app.milestone.resources.main_moved_from
import app.milestone.resources.main_muscle_volume_all_on_target
import app.milestone.resources.main_muscle_volume_no_target
import app.milestone.resources.main_muscle_volume_short
import app.milestone.resources.main_muscle_volume_title
import app.milestone.resources.main_overline_this_week
import app.milestone.resources.main_plan_footer_line
import app.milestone.resources.main_plan_phase_base
import app.milestone.resources.main_plan_phase_build
import app.milestone.resources.main_plan_phase_deload
import app.milestone.resources.main_plan_phase_peak
import app.milestone.resources.main_plan_phase_taper
import app.milestone.resources.main_remove_plan
import app.milestone.resources.main_rest_day
import app.milestone.resources.main_week_a11y_adjusted
import app.milestone.resources.main_week_a11y_before_plan
import app.milestone.resources.main_week_a11y_done
import app.milestone.resources.main_week_a11y_done_lighter
import app.milestone.resources.main_week_a11y_missed
import app.milestone.resources.main_week_a11y_next
import app.milestone.resources.main_week_a11y_on
import app.milestone.resources.main_week_a11y_partial
import app.milestone.resources.main_week_a11y_paused
import app.milestone.resources.main_week_a11y_planned
import app.milestone.resources.main_week_a11y_rest
import app.milestone.resources.main_week_before_plan
import app.milestone.resources.main_week_day_lighter
import app.milestone.resources.main_week_day_partial
import app.milestone.resources.main_week_done_count
import app.milestone.resources.main_week_done_on
import app.milestone.resources.main_week_done_on_lighter
import app.milestone.resources.today_join
import app.milestone.resources.today_week_done
import app.milestone.resources.today_week_of
import app.milestone.resources.today_week_of_done
import app.milestone.resources.ui_label_value
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private fun weekdayFull(epochDay: Long): String =
    weekdayName(LocalDate.fromEpochDays(epochDay).dayOfWeek, WeekdayWidth.Full, appLocale())

/** A week-strip day's status, spoken mid-phrase in the day's accessibility description. */
private fun weekDayStatusPhrase(status: SessionStatus): StringResource = when (status) {
    SessionStatus.Next -> Res.string.main_week_a11y_next
    SessionStatus.Adjusted -> Res.string.main_week_a11y_adjusted
    SessionStatus.Blocked -> Res.string.main_week_a11y_paused
    SessionStatus.Done -> Res.string.main_week_a11y_done
    SessionStatus.DoneLighter -> Res.string.main_week_a11y_done_lighter
    SessionStatus.BeforePlan -> Res.string.main_week_a11y_before_plan
    SessionStatus.Missed -> Res.string.main_week_a11y_missed
    SessionStatus.Partial -> Res.string.main_week_a11y_partial
    SessionStatus.Rest -> Res.string.main_week_a11y_rest
    SessionStatus.Planned -> Res.string.main_week_a11y_planned
}

/** What a week day's sessions can do: log an item or a run dated to that day,
 *  end or reopen an exercise, move a session. */
internal class WeekActions(
    val onLogItem: (PrescriptionView, Long) -> Unit,
    val onLogRun: (Long) -> Unit,
    val onEndExercise: (PrescriptionView, Long) -> Unit,
    val onReopen: (PrescriptionView, Long) -> Unit,
    val onMove: (from: Long, to: Long) -> Unit,
)

/**
 * Rescheduling on a session card: where a moved session came from and
 * why a requested move was refused (the core's plain sentence). Emits nothing
 * for a session with neither.
 */
@Composable
internal fun SessionMoveNotes(s: SessionPlanView) {
    s.moved_from_epoch_day?.let { from ->
        Text(stringResource(Res.string.main_moved_from, weekdayFull(from)), color = OnBgMuted, style = Type.Caption)
    }
    s.move_note?.takeIf { it.isNotBlank() }?.let {
        Text(it, color = OnBgMuted, style = Type.Caption)
    }
}

/** The core's line on a session that steps back after a break. */
@Composable
internal fun BreakNote(s: SessionPlanView) {
    s.break_note?.let { Text(it, color = OnBgBody, style = Type.Body) }
}

/**
 * "Move" on a session's title row: a quiet muted text action (a rarely used
 * reschedule never outweighs the session), spoken "Move session: <title>". It
 * offers the core's `move_targets` (days that keep the spacing between hard
 * sessions, today included when valid) as a day picker of whole-row options and
 * sends [Event.MoveSession]. A session the core says cannot move but explains why
 * (`move_blocked_reason`) keeps "Move" and the dialog says why, so the action
 * never silently vanishes. Emits nothing when there is neither.
 */
@Composable
internal fun SessionMoveAction(s: SessionPlanView, today: Long, onMove: (Long, Long) -> Unit) {
    val blockedReason = s.move_blocked_reason?.takeIf { it.isNotBlank() }
    if (s.move_targets.isEmpty() && blockedReason == null) return
    var picking by rememberSaveable(s.epoch_day) { mutableStateOf(false) }
    TextAction(
        stringResource(Res.string.main_move_short),
        onClick = { picking = true },
        description = stringResource(Res.string.ui_label_value, stringResource(Res.string.main_move_session), s.title),
        tint = OnBgMuted,
    )
    if (!picking) return
    if (s.move_targets.isEmpty()) {
        AppDialog(
            onDismiss = { picking = false },
            title = { Text(stringResource(Res.string.main_move_blocked_title, s.title)) },
            // Scrolls: in landscape at 200 % font the reason is taller than the slot.
            text = { Text(blockedReason.orEmpty(), style = Type.Body, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { picking = false }) { Text(stringResource(Res.string.log_ok)) }
            },
        )
        return
    }
    val move = { day: Long ->
        picking = false
        onMove(s.epoch_day, day)
    }
    val todayLabel = stringResource(Res.string.main_move_today)
    AppDialog(
        onDismiss = { picking = false },
        title = { Text(stringResource(Res.string.main_move_session_title, s.title)) },
        text = {
            // Scrolls: in landscape at 200 % font the target rows overflow the slot.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(Res.string.main_move_session_body), style = Type.Body)
                Spacer(Modifier.height(Space.Sm.dp))
                // Each target day is a whole-row option with a chevron (the
                // option-list row), never a filled box that reads as an input.
                s.move_targets.forEach { day ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = ActionMinHeight)
                            .clip(AppShapes.Cell)
                            .testTag("move-target:$day")
                            .clickable(role = Role.Button) { move(day) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(Res.string.main_move_to_day, if (day == today) todayLabel else planDateLabel(day)),
                            color = OnBgBody,
                            style = Type.Body,
                            modifier = Modifier.weight(1f),
                        )
                        RowChevron()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { picking = false }) { Text(stringResource(Res.string.main_cancel)) }
        },
    )
}

/**
 * The one coaching note the week shows. After `notes[0]` (the count,
 * which the face states itself) the core emits, in order, the repeating-week
 * note and its re-entry hint (only while [ConsistencyView.repeating_week]),
 * then the missed-session note, then why a long break took the plan back to week 1.
 * The last note after the repeating-week note
 * wins, so the missed-session move beats the re-entry hint and the repeating-week
 * explanation stays behind the "?".
 */
private fun consistencyFaceNote(c: ConsistencyView): GuidanceView? =
    c.notes.drop(if (c.repeating_week) 2 else 1).lastOrNull()


/** What Today's week needs beside its days: nothing of it on the finish screen. */
@Composable
internal fun WeekSection(scope: TodayScope) {
    val model = scope.model
    val res = currentResources()
    val onEvent = scope.actions.onEvent
    val hero = model.next_session
    WeekSection(
        trace = model.this_week,
        consistency = model.consistency,
        week = model.week_plan,
        today = scope.today,
        weightUnit = scope.weightUnit,
        program = model.program,
        painArea = scope.painArea,
        onRemovePlan = scope.onRemovePlan,
        actions = if (model.train_blocked) null else WeekActions(
            onLogItem = scope.actions.onLogPastItem,
            onLogRun = scope.actions.onLogPastRun,
            onEndExercise = { item, day -> endExerciseWithUndo(res, item, day, onEvent) },
            onReopen = { item, day -> reopenExercise(item, day, onEvent) },
            onMove = scope.onMove,
        ),
        heroDay = if (model.train_blocked) -1L else hero?.epoch_day ?: -1L,
        openDay = scope.openDay,
        onOpenDay = scope.onOpenDay,
    )
}

/**
 * The week: its place in the block and its count, its line ([WeekRidge]), and at most one
 * coaching note ([consistencyFaceNote]). A tap on a day opens its session under the line.
 * A past session that can still be moved has its own row with "Move". One "?" serves the
 * section: the recent-weeks share, every other note with its evidence, the plan's evidence
 * and the confirm-gated "Remove plan". A hypertrophy plan adds the weekly sets per muscle.
 * [actions] null = a read-only week.
 */
@Composable
internal fun WeekSection(
    trace: WeekTraceView?,
    consistency: ConsistencyView?,
    week: List<SessionPlanView>,
    today: Long,
    weightUnit: WeightUnit,
    program: ProgramSummaryView?,
    // The area an active pain report names: a row it stopped reads "Stopped · <area>".
    painArea: String?,
    onRemovePlan: () -> Unit,
    actions: WeekActions?,
    // The day the session card shows: its "Move" lives there, not twice.
    heroDay: Long,
    // The open day (-1 = none), hoisted so a move can open its target.
    openDay: Long,
    onOpenDay: (Long) -> Unit,
) {
    val counted = consistency?.takeIf { week.isNotEmpty() && it.this_week_planned > 0 }
    // Keyed on the plan's identity so an open "?" panel resets when the plan changes.
    var expanded by rememberSaveable(program?.name, program?.citation) { mutableStateOf(false) }
    val notes = counted?.notes.orEmpty()
    val faceNote = counted?.let(::consistencyFaceNote)
    Column(Modifier.testTag("this-week"), verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        WeekHeader(trace, consistency, program) {
            if (notes.isNotEmpty() || program != null) {
                Box(Modifier.offset(x = DisclosureEdgeInset)) {
                    DisclosureButton(expanded, subject = stringResource(Res.string.main_consistency_subject)) { expanded = !expanded }
                }
            }
        }
        if (expanded) {
            PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
                program?.let { Text(planPlainLabel(it), color = OnBgBody, style = Type.BodyBold) }
                // The count's own evidence, led by the recent-weeks share.
                counted?.share_pct?.let { Text(stringResource(Res.string.main_consistency_share, it), color = OnBgBody, style = Type.Caption) }
                notes.firstOrNull()?.let { WhyDetail(why = it.why, evidence = it.evidence, showConfidence = true) }
                (listOfNotNull(faceNote) + notes.drop(1).filterNot { it === faceNote }).forEach { n ->
                    Text(n.summary, color = OnBgBody, style = Type.CaptionBold)
                    WhyDetail(why = n.why, evidence = n.evidence, showConfidence = true)
                }
                program?.let { prog ->
                    WhyDetail(why = prog.why, evidence = prog.evidence, showConfidence = true)
                    // Destructive, so off the face and only behind the "?".
                    TextAction(
                        stringResource(Res.string.main_remove_plan),
                        onRemovePlan,
                        modifier = Modifier.offset(x = -TextActionInset),
                        tint = OnBgMuted,
                    )
                }
            }
        }
        if (trace != null) {
            val days = ridgeDays(trace, week, today)
            WeekRidge(days, selected = trace.days.indexOfFirst { it.epoch_day == openDay }, onDayClick = if (week.isEmpty()) null else { i ->
                val day = trace.days[i].epoch_day
                onOpenDay(if (day == openDay) -1L else day)
            })
        }
        week.firstOrNull { it.epoch_day == openDay }?.let { OpenDay(it, today, weightUnit, painArea, actions, heroDay) }
        if (actions != null) {
            week.firstOrNull { it.epoch_day < today && it.epoch_day != openDay && it.epoch_day != heroDay && it.status.mark == DayMark.Missed && it.move_targets.isNotEmpty() }
                ?.let { MissedRow(it, today, actions.onMove) { onOpenDay(it.epoch_day) } }
        }
        if (!expanded) faceNote?.let { Text(it.summary, color = OnBgMuted, style = Type.Caption) }
        if (program != null && program.muscle_volume.isNotEmpty()) {
            PlainCard(contentPadding = PaddingValues(horizontal = Space.Sheet.dp, vertical = Space.Md.dp)) { MuscleVolumeSection(program) }
        }
    }
}

/** "Week 3 of 6" and "1 of 5 sessions done", "This week" without a block. A week with
 *  every session done says so in its title. [action] stands at the end. */
@Composable
internal fun WeekHeader(trace: WeekTraceView?, consistency: ConsistencyView?, program: ProgramSummaryView?, action: (@Composable () -> Unit)? = null) {
    val planned = consistency?.this_week_planned ?: trace?.sessions_planned ?: 0
    val done = consistency?.this_week_done ?: trace?.sessions_done ?: 0
    val number = trace?.number ?: program?.week
    val total = program?.weeks_total ?: 0
    val complete = planned > 0 && done >= planned
    val title = when {
        number != null && number in 1..total ->
            stringResource(if (complete) Res.string.today_week_of_done else Res.string.today_week_of, number, total)
        complete -> stringResource(Res.string.today_week_done)
        else -> stringResource(Res.string.main_overline_this_week)
    }
    val gap = with(LocalDensity.current) { Space.Md.dp.roundToPx() }
    BesideOrStacked(
        lead = { Text(title, color = OnBgBody, style = Type.Title, modifier = Modifier.semantics { heading() }) },
        trail = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
                if (planned > 0) {
                    Text(
                        pluralStringResource(Res.plurals.main_week_done_count, planned, done, planned),
                        color = OnBgMuted,
                        style = Type.Caption,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                action?.invoke()
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { lead, trailWidth, width -> lead.maxIntrinsicWidth(Constraints.Infinity) + gap + trailWidth <= width }
}

/** A past session with sets still to log: what and when, "Move", and a tap opens it. */
@Composable
private fun MissedRow(s: SessionPlanView, today: Long, onMove: (Long, Long) -> Unit, onOpen: () -> Unit) {
    val status = stringResource(if (s.status == SessionStatus.Partial) Res.string.main_week_a11y_partial else Res.string.main_week_a11y_missed)
    Row(
        Modifier
            .testTag("missed-session")
            .fillMaxWidth()
            .card(CardStyles.plain())
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = Space.Sheet.dp, end = Space.Card.dp, top = Space.Md.dp, bottom = Space.Md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(s.title, color = OnBgBody, style = Type.BodyBold)
            Text(stringResource(Res.string.today_join, planDateLabel(s.epoch_day), status), color = OnBgMuted, style = Type.Caption)
        }
        SessionMoveAction(s, today, onMove)
    }
}

/**
 * The open day's session. A missed day can be logged: its first open item is the full
 * card (dated to that day), the others rows a tap logs. Today and future days are
 * previews (the session card owns today). An exercise ended early stays reopenable on
 * today's and past days, also once the whole day reads done.
 */
@Composable
private fun OpenDay(s: SessionPlanView, today: Long, weightUnit: WeightUnit, painArea: String?, actions: WeekActions?, heroDay: Long) {
    val day = s.epoch_day
    var evidenceOpen by rememberSaveable(day) { mutableStateOf(false) }
    PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SheetTitle(s.title)
                Text(planDateLabel(day), color = OnBgMuted, style = Type.Caption)
                // What the day's mark leaves out: the day a swap was done on, a lighter
                // or partly done day.
                val creditedFrom = s.credited_from_epoch_day?.takeIf { s.isDone && it != day }
                val statusLine = when {
                    creditedFrom != null && s.status == SessionStatus.DoneLighter ->
                        stringResource(Res.string.main_week_done_on_lighter, planDateLabel(creditedFrom))
                    creditedFrom != null -> stringResource(Res.string.main_week_done_on, planDateLabel(creditedFrom))
                    s.status == SessionStatus.DoneLighter -> stringResource(Res.string.main_week_day_lighter)
                    s.status == SessionStatus.Partial -> stringResource(Res.string.main_week_day_partial)
                    else -> null
                }
                statusLine?.let { Text(it, color = OnBgMuted, style = Type.Caption) }
            }
            if (actions != null && day != heroDay) SessionMoveAction(s, today, actions.onMove)
            if (s.items.isNotEmpty()) {
                Box(Modifier.offset(x = DisclosureEdgeInset)) {
                    DisclosureButton(evidenceOpen, subject = s.title) { evidenceOpen = !evidenceOpen }
                }
            }
        }
        SessionMoveNotes(s)
        if (evidenceOpen) SessionItemsEvidence(s.items)
        if (s.items.isEmpty()) {
            Text(
                when (s.status) {
                    SessionStatus.Rest -> stringResource(Res.string.main_rest_day)
                    SessionStatus.BeforePlan -> stringResource(Res.string.main_week_before_plan)
                    else -> EmptyValuePlaceholder
                },
                color = OnBgMuted,
                style = Type.Body,
            )
        } else {
            SessionItems(
                s.items,
                weightUnit = weightUnit,
                painArea = painArea,
                actions = if (actions == null || day >= today || s.status != SessionStatus.Missed) null else ItemActions(
                    runLabel = stringResource(Res.string.main_log_run_title),
                    onLog = { actions.onLogItem(it, day) },
                    onRun = { actions.onLogRun(day) },
                    onEnd = { actions.onEndExercise(it, day) },
                ),
                onReopen = if (actions != null && day <= today) ({ actions.onReopen(it, day) }) else null,
            )
        }
    }
}

/** The height of a session whose size the core does not know. */
private const val UnknownSize = 0.5f

/**
 * [trace] as [WeekRidge] draws it. Logged work is done and carries its own size; the
 * session planned that day is done with it, or stays an outline with the planned size.
 * Sets and distances are each measured against the week's largest of their kind.
 * [week] gives the status TalkBack says; [other] are the minutes of other activities per
 * day, for the under-18 week, which has no plan.
 */
@Composable
internal fun ridgeDays(trace: WeekTraceView, week: List<SessionPlanView>, today: Long, other: Map<Long, Int> = emptyMap()): List<RidgeDay> {
    val planned = trace.days.mapNotNull { it.planned }
    val done = trace.days.flatMap { it.done }
    val mostSets = maxOf(planned.maxOfOrNull { it.sets } ?: 0, done.maxOfOrNull { it.sets } ?: 0).coerceAtLeast(1)
    val mostKm = maxOf(planned.maxOfOrNull { it.km } ?: 0.0, done.maxOfOrNull { it.km } ?: 0.0)
    val mostMin = maxOf(planned.maxOfOrNull { it.minutes } ?: 0.0, done.maxOfOrNull { it.minutes } ?: 0.0)
    fun size(kind: TraceKind, sets: Int, km: Double, minutes: Double): Float = when {
        kind == TraceKind.Lift && sets > 0 -> sets.toFloat() / mostSets
        kind == TraceKind.Run && km > 0.0 -> (km / mostKm).toFloat()
        kind == TraceKind.Run && minutes > 0.0 -> (minutes / mostMin).toFloat()
        else -> UnknownSize
    }
    val mostOther = (other.values.maxOrNull() ?: 0).coerceAtLeast(1)
    val minuteUnit = stringResource(Res.string.log_unit_min)
    val liftLabel = stringResource(SessionDiscipline.Lift.labelRes)
    val runLabel = stringResource(SessionDiscipline.Run.labelRes)
    return trace.days.map { day ->
        val row = week.firstOrNull { it.epoch_day == day.epoch_day }
        val p = day.planned
        val plannedKind = when (p?.session_type?.discipline) {
            SessionDiscipline.Lift -> TraceKind.Lift
            SessionDiscipline.Run -> TraceKind.Run
            else -> null
        }
        val sessions = buildList {
            for (w in day.done) {
                val kind = if (w.kind == WorkKind.Lift) TraceKind.Lift else TraceKind.Run
                val (amount, unit) = splitUnit(w.label)
                // Work of the planned kind is that session: part of it is not all of it.
                val open = kind == plannedKind && p?.status?.isDone == false
                if (open && day.epoch_day == today) continue
                add(RidgeSession(kind, size(kind, w.sets, w.km, w.minutes), amount, unit, done = !open, partly = open))
            }
            // A session done on another day has its mark there.
            val elsewhere = p?.status?.isDone == true
            if (p != null && plannedKind != null && !elsewhere && none { it.kind == plannedKind }) {
                val (amount, unit) = splitUnit(p.label)
                add(RidgeSession(plannedKind, size(plannedKind, p.sets, p.km, p.minutes), amount, unit, done = false))
            }
            other[day.epoch_day]?.let { add(RidgeSession(TraceKind.Other, it.toFloat() / mostOther, "$it", minuteUnit, done = true)) }
        }
        val isToday = day.epoch_day == today
        val spokenSessions = sessions.map { s ->
            listOfNotNull(
                when (s.kind) { TraceKind.Lift -> liftLabel; TraceKind.Run -> runLabel; TraceKind.Other -> null },
                s.caption(" ").takeIf { it.isNotEmpty() },
            ).joinToString(" ")
        }
        RidgeDay(
            label = weekdayStripLabel(LocalDate.fromEpochDays(day.epoch_day).dayOfWeek),
            spoken = daySpoken(day.epoch_day, isToday, row, spokenSessions),
            sessions = sessions,
            today = isToday,
        )
    }
}

/** "14 sets" as the figure and its unit; the core joins them with a space of some kind. */
private fun splitUnit(label: String): Pair<String, String> {
    val at = label.indexOfLast { it.isWhitespace() }
    return if (at < 0) label to "" else label.substring(0, at) to label.substring(at + 1)
}

/** One day for TalkBack: the weekday, what is planned and its status ("Today, Tuesday,
 *  Lift 14 sets, next session"), or what was logged on a day without a plan. */
@Composable
private fun daySpoken(day: Long, isToday: Boolean, row: SessionPlanView?, sessions: List<String>): String {
    val parts = mutableListOf(weekdayFull(day))
    if (row == null || (row.status == SessionStatus.Rest && sessions.isNotEmpty())) {
        parts += sessions
        if (sessions.isNotEmpty()) parts += stringResource(Res.string.main_week_a11y_done)
    } else {
        val status = stringResource(weekDayStatusPhrase(row.status))
        val creditedFrom = row.credited_from_epoch_day?.takeIf { row.isDone && it != row.epoch_day }
        if (row.status != SessionStatus.BeforePlan && row.status != SessionStatus.Rest) {
            parts += sessions.ifEmpty { listOf(stringResource(row.session_type.discipline.labelRes)) }
        } else {
            parts += sessions
        }
        parts += if (creditedFrom == null) status else stringResource(Res.string.main_week_a11y_on, status, weekdayFull(creditedFrom))
    }
    return (if (isToday) stringResource(Res.string.main_a11y_today_prefix) else "") + parts.joinToString(", ")
}

/** Hypertrophy plan: the PLANNED weekly sets per muscle (what the plan delivers,
 *  not what was logged), collapsed to ONE summary line ("Every muscle on target"
 *  / "On target except rear delts"); a tap opens the two-column table (muscle
 *  left, "planned / target" right in whole sets; a muscle with no direct target
 *  reads "4 (no target)"). A planned shortfall is not lateness, so every tone is
 *  neutral: a short row is bold, and the core's note about the shortfall sits
 *  right under the first short row. Each row speaks the core's own full label.
 */
@Composable
private fun MuscleVolumeSection(prog: ProgramSummaryView) {
    var expanded by rememberSaveable(prog.name) { mutableStateOf(false) }
    // Whole sets on the face: fractional counting stays the core's arithmetic.
    val sets = { m: MuscleVolumeView -> m.delivered_sets.roundOrZero() }
    // target_sets 0 = no direct target: never "short", shown as the bare count.
    val isShort = { m: MuscleVolumeView -> m.target_sets > 0 && sets(m) < m.target_sets }
    val short = prog.muscle_volume.filter(isShort)
    val summary = if (short.isEmpty()) {
        stringResource(Res.string.main_muscle_volume_all_on_target)
    } else {
        stringResource(
            Res.string.main_muscle_volume_short,
            short.joinToString(", ") { it.muscle.replaceFirstChar { c -> c.lowercase() } },
        )
    }
    ChevronRow(
        onClick = { expanded = !expanded },
        modifier = Modifier.clip(AppShapes.Cell),
        expanded = expanded,
        spacing = Space.Md.dp,
    ) {
        TileOverline(stringResource(Res.string.main_muscle_volume_title))
        Text(summary, color = OnBgMuted, style = Type.Caption)
    }
    if (!expanded) return
    val firstShort = prog.muscle_volume.indexOfFirst(isShort)
    val note = prog.muscle_volume_note.takeIf { it.isNotBlank() }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        prog.muscle_volume.forEachIndexed { i, m ->
            val isRowShort = isShort(m)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clearAndSetSemantics { contentDescription = m.label },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(m.muscle, color = OnBgBody, style = Type.Caption, modifier = Modifier.weight(1f))
                Text(
                    if (m.target_sets > 0) {
                        "${sets(m)} / ${m.target_sets}"
                    } else {
                        stringResource(Res.string.main_muscle_volume_no_target, "${sets(m)}")
                    },
                    color = when {
                        isRowShort -> OnBgBody
                        m.target_sets > 0 -> OnBgMuted
                        else -> OnBgFaint
                    },
                    style = Type.Caption.merge(TabularFigures)
                        .copy(fontWeight = if (isRowShort) FontWeight.Bold else FontWeight.Normal),
                )
            }
            if (i == firstShort && note != null) {
                Text(note, color = OnBgMuted, style = Type.Caption)
            }
        }
        if (firstShort < 0 && note != null) {
            Text(note, color = OnBgMuted, style = Type.Caption)
        }
    }
}

/** A plain-language one-liner for the plan footer: "Strength · building up ·
 *  week 5 of 6", the phase enum turned into human copy. Display only. */
@Composable
private fun planPlainLabel(prog: ProgramSummaryView): String {
    val phaseWord = when (prog.phase) {
        MesoPhase.Base -> Res.string.main_plan_phase_base
        MesoPhase.Build -> Res.string.main_plan_phase_build
        MesoPhase.Peak -> Res.string.main_plan_phase_peak
        MesoPhase.Taper -> Res.string.main_plan_phase_taper
        MesoPhase.Deload -> Res.string.main_plan_phase_deload
    }
    return stringResource(Res.string.main_plan_footer_line, prog.name, stringResource(phaseWord), prog.week, prog.weeks_total)
}
