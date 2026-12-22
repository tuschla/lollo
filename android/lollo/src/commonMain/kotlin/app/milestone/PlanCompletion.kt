package app.milestone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.log_undo
import app.milestone.resources.main_minutes_fmt
import app.milestone.resources.main_run
import app.milestone.resources.plan_calis_chip_cd
import app.milestone.resources.plan_calis_easier
import app.milestone.resources.plan_calis_harder
import app.milestone.resources.plan_check_title
import app.milestone.resources.plan_done_lighter
import app.milestone.resources.plan_done_short
import app.milestone.resources.plan_dur_min_sec
import app.milestone.resources.plan_dur_sec
import app.milestone.resources.plan_ended_msg
import app.milestone.resources.plan_face_last
import app.milestone.resources.plan_log_set_n_of_n
import app.milestone.resources.plan_run_cooldown
import app.milestone.resources.plan_run_logged_distance
import app.milestone.resources.plan_run_plus
import app.milestone.resources.plan_run_rec_equal
import app.milestone.resources.plan_run_rec_jog_m
import app.milestone.resources.plan_run_rec_jog_time
import app.milestone.resources.plan_run_reps_m
import app.milestone.resources.plan_run_reps_time
import app.milestone.resources.plan_run_reps_with_rec
import app.milestone.resources.plan_run_strides
import app.milestone.resources.plan_run_walk_bout
import app.milestone.resources.plan_run_walk_last
import app.milestone.resources.plan_run_walk_repeat
import app.milestone.resources.plan_run_warmup
import app.milestone.resources.plan_skipped
import app.milestone.resources.plan_skipped_msg
import app.milestone.resources.plan_skipped_pain
import app.milestone.resources.plan_skipped_pain_area
import app.milestone.resources.plan_stopped_area
import app.milestone.resources.plan_stopped_pain
import app.milestone.resources.ui_label_value
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource

// Per-set completion (Today's session card and the week-strip expander) and what the
// rest readout shows ([restFace]).

/** Ends [item] on [epochDay] and confirms it: "Squat ended at 4/6 · Undo" (or
 *  "Squat skipped · Undo" with nothing logged); Undo reopens it. */
internal fun endExerciseWithUndo(res: PlatformResources, item: PrescriptionView, epochDay: Long, send: (Event) -> Unit) {
    if (item.exercise.isBlank()) return
    send(Event.SetExerciseEnded(item.exercise, epochDay, ended = true))
    val text = if (item.logged_sets.isEmpty()) {
        res.getString(Res.string.plan_skipped_msg, item.exercise)
    } else {
        res.getString(Res.string.plan_ended_msg, item.exercise, item.sets_done, plannedSetCount(item))
    }
    UiMessages.post(
        UiMessage(
            text,
            actionLabel = res.getString(Res.string.log_undo),
            onAction = { reopenExercise(item, epochDay, EventDispatcher::send) },
        ),
    )
}

/** Reopens [item]'s exercise on [epochDay]; a run or a check (no exercise) has nothing to reopen. */
internal fun reopenExercise(item: PrescriptionView, epochDay: Long, send: (Event) -> Unit) {
    if (item.exercise.isNotBlank()) send(Event.SetExerciseEnded(item.exercise, epochDay, ended = false))
}

/** Logged run totals for a run plan item in the user's distance unit ("4.1 km ·
 *  27:00" / "0.43 mi · 3:42"); blank when nothing is logged yet. Under one unit the
 *  distance keeps two decimals, as the run card and the Finish review show it. The
 *  time is a clock like every other run duration (m:ss, h:mm:ss from an hour). The
 *  prescribed target rides in the item summary. */
internal fun runProgressText(res: PlatformResources, item: PrescriptionView, unit: DistanceUnit): String {
    val parts = buildList {
        if (item.run_logged_km > 0.0) {
            val shown = metersToDisplay(item.run_logged_km * 1000.0, unit)
            val figure = if (shown < 1.0) formatFixed(shown, 2) else trimDecimal(shown)
            add(res.getString(Res.string.plan_run_logged_distance, figure, unit.distanceLabel))
        }
        if (item.run_logged_min > 0.0) add(formatElapsed((item.run_logged_min * 60.0).roundOrZero()))
    }
    return parts.joinToString(" \u00b7 ")
}

