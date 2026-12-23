package app.milestone

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.finish_new_best
import app.milestone.resources.log_band_hold
import app.milestone.resources.log_hold_reached
import app.milestone.resources.log_new_best
import app.milestone.resources.log_change_exercise
import app.milestone.resources.log_change_exercise_cd
import app.milestone.resources.log_cue_end_exercise
import app.milestone.resources.log_edit
import app.milestone.resources.log_edit_set_cd
import app.milestone.resources.log_effort_cd
import app.milestone.resources.log_effort_cd_1
import app.milestone.resources.log_effort_cd_4plus
import app.milestone.resources.log_field_hold
import app.milestone.resources.log_rest_left_cd
import app.milestone.resources.log_rest_of
import app.milestone.resources.log_set_n_logged
import app.milestone.resources.log_this_session
import app.milestone.resources.log_undo
import app.milestone.resources.log_undo_cd
import app.milestone.resources.log_unit_reps
import app.milestone.resources.log_unit_seconds
import app.milestone.resources.log_unit_sets
import app.milestone.resources.log_warmup_bar
import app.milestone.resources.log_warmup_cd
import app.milestone.resources.log_warmup_done_state
import app.milestone.resources.plan_calis_rate_effort
import app.milestone.resources.plan_item_complete
import app.milestone.resources.plan_rest_done_cd
import app.milestone.resources.plan_rest_done_label
import app.milestone.resources.plan_rest_left_label
import app.milestone.resources.plan_since_last_set_cd
import app.milestone.resources.plan_since_last_set_label
import app.milestone.resources.ui_cd_adjust_add
import app.milestone.resources.ui_cd_adjust_sub
import app.milestone.resources.ui_label_value
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

// The parts of the set logger ([LogSetEditor]): what is drawn, from plain data. What
// is logged and when is decided there.

/** Above this font scale a figure and what stands beside it go one under the other. */
private const val StackFontScale = 1.3f

@Composable
internal fun stacksFigures(): Boolean = LocalDensity.current.fontScale > StackFontScale

/** Below this window height (dp) the clock gives way to the figures of the next set. */
private const val RoomyHeightDp = 700

/** The set logger has less height than its parts take: a small phone, a phone on its side,
 *  or a large font. */
@Composable
internal fun loopIsCompact(): Boolean = stacksFigures() || screenHeightDp() < RoomyHeightDp

/** The size of the figure in the rest's place. */
@Composable
private fun leadFigure(): TextStyle = if (loopIsCompact()) Type.FigureEntry else Type.FigureXl

/** The exercise as the screen's title, with "Change" ([onChange]) at its end. A long
 *  name steps down in size before it wraps. */
@Composable
internal fun LoopTitle(name: String, onChange: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val measurer = rememberTextMeasurer()
            val base = Type.Headline
            val (style, _) = remember(name, base, constraints.maxWidth, measurer) {
                measurer.fitFigure(AnnotatedString(name), base, constraints.maxWidth)
            }
            Text(name, color = OnBgBody, style = style, modifier = Modifier.testTag("loop-exercise").semantics { heading() })
        }
        TextAction(
            stringResource(Res.string.log_change_exercise),
            onChange,
            modifier = Modifier.offset(x = TextActionInset),
            description = stringResource(Res.string.log_change_exercise_cd, name),
        )
    }
}

/** Where the exercise on screen stands. [header] names the set the next Save logs ("Set
 *  3 of 4"), [setsDone] counts the ones before it; [complete] when none is left, and
 *  [next] is then what follows it (null at the end of the session). */
internal data class LoopStand(
    val exercise: String,
    val header: String,
    val nextSet: Int,
    val setsDone: Int,
    val complete: Boolean = false,
    val next: String? = null,
)

/**
 * The largest thing on the screen: the running rest, else what [target] shows (the
 * prescription, before the first set). [lastSetSec] and [itemRestSec] are [restFace]'s.
 * The session's last set has no rest to wait for, so its rest does not show. [line] is off
 * where the rest's line would push the next set's figures out of sight.
 */