/** "m:ss" clock for a rest / elapsed readout. */
internal fun fmtClock(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/** How long after a rest starts the loop keeps its readout. Past this the rest
 *  belongs to an earlier bout, not the one before the next set. */
internal const val RestReadoutWindowSec = 30 * 60

internal sealed interface RestFace {
    /** A prescribed rest still running: [leftSec] remain. */
    data class Counting(val leftSec: Int) : RestFace
    /** The prescribed rest ended [overSec] ago. */
    data class Over(val overSec: Int) : RestFace
    /** No prescribed rest: time since the newest set of this exercise. */
    data class Since(val elapsedSec: Int) : RestFace
}

/** A rest the loop scheduled ([AppClock] millis). Kept after the end (the
 *  overtime readout) until cancelled or replaced. */
internal data class RestRun(val startMillis: Long, val endAtMillis: Long, val exercise: String)

/** The rest the set loop is running, from the platform's rest timer
 *  ([RestAlarm.running], provided by [CoachScaffold]); none outside it. */
internal val LocalRestRunning = staticCompositionLocalOf<StateFlow<RestRun?>> { NoRestRunning }

private val NoRestRunning: StateFlow<RestRun?> = MutableStateFlow(null)

/**
 * The rest readout at [nowMillis]. A rest the loop scheduled ([restStartMillis]
 * → [restEndMillis], [AppClock] millis, from [LocalRestRunning]) wins whatever
 * exercise is on screen, so the countdown carries into the next exercise. With
 * none running, an exercise without a prescribed rest ([itemRestSec] 0) counts up
 * from its newest set today ([lastSetSec], unix seconds). Null when nothing is in
 * its [RestReadoutWindowSec] window. A [nowMillis] up to one 1 s tick before the
 * rest's start (the ticker last read the clock just before the set was logged)
 * reads as the start, so the full rest shows at once instead of nothing until
 * the next tick; an earlier clock (set back mid-rest) shows nothing.
 */
internal fun restFace(
    restStartMillis: Long?,
    restEndMillis: Long?,
    lastSetSec: Long?,
    itemRestSec: Int,
    nowMillis: Long,
): RestFace? {
    if (restStartMillis != null && restEndMillis != null) {
        val at = if (restStartMillis - nowMillis in 1L..1_000L) restStartMillis else nowMillis
        if (at - restStartMillis in 0L..RestReadoutWindowSec * 1000L) {
            val leftMs = restEndMillis - at
            return if (leftMs > 0) {
                // Rounded up: "0:01" shows until the rest is really over.
                RestFace.Counting(((leftMs + 999) / 1000).toInt())
            } else {
                RestFace.Over((-leftMs / 1000).toInt())
            }
        }
    }
    if (itemRestSec <= 0 && lastSetSec != null) {
        val elapsed = nowMillis / 1000 - lastSetSec
        if (elapsed in 0..RestReadoutWindowSec.toLong()) return RestFace.Since(elapsed.toInt())
    }
    return null
}

/** [AppClock] millis, re-emitted on every [periodMs] boundary, so every ticking
 *  readout steps together and a second never skips or repeats. */
@Composable
internal fun rememberTicker(periodMs: Long): Long {
    val now by produceState(AppClock.nowMillis(), periodMs) {
        while (true) {
            value = AppClock.nowMillis()
            kotlinx.coroutines.delay(periodMs - AppClock.nowMillis().mod(periodMs))
        }
    }
    return now
}

/** Why a safety cap shaped [item]; null when none did. */
internal fun safetyReasonText(item: PrescriptionView): String? = item.safety_reason.takeIf { it.isNotBlank() }

/** A whole-seconds duration as plain copy: "3 min", "45 s", "1:30 min". */
@Composable
private fun durationText(sec: Int): String = when {
    sec % 60 == 0 -> stringResource(Res.string.main_minutes_fmt, sec / 60)
    sec < 60 -> stringResource(Res.string.plan_dur_sec, sec)
    else -> stringResource(Res.string.plan_dur_min_sec, sec / 60, (sec % 60).toString().padStart(2, '0'))
}

/** One compact line for a run's structure: "10 min warm-up · 6 × 800 m with
 *  400 m jog · 10 min cool-down · 4 × 20 s strides", or the run/walk bouts of a
 *  beginner session. A continuous run's head (its distance or time) is the main
 *  block, so the extras around it read "Plus 10 min warm-up · 10 min cool-down".
 *  Blank when the structure holds nothing to show. */
@Composable
internal fun runStructureLine(s: RunStructureView): String {
    val parts = mutableListOf<String>()
    if (s.warmup_min > 0) parts += stringResource(Res.string.plan_run_warmup, s.warmup_min)
    if (s.run_walk.isNotEmpty()) {
        val first = s.run_walk.first()
        // "Run 1 min, walk 1:30 min, × 8" when every bout repeats (the last bout
        // may drop its walk); otherwise each bout in order.
        val uniform = s.run_walk.size > 1 && first.walk_sec > 0 &&
            s.run_walk.dropLast(1).all { it == first } &&
            s.run_walk.last().run_sec == first.run_sec
        parts += if (uniform) {
            stringResource(
                Res.string.plan_run_walk_repeat,
                durationText(first.run_sec),
                durationText(first.walk_sec),
                s.run_walk.size,
            )
        } else {
            s.run_walk.map { b ->
                if (b.walk_sec > 0) {
                    stringResource(Res.string.plan_run_walk_bout, durationText(b.run_sec), durationText(b.walk_sec))
                } else {
                    stringResource(Res.string.plan_run_walk_last, durationText(b.run_sec))
                }
            }.joinToString(", ")
        }
    }
    if (s.reps > 0 && (s.rep_m > 0 || s.rep_sec > 0)) {
        val reps = if (s.rep_m > 0) {
            stringResource(Res.string.plan_run_reps_m, s.reps, s.rep_m)
        } else {
            stringResource(Res.string.plan_run_reps_time, s.reps, durationText(s.rep_sec))
        }
        val recovery = when {
            s.recovery_m > 0 -> stringResource(Res.string.plan_run_rec_jog_m, s.recovery_m)
            s.recovery_sec > 0 -> stringResource(Res.string.plan_run_rec_jog_time, durationText(s.recovery_sec))
            s.recovery_equal_to_rep -> stringResource(Res.string.plan_run_rec_equal)
            else -> null
        }
        parts += if (recovery != null) stringResource(Res.string.plan_run_reps_with_rec, reps, recovery) else reps
    }
    if (s.cooldown_min > 0) parts += stringResource(Res.string.plan_run_cooldown, s.cooldown_min)
    if (s.strides_reps > 0 && s.strides_sec > 0) {
        parts += stringResource(Res.string.plan_run_strides, s.strides_reps, s.strides_sec)
    }
    if (parts.isEmpty()) return ""
    val continuous = s.run_walk.isEmpty() && !(s.reps > 0 && (s.rep_m > 0 || s.rep_sec > 0))
    val line = parts.joinToString(" \u00b7 ")
    return if (continuous) stringResource(Res.string.plan_run_plus, line) else line
}

/** The "what you did last time" line for a lift face: the core's own "Last: …"
 *  anchor when it is one, else the prior top set ("Last: 60 kg × 8"). Null when
 *  the movement was never logged. */
@Composable
internal fun lastLine(item: PrescriptionView): String? = when {
    item.anchored_on_last -> item.anchored_on
    item.last_set != null && item.last_set.summary.isNotBlank() ->
        stringResource(Res.string.plan_face_last, item.last_set.summary)
    else -> null
}

/** The "Easier" / "Harder" variants of [calis] the equipment allows, each a tap that
 *  picks it, on [ground]; nothing when there are none. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RungChips(calis: CalisItemView, ground: Color = BgElevated, onPick: (CalisRungView) -> Unit) {
    val chips = listOfNotNull(
        calis.easier?.takeIf { it.available }?.let { Res.string.plan_calis_easier to it },
        calis.harder?.takeIf { it.available }?.let { Res.string.plan_calis_harder to it },
    )
    if (chips.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
        verticalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        chips.forEach { (labelRes, rung) ->
            val label = stringResource(labelRes)
            val cd = if (rung.target.isBlank()) {
                stringResource(Res.string.ui_label_value, label, rung.name)
            } else {
                stringResource(Res.string.plan_calis_chip_cd, label, rung.name, rung.target)
            }
            Column(
                modifier = Modifier
                    .heightIn(min = ActionMinHeight)
                    .clip(AppShapes.Well)
                    .background(ground)
                    .clickable(role = Role.Button) { onPick(rung) }
                    // The clickable merges the label + rung name; the description
                    // reads the whole choice ("Harder: Decline push-up, 5–8 reps").
                    .semantics { contentDescription = cd }
                    .padding(horizontal = Space.Card.dp, vertical = Space.Sm.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(label, color = Accent, style = Type.Caption.copy(fontWeight = FontWeight.Bold))
                Text(rung.name, color = OnBgMuted, style = Type.Caption)
            }
        }
    }
}

internal fun planItemTag(item: PrescriptionView): String = when (item.kind) {
    ItemKind.ReturnCheck -> "plan-item:check"
    ItemKind.Run -> "plan-item:run"
    ItemKind.Lift -> "plan-item:${item.exercise}"
}

@Composable
internal fun planItemName(item: PrescriptionView): String = when (item.kind) {
    ItemKind.ReturnCheck -> stringResource(Res.string.plan_check_title)
    ItemKind.Run -> stringResource(Res.string.main_run)
    ItemKind.Lift -> item.exercise
}

/** The note a plan item states on its face rather than behind the session "?":
 *  the return check's stop list and a target-less run's note are safety copy. */
internal fun noteOnFace(item: PrescriptionView): String? = item.adjusted_note.takeIf {
    it.isNotBlank() && (item.kind == ItemKind.ReturnCheck || (item.kind == ItemKind.Run && item.run_target == null))
}

/** The label of the action that logs [item]: "Log set k of N" for a lift, the
 *  caller's run label ("Track run" / "Log run") for a run, none for the return
 *  check (any session logged today completes it). */
@Composable
internal fun planItemActionLabel(item: PrescriptionView, runActionLabel: String): String? = when (item.kind) {
    ItemKind.ReturnCheck -> null
    ItemKind.Run -> runActionLabel
    ItemKind.Lift -> stringResource(Res.string.plan_log_set_n_of_n, nextSetNumber(item), plannedSetCount(item))
}

/** The per-item line of an evidence block (load anchor, adjustment note) the
 *  item's face does not already state; null when there is none. */
@Composable
private fun itemEvidenceDetail(item: PrescriptionView): String? {
    val lastOnFace = if (item.kind == ItemKind.Lift) lastLine(item) else null
    val note = noteOnFace(item)
    return listOfNotNull(
        item.anchored_on.takeIf { it.isNotBlank() && it != lastOnFace },
        item.adjusted_note.takeIf { it.isNotBlank() && note == null },
    ).joinToString(" \u00b7 ").ifBlank { null }
}

/**
 * A session's evidence panel (its one "?"): items resting on the same evidence
 * source share ONE block. Each item gets one line with what is its own (basis
 * sentences the others don't share, its load anchor); the block then states
 * once what they share, with the confidence as a range when the items differ.
 */
@Composable
internal fun SessionItemsEvidence(
    items: List<PrescriptionView>,
) {
    val groups = remember(items) {
        items.groupBy {
            listOf(it.grade, it.citation, it.why.grade_note, it.why.improves, it.contested, it.safety_critical)
        }.values.toList()
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        groups.forEach { group ->
            val first = group.first()
            val shared = remember(group) { sharedBasisSentences(group.map { it.why.basis }) }
            Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
                group.forEach { item ->
                    val name = planItemName(item)
                    val own = item.why.basis.filterNot { it in shared }.joinToString(" ")
                    val line = listOfNotNull(
                        own.ifBlank { null },
                        itemEvidenceDetail(item),
                    ).joinToString(" \u00b7 ")
                    Text(
                        if (line.isBlank()) name else stringResource(Res.string.ui_label_value, name, line),
                        color = OnBgBody,
                        style = Type.Caption,
                    )
                }
                WhyDetail(
                    why = WhyView(basis = shared, grade_note = first.why.grade_note, improves = first.why.improves),
                    evidence = first.evidence.copy(confidence = group.minOf { it.confidence }),
                    confidenceHigh = group.maxOf { it.confidence },
                    showConfidence = !first.safety_critical,
                    glossaryKeys = remember(group) { group.flatMap { it.glossary }.terms() },
                )
            }
        }
    }
}

/** The basis sentences every one of [bases] states, in the first one's order:
 *  what a shared evidence block says once. For a single item, all of them. */
internal fun sharedBasisSentences(bases: List<List<String>>): List<String> {
    val head = bases.firstOrNull() ?: return emptyList()
    return head.filter { s -> bases.all { s in it } }
}

/** What a settled item's [status] reads after its [progress] (sets "k/N", a
 *  run's totals or a done row's summary): a skip or pain stop names the reported
 *  [painArea]; a short or lighter result says so; anything else is [progress]. */
@Composable
internal fun settledLabel(status: ItemStatus, progress: String, painArea: String?): String = when {
    status == ItemStatus.StoppedPain -> stoppedLabel(painArea)
    status == ItemStatus.SkippedPain -> painArea
        ?.let { stringResource(Res.string.plan_skipped_pain_area, it.lowercase()) }
        ?: stringResource(Res.string.plan_skipped_pain)
    status == ItemStatus.Skipped -> stringResource(Res.string.plan_skipped)
    progress.isBlank() -> progress
    status == ItemStatus.DoneShort -> stringResource(Res.string.plan_done_short, progress)
    status == ItemStatus.DoneLighter -> stringResource(Res.string.plan_done_lighter, progress)
    else -> progress
}

/** A settled item's mark: the green ✓ for work done, a neutral dash for a skip
 *  (never a red failure mark). */
@Composable
internal fun SettledMark(skipped: Boolean) {
    Text(
        if (skipped) "\u2013" else "\u2713",
        color = if (skipped) OnBgMuted else LocalStatusColors.current.done,
        style = Type.BodyBold,
    )
}

/** "Stopped · Left knee" for an exercise a pain report ended after some sets
 *  ("Stopped · pain" when no area is known). */
@Composable
internal fun stoppedLabel(painArea: String?): String =
    painArea?.let { stringResource(Res.string.plan_stopped_area, it) } ?: stringResource(Res.string.plan_stopped_pain)