@Composable
internal fun LoopLead(stand: LoopStand, lastSetSec: Long?, itemRestSec: Int, ground: Color, line: Boolean, target: @Composable () -> Unit) {
    val run by LocalRestRunning.current.collectAsState()
    val now = rememberTicker(1000L)
    val face = restFace(run?.startMillis, run?.endAtMillis, lastSetSec, itemRestSec, now)
        ?.takeUnless { stand.complete && stand.next == null }
    if (face == null) {
        target()
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        val total = run?.let { ((it.endAtMillis - it.startMillis) / 1000L).toInt() } ?: 0
        RestClock(face, run, total)
        // Beside the form there is width for it at any height.
        if (face !is RestFace.Since && (LocalWindowLayout.current.sideControls || line && !loopIsCompact())) {
            val left = (face as? RestFace.Counting)?.leftSec ?: 0
            RestTrace(if (total > 0) 1f - left.toFloat() / total else 1f, stand.nextSet, ground = ground)
        }
        val before = when {
            stand.complete -> stringResource(Res.string.plan_item_complete)
            // The rest carries over into the next exercise.
            run != null && run?.exercise != stand.exercise && face !is RestFace.Since -> run?.exercise.orEmpty()
            stand.setsDone > 0 && face !is RestFace.Since -> stringResource(Res.string.log_set_n_logged, stand.setsDone)
            else -> ""
        }
        Ends(before, stand.next ?: stand.header)
    }
}

/** What the line above runs from and to, at its two ends. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Ends(start: String, end: String) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start, color = OnBgMuted, style = Type.Caption)
        Text(end, color = OnBgBody, style = Type.CaptionBold)
    }
}

/**
 * The rest in [Type.FigureXl]: it counts down, buzzes once at zero and counts up from
 * there. TalkBack reads the time left when it lands on the clock and hears one polite
 * announcement when the rest ends, never the ticking.
 */
@Composable
private fun RestClock(face: RestFace, run: RestRun?, totalSec: Int) {
    val over = face is RestFace.Over
    if (face !is RestFace.Since) {
        val haptic = LocalHapticFeedback.current
        // Seeded with the state at first show, so a sheet opened after the end is silent.
        var wasOver by remember(run?.endAtMillis) { mutableStateOf(over) }
        // The Profile "Rest timer alert" toggle silences the buzz, not the announcement.
        val alert by AppSettings.restAlert.collectAsState()
        LaunchedEffect(over) {
            if (over && !wasOver && alert) haptic.play(Haptic.RestOver)
            wasOver = over
        }
    }
    val clock = when (face) {
        is RestFace.Counting -> fmtClock(face.leftSec)
        is RestFace.Over -> "+" + fmtClock(face.overSec)
        is RestFace.Since -> fmtClock(face.elapsedSec)
    }
    val description = when (face) {
        is RestFace.Counting -> stringResource(Res.string.log_rest_left_cd, clock)
        is RestFace.Over -> stringResource(Res.string.plan_rest_done_cd)
        is RestFace.Since -> stringResource(Res.string.plan_since_last_set_cd)
    }
    LeadClock(
        clock = clock,
        label = stringResource(
            when (face) {
                is RestFace.Counting -> Res.string.plan_rest_left_label
                is RestFace.Over -> Res.string.plan_rest_done_label
                is RestFace.Since -> Res.string.plan_since_last_set_label
            },
        ),
        of = if (face is RestFace.Since) null else stringResource(Res.string.log_rest_of, fmtClock(totalSec)),
        modifier = Modifier.testTag("rest-readout").clearAndSetSemantics {
            contentDescription = description
            if (over) liveRegion = LiveRegionMode.Polite
        },
    )
}

/** A clock in [Type.FigureXl], with what it counts at its end, or under it at a large font. */
@Composable
private fun LeadClock(clock: String, label: String, of: String?, modifier: Modifier, color: Color = OnBgBody) {
    val words = @Composable { align: Alignment.Horizontal ->
        Column(horizontalAlignment = align) {
            Text(label, color = OnBgBody, style = Type.CardTitle)
            if (of != null) Text(of, color = OnBgMuted, style = Type.Caption)
        }
    }
    val figure = leadFigure().merge(TabularFigures)
    if (stacksFigures()) {
        Column(modifier) {
            FigureText(clock, figure, color = color)
            words(Alignment.Start)
        }
    } else {
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
            FigureText(clock, figure, Modifier.weight(1f), color = color)
            Box(Modifier.padding(bottom = Space.Md.dp)) { words(Alignment.End) }
        }
    }
}

/** A hold being timed: [elapsedSec] so far of [targetSec]. Once it gets there the clock
 *  takes the accent and says so, with one buzz and one announcement. */
@Composable
internal fun HoldClock(elapsedSec: Int, targetSec: Int) {
    val haptic = LocalHapticFeedback.current
    val reached = targetSec > 0 && elapsedSec >= targetSec
    var wasReached by remember { mutableStateOf(reached) }
    LaunchedEffect(reached) {
        if (reached && !wasReached) haptic.play(Haptic.HoldReached)
        wasReached = reached
    }
    val label = stringResource(if (reached) Res.string.log_hold_reached else Res.string.log_field_hold)
    // Without the seconds once reached, or each of them would be announced.
    val description = if (reached) label else stringResource(Res.string.ui_label_value, label, fmtClock(elapsedSec))
    LeadClock(
        clock = fmtClock(elapsedSec),
        label = label,
        of = stringResource(Res.string.log_rest_of, stringResource(Res.string.log_band_hold, targetSec)).takeIf { targetSec > 0 },
        modifier = Modifier.testTag("hold-readout").clearAndSetSemantics {
            contentDescription = description
            if (reached) liveRegion = LiveRegionMode.Polite
        },
        color = if (reached) Accent else OnBgBody,
    )
}

/** "New best: estimated max 140 kg". The core sends a best neither for a day training is
 *  held nor under 18. */
@Composable
internal fun newBestText(best: BestView): String = if (best.kind == BestKind.Variant) {
    stringResource(Res.string.finish_new_best)
} else {
    stringResource(Res.string.log_new_best, best.measure, figureText(best.value))
}

/** The set just logged, where the lifter looks for it, with the two ways to correct it.
 *  [record] is the new best this set made. Both are spoken as they appear. */
@Composable
internal fun LoggedSetRow(text: String, record: String?, onEdit: (() -> Unit)?, onUndo: (() -> Unit)?) {
    val measurer = rememberTextMeasurer()
    val style = Type.Body
    val density = LocalDensity.current
    val editDescription = stringResource(Res.string.log_edit_set_cd, text)
    val undoDescription = stringResource(Res.string.log_undo_cd, text)
    BesideOrStacked(
        lead = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
                Text(
                    text,
                    color = OnBgBody,
                    style = style,
                    modifier = Modifier.testTag("logged-set").semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (record != null) Tag(record, TagTone.Record, Modifier.testTag("new-best").semantics { liveRegion = LiveRegionMode.Polite })
            }
        },
        trail = {
            Row(Modifier.offset(x = TextActionInset)) {
                if (onEdit != null) TextAction(stringResource(Res.string.log_edit), onEdit, description = editDescription)
                if (onUndo != null) TextAction(stringResource(Res.string.log_undo), onUndo, description = undoDescription)
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { _, trailWidth, width ->
        measurer.measure(text, style, constraints = Constraints(maxWidth = (width - trailWidth).coerceAtLeast(0)), density = density).lineCount <= 2
    }
}

/** The coach's in-session cue: one line and its one-tap actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LoopCue(text: String, load: Pair<String, () -> Unit>?, onEndExercise: (() -> Unit)?) {
    val actions = listOfNotNull(load, onEndExercise?.let { stringResource(Res.string.log_cue_end_exercise) to it })
    val line = @Composable { modifier: Modifier ->
        Text(
            text,
            color = OnBgBody,
            style = Type.Caption,
            modifier = modifier.testTag("loop-cue").semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (actions.size == 1 && !stacksFigures()) {
        val (label, act) = actions.single()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
            line(Modifier.weight(1f))
            TextAction(label, act, Modifier.offset(x = TextActionInset))
        }
        return
    }
    Column {
        line(Modifier)
        FlowRow(Modifier.offset(x = -TextActionInset), horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
            actions.forEach { (label, act) -> TextAction(label, act) }
        }
    }
}

/** One step of a [FigureField]: by how much, spoken with [unit], and what it does (null
 *  while there is no value to step from). */
internal class FigureStep(val by: Double, val unit: String, val onStep: (() -> Unit)?)

/**
 * A value of the set as a large figure: a tap on it opens the keypad, the discs step it.
 * [caption] is the line under it (a hint, the plates), kept free when empty so that a
 * value changing never moves the layout. Spoken as "[label], 120 kg".
 */
@Composable
internal fun FigureField(
    label: String,
    value: String,
    unit: String,
    style: TextStyle,
    steps: List<FigureStep>,
    active: Boolean,
    onOpen: () -> Unit,
    caption: String? = null,
    invalid: Boolean = false,
    // The word shown in place of a value of zero ("Bodyweight").
    zeroWord: String? = null,
) {
    val spoken = if (value.isEmpty()) label else "$label, $value $unit"
    val figure = @Composable { modifier: Modifier ->
        Box(
            modifier
                .heightIn(min = LargeControlHeight)
                .clip(AppShapes.Well)
                .then(if (active) Modifier.background(BgSunken).padding(horizontal = Space.Md.dp) else Modifier)
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics { contentDescription = spoken },
            contentAlignment = Alignment.CenterStart,
        ) {
            when {
                value.isEmpty() -> FigureText(EmptyValuePlaceholder, style, unit = unit, color = OnBgFaint)
                zeroWord != null && !active -> FigureText(zeroWord, Type.FigureSm)
                else -> FigureText(value, style, unit = unit, color = if (invalid) DangerText else OnBgBody)
            }
        }
    }
    val discs = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) { steps.forEach { StepDisc(it) } }
    }
    Column {
        if (stacksFigures()) {
            figure(Modifier.fillMaxWidth())
            discs()
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                figure(Modifier.weight(1f))
                discs()
            }
        }
        if (caption != null) {
            Text(
                caption,
                color = if (invalid) DangerText else OnBgMuted,
                style = Type.Caption,
                minLines = 1,
                // The line belongs to the field ("Tap to enter a weight"), so a tap on it
                // counts. TalkBack has the figure as the control.
                modifier = Modifier.fillMaxWidth().pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown()
                        if (waitForUpOrCancellation() != null) onOpen()
                    }
                },
            )
        }
    }
}

@Composable
private fun StepDisc(step: FigureStep) {
    val amount = fmtLosslessPrefill(abs(step.by))
    val description = stringResource(if (step.by < 0) Res.string.ui_cd_adjust_sub else Res.string.ui_cd_adjust_add, amount, step.unit)
    Box(
        Modifier
            .sizeIn(minWidth = LargeControlHeight, minHeight = LargeControlHeight)
            .clip(AppShapes.Pill)
            .background(BgSunken)
            .clickable(enabled = step.onStep != null, role = Role.Button) { step.onStep?.invoke() }
            .semantics { contentDescription = description }
            .padding(horizontal = Space.Md.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            (if (step.by < 0) "\u2212" else "+") + amount,
            color = if (step.onStep != null) OnBgBody else OnBgFaint,
            style = Type.CardTitle,
            maxLines = 1,
        )
    }
}

/** The effort scale, in reps left: 4+ / 3 / 2 / 1 / 0, stored as the RIR-based
 *  RPE the core reads ([rpeOfRepsLeft]; the open-ended cell as its lowest reserve). */
internal val RepsLeftValues = (CoreConstants.OPEN_ENDED_RIR.toInt() downTo 0).map { rpeOfRepsLeft(it.toDouble()) }

/** The effort scale as one row of cells, reps left ("4+" … "0"), filled when picked.
 *  Tapping the picked cell clears it ([onPick] null). An older entry's half point
 *  matches no cell; its label states it. TalkBack reads "2 reps left". */
@Composable
internal fun EffortScaleRow(current: Double?, onPick: (Double?) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("effort-scale").selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        RepsLeftValues.forEach { v ->
            val selected = current == v
            val rir = repsLeft(v)
            val description = when {
                isOpenEnded(rir) -> stringResource(Res.string.log_effort_cd_4plus)
                rir == 1.0 -> stringResource(Res.string.log_effort_cd_1)
                else -> stringResource(Res.string.log_effort_cd, repsLeftFigure(v))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = ActionMinHeight)
                    .clip(AppShapes.Well)
                    .background(if (selected) Accent else BgElevated)
                    .selectable(selected = selected, role = Role.RadioButton) { onPick(if (selected) null else v) }
                    .semantics { contentDescription = description }
                    .padding(vertical = Space.Md.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(repsLeftFigure(v), color = choiceCellContent(selected), style = Type.CardTitle, maxLines = 1)
            }
        }
    }
}

/** The warm-up ramp before the first work set of a barbell lift: one cell per step
 *  ("Bar", then the figures) with its reps under it, each a single tap that logs that
 *  warm-up. A step whose load is already logged today ([doneKg]) is filled and reads
 *  "✓ ×5"; it stays tappable for a repeat. */
@Composable
internal fun WarmUpRow(steps: List<WarmUpStep>, doneKg: List<Double>, weightUnit: WeightUnit, onLog: (WarmUpStep) -> Unit) {
    val barLabel = stringResource(Res.string.log_warmup_bar)
    val doneState = stringResource(Res.string.log_warmup_done_state)
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("warmup-row"),
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        steps.forEach { step ->
            val done = doneKg.any { abs(it - step.kg) < 1e-3 }
            val load = "${loadFigure(step.kg, weightUnit)}\u00A0${weightSuffix(weightUnit)}"
            val description = stringResource(Res.string.log_warmup_cd, "$load × ${step.reps}")
            val ink = if (done) BgSunken else OnBgBody
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = ActionMinHeight)
                    .clip(AppShapes.Well)
                    .background(if (done) Lift else BgElevated)
                    .clickable(role = Role.Button) { onLog(step) }
                    .semantics {
                        contentDescription = description
                        if (done) stateDescription = doneState
                    }
                    .padding(vertical = Space.Sm.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(if (step.bar) barLabel else loadFigure(step.kg, weightUnit), color = ink, style = Type.BodyBold, maxLines = 1)
                // The check is on the shorter line: at 200 % font a quarter-width cell
                // holds "62.5" but not "✓ 62.5".
                Text(if (done) "\u2713\u00A0\u00D7${step.reps}" else "\u00D7${step.reps}", color = ink, style = Type.Caption, maxLines = 1)
            }
        }
    }
}

/** The control gives a little under the finger, and not at all with animations off. */
@Composable
internal fun Modifier.pressesIn(): Modifier {
    var down by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (down) PressedScale else 1f, Motion.spec(Motion.Node))
    val still = LocalReducedMotion.current
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            down = true
            waitForUpOrCancellation()
            down = false
        }
    }.scale(if (still) 1f else scale)
}

private const val PressedScale = 0.96f

/** The prescription in the place of the rest, before the first set: its sets × reps, then
 *  the set that is next and the whole line as the core words it. */
@Composable
internal fun TargetLead(header: String, item: PrescriptionView, lastTime: String?) {
    val figure = targetFigure(currentResources(), item)
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        // The line under it says the same in words.
        if (figure != null) FigureText(figure.first, leadFigure(), Modifier.fillMaxWidth().clearAndSetSemantics {}, unit = figure.second)
        SetWords(header, item, lastTime)
    }
}

/** [item]'s sets by its reps or seconds with their unit ("4 × 5–8" and "reps"), or null
 *  when the plan names neither. */
internal fun targetFigure(res: PlatformResources, item: PrescriptionView): Pair<String, String>? {
    val (count, unit) = when {
        item.timed_hold && item.hold_low_sec > 0 -> band(item.hold_low_sec, item.hold_high_sec) to res.getString(Res.string.log_unit_seconds)
        item.reps_low > 0 -> band(item.reps_low, item.reps_high).let { it to res.getQuantityString(Res.plurals.log_unit_reps, maxOf(item.reps_low, item.reps_high)) }
        else -> return null
    }
    return "${plannedSetCount(item)}\u00A0×\u00A0$count" to unit
}

/** The set that is next, and its prescription as the core words it. */
@Composable
internal fun SetWords(header: String, item: PrescriptionView?, lastTime: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        Text(header, color = OnBgBody, style = Type.CardTitle)
        if (!item?.face_detail.isNullOrBlank()) Text(item.face_detail, color = OnBgMuted, style = Type.Body)
        if (lastTime != null) Text(lastTime, color = OnBgMuted, style = Type.Caption)
        if (item?.calis?.needs_effort_rating == true) {
            Text(stringResource(Res.string.plan_calis_rate_effort), color = OnBgMuted, style = Type.Caption)
        }
    }
}

private fun band(low: Int, high: Int): String = if (high > low) "$low\u2013$high" else "$low"

/** The exercise is complete and no rest runs: its sets, or the session's once [next] is
 *  null and nothing follows. */
@Composable
internal fun DoneLead(items: List<PrescriptionView>, item: PrescriptionView?, next: String?) {
    val sets = if (next != null) item?.sets_done ?: 0 else items.sumOf { it.sets_done }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        FigureText("$sets", leadFigure(), unit = pluralStringResource(Res.plurals.log_unit_sets, sets))
        Ends(stringResource(Res.string.plan_item_complete), next ?: stringResource(Res.string.log_this_session))
    }
}
