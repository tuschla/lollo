package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.milestone.resources.Res
import app.milestone.resources.log_add_exercise
import app.milestone.resources.log_cue_use_load
import app.milestone.resources.log_discard_confirm
import app.milestone.resources.log_effort_after_set
import app.milestone.resources.log_exercise_search_hint
import app.milestone.resources.log_field_added_load
import app.milestone.resources.log_field_bodyweight
import app.milestone.resources.log_field_exercise
import app.milestone.resources.log_field_hold
import app.milestone.resources.log_field_reps
import app.milestone.resources.log_field_rpe
import app.milestone.resources.log_field_weight
import app.milestone.resources.log_finish_log_it
import app.milestone.resources.log_finish_unsaved_body
import app.milestone.resources.log_finish_unsaved_title
import app.milestone.resources.log_hint_enter_weight
import app.milestone.resources.log_hint_first_weight
import app.milestone.resources.log_hold_start
import app.milestone.resources.log_hold_stop
import app.milestone.resources.log_keep_editing
import app.milestone.resources.log_last_time
import app.milestone.resources.log_logged_set
import app.milestone.resources.log_optional
import app.milestone.resources.log_plates_per_side
import app.milestone.resources.log_primary_extra_set
import app.milestone.resources.log_primary_finish_session
import app.milestone.resources.log_primary_next
import app.milestone.resources.log_primary_set_n
import app.milestone.resources.log_primary_set_n_of_n
import app.milestone.resources.log_rest_notif_extra_set
import app.milestone.resources.log_rpe_target_hint
import app.milestone.resources.log_set_done
import app.milestone.resources.log_set_header_n
import app.milestone.resources.log_set_header_n_of_n
import app.milestone.resources.log_set_line_effort
import app.milestone.resources.log_set_title_edit
import app.milestone.resources.log_set_title_new
import app.milestone.resources.log_unit_reps
import app.milestone.resources.log_unit_seconds
import app.milestone.resources.log_warmup_hint
import app.milestone.resources.log_warmup_label
import app.milestone.resources.log_warmup_logged
import app.milestone.resources.plan_set_not_counted
import app.milestone.resources.ui_keypad_range_hint
import app.milestone.resources.ui_label_value
import kotlin.math.abs
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The set logger. In today's session it is a loop that fills its sheet: the exercise and
 * the session's line on top, the running rest (before the first set, the prescription)
 * as the largest thing on the screen, the set just logged with its Undo, and at the
 * bottom, in thumb reach, the next set's figures, its effort and the action that logs
 * it. A past day's set and an edited one are a form with the same figures.
 *
 * It emits [Event.LogSet], or [Event.AmendSet] in EDIT mode, with the user's own
 * exercise, weight, reps and effort; the core derives e1RM and RIR. A set that surely
 * counts is marked on the tap ([withPending]) and taken back if the core refuses it.
 * The weight is the keypad's buffer as typed, so an invalid buffer blocks Save.
 */
@Composable
fun LogSetEditor(
    // The model's exercise lists every host builds the same way: quick picks,
    // hold rungs (logged in seconds, the weight field relabelled "added load") and
    // pure-bodyweight rungs (no weight field).
    inputs: SetEditorInputs = SetEditorInputs(),
    // Non-null → EDIT mode: prefill from this logged set and emit
    // an AmendSet targeting its entry_id instead of a fresh LogSet.
    initial: LiftResultView? = null,
    // NEW-mode coach prefill; ignored when initial != null (EDIT wins).
    prescription: PrescriptionView? = null,
    // NEW-mode exercise to open on when there is no prescription (a calisthenics
    // rung picked from the Log chooser): re-seeded like a quick-pick chip.
    initialExercise: String? = null,
    // Today's actionable session, for the gym-floor loop: the live "Set k of N",
    // the prescribed rest, and the "Next: <exercise>" jump once the current item
    // completes. Null when not logging today's live plan (past-day / blank entry).
    planSession: SessionPlanView? = null,
    // The user's own logged sets (chronological): a chip switch to an off-plan
    // lift re-seeds from its last set, and the loop counts/edits today's sets.
    recentLifts: List<LiftResultView> = emptyList(),
    // Display unit for the weight field. The WIRE value is always kg (the core is
    // SI); lb is a pure display edge: prefill converts kg→lb, Save converts lb→kg.
    weightUnit: WeightUnit = WeightUnit.Kg,
    // Seed the stamp to a plan day's local noon when logging a PAST prescribed
    // session from the week strip; null falls back to now. Chip stays editable.
    initialObservedAt: Long? = null,
    // The coach's adjustments (model.adjustments) and session-review verdicts
    // (model.review_adjustments): the loop shows the current exercise's
    // in-session cue from them, with its one-tap actions.
    adjustments: List<AdjustmentView> = emptyList(),
    reviewAdjustments: List<AdjustmentView> = emptyList(),
    onClose: () -> Unit = {},
    // Close the whole sheet: the after-Save close for an EDIT (amend) or a
    // past-day set, and the planned loop's X. A NEW today set loops instead.
    onDone: () -> Unit = {},
    // The loop's "Done for now" / "Finish session": closes the sheet like [onDone]; the
    // host also returns Today to its top.
    onFinish: () -> Unit = onDone,
    onSave: (Event) -> Unit,
) {
    val ctx = currentPlatformContext()
    val res = currentResources()
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    // Cue loads are applied in today's loop: a past day's entry never reads them.
    val cueFor: (PrescriptionView) -> AppliedCue? = if (initialObservedAt == null) AppliedCueLoads::forItem else { _ -> null }
    val rx = if (initial == null) prescription?.let { prescriptionPrefill(it, weightUnit, cueFor(it)) } else null
    // Field seeds: an edited row prefills from itself, a coach prescription seeds a
    // NEW entry, and a blank open seeds NOTHING (empty exercise/weight, no
    // reps or effort) so the editor fabricates no entry (HARD RULE 1).
    val seed = remember(initial, rx, weightUnit) { freshSetSeed(initial, rx, weightUnit) }
    // Effort is a per-set self-report: a NEW set starts unrated (the coach's target is
    // only a hint on the scale), an untouched Save logs it unrated (0.0, which the
    // core reads as "not recorded"), and it is never carried into the next set.
    var fields by rememberSaveable(stateSaver = SetEditorState.Saver) { mutableStateOf(SetEditorState.from(seed)) }
    val exerciseKey = remember(fields.exercise) { nameKey(fields.exercise) }
    val holdSet = remember(inputs.holdExercises) { nameKeys(inputs.holdExercises.toList()).toHashSet() }
    // Hold mode follows the CURRENT exercise: a prescribed hold rung, OR editing an
    // existing hold set while its exercise is unchanged ([sameExercise], the match
    // Save resolves the name with). Renaming an edited hold set to a barbell lift
    // drops hold mode (so it can't emit a "Bench - 30 s hold" row or pollute the
    // Bench e1RM with a phantom 1-rep set).
    val holdMode = exerciseKey in holdSet ||
        (initial?.hold_sec != null && sameExercise(fields.exercise, initial.exercise))
    // A pure-bodyweight rung (prescribed added load 0) has no weight to enter, so
    // the field + keypad below are hidden. Follows the CURRENT exercise like
    // holdMode; in EDIT mode only when the logged weight is already 0, so editing a
    // weighted set can never silently drop its load.
    val bodyweightSet = remember(inputs.bodyweightExercises) { nameKeys(inputs.bodyweightExercises.toList()).toHashSet() }
    val bodyweightMode = exerciseKey in bodyweightSet &&
        (initial?.weight_kg ?: 0.0) == 0.0
    // Auto-manage the (added-)load buffer only for a blank, no-load editor as the
    // user types a hold-rung name: reset to "0" (hold) / "" (reps). A reseeded or
    // hand-entered load (weightVerbatim set / weightFresh cleared) is left untouched.
    // Saveable, so a rotation (a new composition, same mode) does not reset it again.
    var appliedHoldMode by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(holdMode) {
        if (appliedHoldMode == holdMode) return@LaunchedEffect
        appliedHoldMode = holdMode
        if (initial == null && fields.weightFresh && fields.weightVerbatim == null) {
            fields = fields.copy(weightText = if (holdMode) "0" else "")
        }
    }
    // An untouched loop set is stamped when it is logged: the rest timer and set order
    // read these stamps.
    val time = rememberEntryTime { initial?.observed_at?.takeIf { it > 0 } ?: initialObservedAt }
    var dirty by rememberSaveable { mutableStateOf(false) }
    // The gym-floor loop: every NEW set logged for today (from the plan, the
    // "Today's plan" tile, or a one-off "Log set") keeps the sheet open and
    // re-seeds for the next set. A past-day log (initialObservedAt set) and an EDIT
    // close on Save.
    val loop = initial == null && initialObservedAt == null
    // "Done for now" with an entered-but-unlogged set asks first: log it, discard it, or
    // keep editing. A clean editor (an untouched re-seed) closes without asking.
    var confirmDone by rememberSaveable { mutableStateOf(false) }
    var logged by rememberSaveable(stateSaver = LoggedSet.Saver) { mutableStateOf(null) }
    // Sets sent to the core and not in its view yet, and the set whose Undo is on its way.
    var pending by remember { mutableStateOf(emptyList<PendingSet>()) }
    var undoneId by remember { mutableStateOf<Long?>(null) }
    // A just-logged set whose warm-up verdict (`qualifies`) is pending from the core.
    var pendingQualifyId by rememberSaveable { mutableStateOf<Long?>(null) }
    // A set of today's opened for editing from the loop, by entry id,
    // re-resolved against the live list so it survives
    // rotation; the nested edit's own guard (an outside tap closes it only clean).
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val editGuard = remember { EditorGuard() }
    // Sets logged in this loop (work sets and warm-ups).
    var loggedHere by rememberSaveable { mutableStateOf(0) }
    // Clock times of the last one-tap warm-up and the last loop set, for the
    // double-tap guard.
    var lastWarmUpAt by remember { mutableStateOf<Long?>(null) }
    var lastSetAt by remember { mutableStateOf<Long?>(null) }
    // The new exercise name the user confirmed with "+ Add …".
    var addedName by rememberSaveable { mutableStateOf<String?>(null) }
    // The exercise picker: open until there is an exercise, then behind "Change".
    var pickerOpen by rememberSaveable { mutableStateOf(fields.exercise.isBlank()) }
    // The harder or easier variant just picked: the fields move to it once the plan has it.
    var pickedRung by rememberSaveable { mutableStateOf<String?>(null) }
    // The figure the keypad types into: opened by a tap on it, folded by the Done key,
    // picking an effort, a chip switch, or a save.
    var keypad by rememberSaveable { mutableStateOf<SetField?>(null) }
    // The next key starts a fresh number: set by a tap on the figure. Not
    // `fields.weightFresh`, which says the seeded kg is still the one to save.
    var keypadFresh by rememberSaveable { mutableStateOf(true) }
    // A hold being timed: when it started ([AppClock] millis).
    var holdStart by rememberSaveable { mutableStateOf<Long?>(null) }
    // While the exercise search has focus the pinned effort row steps aside, so the
    // "+ Add" row is never under it.
    var searchFocused by remember { mutableStateOf(false) }

    val items = remember(planSession, pending) { planSession?.items.orEmpty().map { it.withPending(pending) } }
    // The open plan item this exercise belongs to (by name), if any. Never a run
    // item, so a free set on a run day shows no run prescription.
    val liveItem = planItemFor(items, fields.exercise)
    // The plan item behind the current exercise: today's live item, else the NEW
    // entry's prescription while its exercise is still the one typed.
    val currentItem = liveItem ?: prescription?.takeIf {
        initial == null && it.exercise.isNotBlank() && sameExercise(it.exercise, fields.exercise)
    }
    // The weight of a hold or a calisthenics rung is added to body weight.
    val addedLoad = holdMode || currentItem?.calis != null
    // The coach's effort target for the current exercise: a hint on the scale only,
    // and none for a ballistic power item (max intent, never rated toward a target).
    val targetRpe = if (currentItem?.calis?.ballistic == true) {
        null
    } else {
        liveItem?.target_rpe
            ?: rx?.takeIf { sameExercise(it.exercise, fields.exercise) }?.targetRpe
    }
    val dayStartSec = localDayStartSec(AppClock.nowSec())
    val todaySets = remember(recentLifts, liveItem, fields.exercise, dayStartSec, undoneId) {
        todaySetsFor(fields.exercise, liveItem, recentLifts, dayStartSec).filter { it.entry_id != undoneId }
    }
    val lastSet = todaySets.lastOrNull()
    val setsToday = todaySets.size + pending.count { p -> p.exercise == fields.exercise && todaySets.none { it.entry_id == p.entryId } }
    // Any set logged today, of any exercise: the loop's "Done for now" shows from then on.
    val loggedToday = loggedHere > 0 || remember(recentLifts, dayStartSec) { recentLifts.any { it.observed_at >= dayStartSec } }
    val todayOpen = remember(planSession) {
        planSession?.items.orEmpty().filter { !it.done }.map { it.exercise }
    }
    val quickPicks = remember(fields.exercise, todayOpen, inputs) {
        quickPickCandidates(fields.exercise, todayOpen, inputs.recentExercises, inputs.plannedExercises)
    }
    // Every spelling the app already knows, so a name typed in another case is
    // saved under its known form.
    val knownNames = remember(planSession, inputs) {
        planSession?.items.orEmpty().map { it.exercise } + inputs.recentExercises + inputs.plannedExercises
    }
    // Weight, reps and effort show once the exercise is settled, never for a
    // half-typed search term.
    val presetExercise = initialExercise ?: prescription?.exercise
    val chosen = remember(fields.exercise, knownNames, addedName, presetExercise, initial) {
        exerciseChosen(
            fields.exercise,
            knownNames,
            added = addedName,
            preset = presetExercise,
            editing = initial != null,
        )
    }
    // Today's planned loop (opened from a plan item): X returns to Today. It, and
    // any loop once a set is logged in it, closes via X or "Done for now" only. Decided
    // at open: a variant picked in the loop takes the opened item out of the plan.
    val plannedLoop = loop && rememberSaveable { prescription != null }
    val sheetLocked = plannedLoop || (loop && loggedHere > 0)

    // Keep the screen on while the loop is open: a rest is longer than a typical
    // screen timeout, and the countdown should stay readable between sets.
    if (loop) {
        KeepScreenOn()
        RestAlarmInAppScope()
    }

    fun openKeypad(field: SetField) {
        focusManager.clearFocus()
        keypadFresh = true
        keypad = field
    }

    // An answer given outside the keypad folds it.
    fun edit(to: SetEditorState) {
        fields = to
        keypad = null
        focusManager.clearFocus()
        dirty = true
    }

    // Re-seed every editable field for [name] ([reseededTo]). The loop's "Next"
    // only loads the coach seed, so it leaves the editor clean (a plain Finish
    // after it needs no prompt); a chip switch is the user's own edit and marks
    // it dirty.
    fun reseedTo(name: String, markDirty: Boolean = true) {
        fields = fields.reseededTo(name, items, recentLifts, weightUnit, cueFor)
        pickerOpen = false
        keypad = null
        holdStart = null
        focusManager.clearFocus()
        dirty = markDirty
    }

    // A chooser-picked exercise (no prescription) seeds like a chip pick, from its
    // last logged set when there is one. Once only: a re-composition after the
    // user typed never re-seeds.
    LaunchedEffect(Unit) {
        val name = initialExercise
        if (name != null && initial == null && rx == null && fields.exercise.isBlank()) {
            reseedTo(name, markDirty = false)
        }
    }
    LaunchedEffect(pickedRung, planSession) {
        val name = pickedRung ?: return@LaunchedEffect
        if (planItemFor(items, name) != null) {
            pickedRung = null
            reseedTo(name, markDirty = false)
        }
    }

    // After a warm-up (a loop save the core marks not-qualifying), the next set is
    // the working set: restore the prescribed load instead of repeating the warm-up
    // load. Only while the weight is still untouched, and only when the plan
    // prescribes a load. A qualifying set keeps the repeat-last-set behaviour.
    LaunchedEffect(pendingQualifyId, liveItem?.logged_sets) {
        val id = pendingQualifyId ?: return@LaunchedEffect
        val item = liveItem
        if (item == null) {
            pendingQualifyId = null
            return@LaunchedEffect
        }
        val set = item.logged_sets.firstOrNull { it.entry_id == id } ?: return@LaunchedEffect
        pendingQualifyId = null
        if (!set.qualifies && fields.weightFresh) {
            fields = fields.withWorkingLoad(item, holdMode, weightUnit, cueFor)
        }
    }

    // Behind every set sent so far in the core's queue: a set still missing from its view
    // was refused (the sheet's snackbar says so). Its mark, its line and its rest go, and
    // the fields come back unless the user has moved on.
    LaunchedEffect(logged?.entryId) {
        val last = logged?.takeIf { loop } ?: return@LaunchedEffect
        // Only these: another set may be sent while this waits.
        val sent = pending
        EventDispatcher.exclusive { null }
        val saved = EventDispatcher.model.value?.lifts.orEmpty().mapTo(HashSet()) { it.entry_id }
        val refused = sent.filter { it.entryId !in saved }
        refused.lastOrNull { !it.warmUp && it.after == fields }?.let {
            fields = it.before
            dirty = true
        }
        if (last.entryId !in saved && logged?.entryId == last.entryId) {
            if (last.startedRest) RestAlarm.cancel(ctx)
            logged = null
            lastSetAt = null
        }
        pending = pending - refused.toSet()
    }
    LaunchedEffect(recentLifts) {
        val shown = recentLifts.mapTo(HashSet()) { it.entry_id }
        pending = pending.filter { it.entryId !in shown }
    }

    val weightParsed = fields.weightText.toDoubleOrNull()
    // Ranges/chips read in the displayed unit. The lb bound is the EXACT converted
    // kg ceiling (881.85 lb, not a rounded 880) so a wire-valid near-max kg value
    // stays editable in lb mode; the range hint rounds it for display but
    // validation uses the exact bound.
    val weightMax = if (weightUnit == WeightUnit.Lb) kgToLb(SetWeightMaxKg) else SetWeightMaxKg
    val weightValid = weightParsed != null && weightParsed in 0.0..weightMax
    // An empty buffer is "not entered yet", not an error (unlike an out-of-range
    // value): no red, and Save stays gated on a parsed weight.
    val weightEmpty = fields.weightText.isBlank()
    val saveEnabled = fields.exercise.isNotBlank() && (bodyweightMode || weightValid) &&
        (if (holdMode) fields.holdSec > 0 else fields.reps != null)

    // Log the current set. In the loop the editor then re-seeds for the next set
    // from the values just SAVED (an untouched Save repeats the load actually
    // logged; a fresh entry_id + stamp are minted next time), effort resets to
    // unrated, the rest timer starts, and an undo is offered; otherwise the sheet
    // closes. False when the weight buffer doesn't parse, or for a loop's repeat tap,
    // whichever of its buttons it lands on.
    fun commitSet(): Boolean {
        val kg = resolveSaveWeightKg(bodyweightMode, fields.weightFresh, fields.weightVerbatim, fields.weightText, weightUnit)
            ?: return false
        if (loop) {
            val now = AppClock.nowMillis()
            if (!loopSaveAccepted(lastSetAt, now)) return false
            lastSetAt = now
            haptic.play(Haptic.SetLogged)
        }
        val stamp = time.sec
        val name = resolveExerciseName(fields.exercise, knownNames)
        val setReps = if (holdMode) 1 else (fields.reps ?: 1)
        val setHold = if (holdMode) fields.holdSec else null
        val effort = fields.rpe
        val ev = setEditEvent(initial, name, kg, setReps, effort ?: 0.0, stamp, holdSec = setHold)
        onSave(ev)
        if (ev is Event.LogSet && loop) {
            val rest = liveItem?.rest_sec ?: 0
            val before = fields
            fields = fields.afterLoggedSet(name, kg)
            logged = LoggedSet(
                ev.entryId,
                liveItem?.exercise ?: name,
                liftSetLine(res, setHold, kg, setReps, effort ?: 0.0, effort != null, weightUnit, added = addedLoad),
                number = if (liveItem == null) setsToday + 1 else nextSetNumber(liveItem).takeUnless { liveItem.done },
                startedRest = rest > 0,
            )
            pending = pending + PendingSet(
                ev.entryId, liveItem?.exercise ?: name, kg,
                counts = liveItem != null && surelyCounts(liveItem, kg), warmUp = false, before = before, after = fields,
            )
            pendingQualifyId = ev.entryId
            if (rest > 0) RestAlarm.schedule(ctx, rest, liveItem?.exercise ?: name)
            time.picked = null
            keypad = null
            pickerOpen = false
            loggedHere += 1
            dirty = false
        } else {
            onDone()
        }
        return true
    }

    // One tap logs a warm-up step at its own load and reps: unrated, no rest
    // timer, and the working load stays in the field for the first work set.
    fun logWarmUp(step: WarmUpStep) {
        val item = liveItem ?: return
        val now = AppClock.nowMillis()
        if (!loopSaveAccepted(lastWarmUpAt, now)) return
        lastWarmUpAt = now
        val ev = Event.LogSet(item.exercise, step.kg, step.reps, 0.0, AppClock.nowSec())
        haptic.play(Haptic.SetLogged)
        onSave(ev)
        logged = LoggedSet(ev.entryId, item.exercise, liftSetLine(res, null, step.kg, step.reps, 0.0, false, weightUnit), number = null, warmUp = true)
        pending = pending + PendingSet(ev.entryId, item.exercise, step.kg, counts = false, warmUp = true, before = fields, after = fields)
        loggedHere += 1
    }

    fun undo(set: LoggedSet) {
        onSave(Event.DeleteEntry(EntryKind.Set, set.entryId))
        if (set.startedRest) RestAlarm.cancel(ctx)
        undoneId = set.entryId
        pending = pending.filter { it.entryId != set.entryId }
        pendingQualifyId = null
        logged = null
    }

    fun pickRung(ladder: LadderId, rung: CalisRungView) {
        pickedRung = rung.name
        onSave(Event.SetCalisthenicsRung(ladder, rung.rung, AppClock.nowSec()))
    }

    val nextItem = if (loop && liveItem?.done == true) nextOpenItem(items, fields.exercise) else null
    val primary = loopPrimaryAction(loop, liveItem, nextItem, fields.exercise.isNotBlank(), dirty)
    val timing = holdMode && holdStart != null
    val primaryLabel = if (timing) {
        stringResource(Res.string.log_hold_stop)
    } else {
        when (primary) {
            LoopPrimary.Save -> null
            LoopPrimary.LogPlannedSet -> liveItem?.let {
                stringResource(Res.string.log_primary_set_n_of_n, nextSetNumber(it), plannedSetCount(it))
            }
            LoopPrimary.LogExtraSet -> stringResource(Res.string.log_primary_extra_set)
            LoopPrimary.Next -> stringResource(Res.string.log_primary_next, nextItem?.exercise.orEmpty())
            LoopPrimary.FinishSession -> stringResource(Res.string.log_primary_finish_session)
            LoopPrimary.LogOffPlanSet -> stringResource(Res.string.log_primary_set_n, setsToday + 1)
            LoopPrimary.LogBlank -> stringResource(Res.string.log_set_title_new)
        }
    }
    val barKg = if (addedLoad || !chosen || !weightValid) null else weightParsed?.let { if (weightUnit == WeightUnit.Lb) lbToKgWire(it) else it }
    val plates = remember(exerciseKey, barKg, weightUnit) { barKg?.let { platesFor(fields.exercise, it, weightUnit) }.orEmpty() }
    // The seconds held so far become the set's.
    fun stopHold() {
        val start = holdStart ?: return
        fields = fields.copy(holdSec = ((AppClock.nowMillis() - start) / 1000L).toInt().coerceIn(1, SetCountMax))
        holdStart = null
    }
    val movesOn = primary == LoopPrimary.Next || primary == LoopPrimary.FinishSession
    // Leaving the loop ("Done for now", "Finish session") ends a running rest and
    // its countdown notification; the X keeps it (Today shows it as a pill).
    val finishLoop: () -> Unit = {
        if (loop) RestAlarm.cancel(ctx)
        onFinish()
    }
    // The rest countdown notification names the set this loop logs next.
    if (loop) {
        val kg = resolveSaveWeightKg(bodyweightMode, fields.weightFresh, fields.weightVerbatim, fields.weightText, weightUnit)
        val load = restNextLoad(res, if (holdMode) fields.holdSec else null, kg, fields.reps, bodyweightMode, weightUnit)
        val next = restNextSet(res, primary, fields.exercise.trim(), liveItem, nextItem, setsToday + 1, load)
        val run = RestAlarm.running.collectAsState().value
        LaunchedEffect(run, next) { RestAlarm.setNextSet(ctx, next) }
    }

    // The coach's in-session cue for the exercise being lifted (from its first
    // logged set on), with its load change and "End exercise" as one-tap actions.
    val cue = if (loop && liveItem != null && !liveItem.done && liveItem.logged_sets.isNotEmpty()) {
        inSessionCue(liveItem.exercise, adjustments, reviewAdjustments)?.takeIf { it.summary.isNotBlank() }
    } else {
        null
    }
    // The load action hides once the field already holds that load.
    val cueLoadKg = cue?.suggested_load_kg?.takeIf { s ->
        !(fields.weightFresh && fields.weightVerbatim?.let { abs(it - s) < 1e-6 } == true)
    }
    val cueLoad: Pair<String, () -> Unit>? = cueLoadKg?.let { kg ->
        stringResource(Res.string.log_cue_use_load, "${loadFigure(kg, weightUnit)}\u00A0${weightSuffix(weightUnit)}") to {
            fields = fields.copy(weightText = loadFigure(kg, weightUnit), weightVerbatim = kg, weightFresh = true)
            keypad = null
            liveItem?.let { AppliedCueLoads.record(it, kg) }
        }
    }
    // Barbell warm-ups before the first work set (the core's ramp, empty off the
    // straight barbell).
    val workKg = liveItem?.let { it.load_kg ?: it.suggested_load_kg }
    val warmUpExercise = liveItem?.exercise?.takeIf {
        loop && !liveItem.done && liveItem.sets_done == 0 && !holdMode && !bodyweightMode
    }
    val warmUps = remember(warmUpExercise, workKg, weightUnit) {
        if (warmUpExercise != null && workKg != null) warmUpSteps(workKg, weightUnit, warmUpExercise) else emptyList()
    }
    // Warm-up loads already logged today (the core marks them not qualifying).
    val warmUpsDoneKg = liveItem?.logged_sets.orEmpty().filter { !it.qualifies }.map { it.weight_kg } +
        pending.filter { it.warmUp }.map { it.weightKg }

    // The set the loop shows as logged: the one logged here, else the exercise's newest
    // of today, which can only be edited.
    val shownSet = logged ?: lastSet?.takeIf { loop }?.let { s ->
        val counted = liveItem?.logged_sets?.filter { it.qualifies }?.indexOfFirst { it.entry_id == s.entry_id }
        LoggedSet(
            s.entry_id,
            liveItem?.exercise ?: fields.exercise,
            liftSetLine(res, s.hold_sec, s.weight_kg, s.reps, s.rpe, s.rpe_recorded, weightUnit, added = addedLoad),
            number = (counted?.plus(1) ?: todaySets.size).takeIf { liveItem == null || it in 1..plannedSetCount(liveItem) },
        )
    }

    val stand = when {
        liveItem == null -> LoopStand(
            fields.exercise, stringResource(Res.string.log_set_header_n, setsToday + 1), nextSet = setsToday + 1, setsDone = setsToday,
        )
        liveItem.done -> LoopStand(
            liveItem.exercise, header = "", nextSet = nextItem?.let(::nextSetNumber) ?: 1, setsDone = liveItem.sets_done,
            complete = true, next = nextItem?.exercise,
        )
        else -> LoopStand(
            liveItem.exercise,
            stringResource(Res.string.log_set_header_n_of_n, nextSetNumber(liveItem), plannedSetCount(liveItem)),
            nextSet = nextSetNumber(liveItem),
            setsDone = liveItem.sets_done,
        )
    }
    val beside = LocalWindowLayout.current.sideControls

    val loggedAt: @Composable () -> Unit = {
        ObservedAtRow(time.sec, withTime = true) {
            time.picked = it
            dirty = true
        }
    }
    val heading: @Composable () -> Unit = {
        if (pickerOpen || !chosen) {
            ExercisePicker(
                text = fields.exercise,
                // Typing a new name in NEW mode drops the exact prescription kg, so
                // Save emits the weight as displayed and another exercise's verbatim
                // load never rides along. An EDIT keeps its lossless verbatim:
                // renaming a set must not drift its stored weight.
                onText = {
                    fields = fields.copy(exercise = it, weightVerbatim = if (initial == null) null else fields.weightVerbatim)
                    pickerOpen = true
                    keypad = null
                    dirty = true
                },
                onFocus = { searchFocused = it },
                quickPicks = quickPicks,
                selectedKey = exerciseKey,
                onPick = { reseedTo(it) },
                newName = newExerciseToAdd(fields.exercise, knownNames)?.takeIf { it != addedName },
                onAdd = { name ->
                    fields = fields.copy(exercise = name)
                    addedName = name
                    pickerOpen = false
                    focusManager.clearFocus()
                    dirty = true
                },
            )
            if (loop) {
                liveItem?.calis?.let { c -> RungChips(c) { pickRung(c.ladder, it) } }
                loggedAt()
            }
        } else {
            // The line's end ring rises beside the title.
            Column(verticalArrangement = Arrangement.spacedBy(-Space.Md.dp)) {
                LoopTitle(liveItem?.exercise ?: fields.exercise) { pickerOpen = true }
                // On its side a phone has the height for the figures or for the line; the
                // rest beside them is drawn as one anyway.
                if (loop && liveItem != null && !(beside && loopIsCompact())) SessionLine(items, nextItem ?: liveItem)
            }
        }
    }
    // Before the first set: the ways to start the exercise.
    val rungs = liveItem?.calis?.let { c -> listOfNotNull(c.easier, c.harder).any { it.available } } == true
    val hasStarts = loop && chosen && !pickerOpen && !timing && liveItem?.sets_done == 0 && (warmUps.isNotEmpty() || rungs)
    val starts: @Composable () -> Unit = {
        if (warmUps.isNotEmpty()) {
            FieldLabel(stringResource(Res.string.log_warmup_label), stringResource(Res.string.log_warmup_hint))
            WarmUpRow(warmUps, warmUpsDoneKg, weightUnit) { logWarmUp(it) }
        }
        liveItem?.calis?.let { c -> RungChips(c) { pickRung(c.ladder, it) } }
    }
    // In a rest at a large font they stand under the figures of the set, which come first.
    val startsLast = hasStarts && !beside && stacksFigures() && LocalRestRunning.current.collectAsState().value != null
    val standing: @Composable () -> Unit = {
        val start = holdStart
        when {
            pickerOpen || !chosen -> Unit
            timing && start != null -> {
                HoldClock(((rememberTicker(HoldTickMs) - start) / 1000L).toInt().coerceAtLeast(0), holdTarget(fields.holdSec, liveItem))
                SetWords(stand.header, liveItem)
            }
            else -> LoopLead(stand, lastSet?.observed_at, liveItem?.rest_sec ?: 0, ground = BgSunken, line = !hasStarts && cue == null) {
                when {
                    stand.complete -> DoneLead(items, liveItem, stand.next)
                    liveItem != null -> TargetLead(
                        stand.header,
                        liveItem,
                        lastTime = currentItem?.last_set?.summary?.takeIf { it.isNotBlank() && lastSet == null && logged == null }
                            ?.let { stringResource(Res.string.log_last_time, it) },
                    )
                }
            }
        }
        if (hasStarts && !startsLast) starts()
    }
    val notes: @Composable () -> Unit = {
        if (shownSet != null && !timing) {
            LoggedSetRow(
                loggedSetText(shownSet, items, fields.exercise),
                record = recentLifts.firstOrNull { it.entry_id == shownSet.entryId }?.best?.let { newBestText(it) },
                onEdit = if (recentLifts.any { it.entry_id == shownSet.entryId }) ({ editingId = shownSet.entryId }) else null,
                onUndo = logged?.let { set -> { undo(set) } },
            )
        }
        if (cue != null) {
            LoopCue(
                cue.summary,
                cueLoad,
                onEndExercise = if (cue.suggests_end_exercise && liveItem != null && planSession != null) {
                    { endExerciseWithUndo(res, liveItem, planSession.epoch_day, onSave) }
                } else {
                    null
                },
            )
        }
        if (primary == LoopPrimary.LogExtraSet && nextItem != null) {
            TextAction(
                stringResource(Res.string.log_primary_next, nextItem.exercise),
                { reseedTo(nextItem.exercise, markDirty = false) },
                modifier = Modifier.offset(x = -TextActionInset),
            )
        }
    }

    EditorScaffold(
        title = when {
            initial != null -> stringResource(Res.string.log_set_title_edit)
            loop && chosen && !pickerOpen -> null
            else -> stringResource(Res.string.log_set_title_new)
        },
        dirty = dirty,
        saveEnabled = timing || movesOn || saveEnabled,
        onClose = if (plannedLoop) onDone else onClose,
        keepOpenAfterSave = loop,
        actionLabel = primaryLabel,
        controlsBeside = true,
        locksSheet = sheetLocked,
        fillsSheet = loop,
        formSpacing = Space.Md.dp,
        // Before a set is logged today the close button is the way out.
        titleAction = if (loop && loggedToday && primary != LoopPrimary.FinishSession) {
            {
                TextAction(
                    stringResource(Res.string.log_set_done),
                    {
                        // The lifter let go to tap: what the dialog logs is the time up to here.
                        stopHold()
                        if (dirty) confirmDone = true else finishLoop()
                    },
                    Modifier.offset(x = TextActionInset),
                )
            }
        } else {
            null
        },
        titleNotice = if (loop) ({ RestAlarmNotice() }) else null,
        lead = if (loop) {
            {
                if (!beside) heading()
                standing()
                if (!beside) notes()
            }
        } else {
            null
        },
        onSave = {
            when {
                timing -> stopHold()
                primary == LoopPrimary.Next -> nextItem?.let { reseedTo(it.exercise, markDirty = false) }
                primary == LoopPrimary.FinishSession -> finishLoop()
                else -> commitSet()
            }
        },
        bottomExtra = {
            // Effort sits right above the primary action, in thumb reach and never
            // below the fold. The coach's target is stated in the label, never
            // pre-picked or drawn on a cell. Not offered before an exercise is picked,
            // while the action moves on from a completed exercise or a hold runs, or
            // while the keypad or the exercise search is in use.
            if (chosen && !movesOn && !timing && keypad == null && !searchFocused) {
                EffortField(
                    fields.rpe,
                    targetRpe,
                    afterSet = when (primary) {
                        LoopPrimary.LogPlannedSet -> stand.nextSet
                        LoopPrimary.LogOffPlanSet -> setsToday + 1
                        else -> null
                    },
                ) { edit(fields.copy(rpe = it)) }
            }
            if (movesOn && saveEnabled && keypad == null) {
                SecondaryButton(stringResource(Res.string.log_primary_extra_set), { commitSet() }, Modifier.fillMaxWidth())
            }
        },
    ) {
        if (!loop || beside) heading()
        // Nothing to enter while a hold is timed: the clock fills it in.
        if (chosen && !timing) {
            SetFigures(
                fields = fields,
                label = stringResource(if (addedLoad) Res.string.log_field_added_load else Res.string.log_field_weight),
                weightUnit = weightUnit,
                weightMax = weightMax,
                hold = holdMode,
                hasWeight = !bodyweightMode,
                addedLoad = addedLoad,
                weightInvalid = !weightEmpty && !weightValid,
                weightNote = when {
                    weightEmpty -> {
                        // A first session with no load to start from: how to pick one.
                        val times = currentItem?.takeIf { initial == null && it.calis == null }?.firstWeightReps()
                        if (times != null) {
                            stringResource(Res.string.log_hint_first_weight, times)
                        } else {
                            stringResource(Res.string.log_hint_enter_weight)
                        }
                    }
                    plates.isNotEmpty() -> stringResource(
                        Res.string.log_plates_per_side,
                        plates.joinToString(" · ") { plateFigure(it) },
                        weightSuffix(weightUnit),
                    )
                    else -> null
                },
                // The band the count sits in, and whether it is per side.
                countNote = currentItem?.takeIf { it.calis != null || it.reps_high > it.reps_low }?.face_lead,
                keypad = keypad,
                keypadFresh = keypadFresh,
                onOpen = ::openKeypad,
                onTyped = { field, text ->
                    fields = fields.typed(field, text)
                    keypadFresh = false
                    dirty = true
                },
                onStep = ::edit,
                onFold = { keypad = null },
                // Timing is for a set being done now.
                onTimeHold = if (holdMode && loop && !movesOn) {
                    {
                        // The rest is over once the lifter holds: its alert would only interrupt.
                        RestAlarm.cancel(ctx)
                        keypad = null
                        holdStart = AppClock.nowMillis()
                        dirty = true
                    }
                } else {
                    null
                },
            )
        }
        if (startsLast) starts()
        if (loop && beside) notes()
        // Today's loop stamps a set when it is logged; another time is set beside the
        // exercise, and stays in sight once it is.
        if (!loop || (time.picked != null && !pickerOpen && chosen)) loggedAt()
    }

    if (confirmDone) {
        UnloggedSetDialog(
            onKeepEditing = { confirmDone = false },
            onLog = if (saveEnabled) {
                {
                    confirmDone = false
                    if (commitSet()) finishLoop()
                }
            } else {
                null
            },
            onDiscard = { confirmDone = false; finishLoop() },
        )
    }

    // Edit a set logged today without leaving the loop (the loop's own state stays
    // put underneath). Saves an AmendSet through the same event path. Neither an
    // outside tap nor Back drops an edited set silently: Back is the editor's own
    // close (with its discard confirm), and an outside tap only closes it clean.
    val editing = editingId?.let { id -> recentLifts.firstOrNull { it.entry_id == id } }
    editing?.let { set ->
        val closeEdit = { editingId = null }
        // Saved with the screen, as an [AppSheet]'s fields are.
        val registry = LocalSaveableStateRegistry.current
        Dialog(
            onDismissRequest = { if (!editGuard.dirty) closeEdit() },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
        ) {
            Surface(
                color = BgSunken,
                shape = AppShapes.Card,
                modifier = Modifier.fillMaxWidth().padding(Space.Md.dp).traversalGroup(),
            ) {
                Column(Modifier.sheetPadding()) {
                    CompositionLocalProvider(
                        LocalEditorPinnedActions provides true,
                        LocalEditorGuard provides editGuard,
                        LocalSaveableStateRegistry provides registry,
                    ) {
                        LogSetEditor(
                            inputs = inputs,
                            initial = set,
                            weightUnit = weightUnit,
                            onClose = closeEdit,
                            onDone = closeEdit,
                            onSave = {
                                // Corrected, the set is read back from the core and needs no Undo.
                                if (logged?.entryId == set.entry_id) logged = null
                                onSave(it)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** The seconds a timed hold is for: the figure on the set, which after a short hold is what
 *  was held, but never under the plan's. */
internal fun holdTarget(holdSec: Int, item: PrescriptionView?): Int = maxOf(holdSec, item?.hold_low_sec ?: 0)

/** How often a timed hold's clock looks at the time. */
private const val HoldTickMs = 250L

/** The logged set as its row reads: "Set 2: 120 kg × 3 · 2 reps left". A set the core did
 *  not count says so, and one of another exercise than [onScreen] names it. */
@Composable
private fun loggedSetText(set: LoggedSet, items: List<PrescriptionView>, onScreen: String): String {
    val judged = items.firstOrNull { it.exercise == set.exercise }?.logged_sets?.firstOrNull { it.entry_id == set.entryId }
    return when {
        set.warmUp -> stringResource(Res.string.log_warmup_logged, set.line)
        judged?.qualifies == false -> stringResource(Res.string.log_set_line_effort, set.line, stringResource(Res.string.plan_set_not_counted))
        !sameExercise(set.exercise, onScreen) -> stringResource(Res.string.ui_label_value, set.exercise, set.line)
        set.number != null -> stringResource(Res.string.log_logged_set, set.number, set.line)
        else -> stringResource(Res.string.ui_label_value, stringResource(Res.string.log_rest_notif_extra_set), set.line)
    }
}

/** The session as its line of sets, [current] the exercise the next set belongs to. */
@Composable
private fun SessionLine(items: List<PrescriptionView>, current: PrescriptionView) {
    val lifts = remember(items) { items.filter { it.kind == ItemKind.Lift } }
    val exercises = remember(lifts) { lifts.map { TraceExercise(it.exercise, plannedSetCount(it), it.sets_done, shortSets(it)) } }
    SessionTrace(exercises, current = lifts.indexOf(current), labels = false, ground = BgSunken)
}

/** The exercise search, its quick picks and "+ Add" for a name the app doesn't know. No
 *  dropdown: typing filters the chips. The keyboard's Done folds it, so it never stays up
 *  over the in-form keypad. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExercisePicker(
    text: String,
    onText: (String) -> Unit,
    onFocus: (Boolean) -> Unit,
    quickPicks: List<String>,
    selectedKey: String,
    onPick: (String) -> Unit,
    newName: String?,
    onAdd: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        FieldLabel(stringResource(Res.string.log_field_exercise))
        SearchWell(
            value = text,
            onChange = onText,
            hint = stringResource(Res.string.log_exercise_search_hint),
            testTag = "exercise-search",
            imeAction = ImeAction.Done,
            verticalPadding = Space.Card.dp,
            bold = true,
            capitalization = KeyboardCapitalization.Sentences,
            onFocusChange = onFocus,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(ChoiceChipGap),
            verticalArrangement = Arrangement.spacedBy(ChoiceChipGap),
        ) {
            val pickKeys = remember(quickPicks) { nameKeys(quickPicks) }
            quickPicks.forEachIndexed { i, name ->
                ChoiceChip(name, selected = pickKeys[i] == selectedKey, onClick = { onPick(name) })
            }
        }
        if (newName != null) {
            TextAction(stringResource(Res.string.log_add_exercise, newName), { onAdd(newName) }, modifier = Modifier.offset(x = -TextActionInset))
        }
    }
}

/**
 * The next set's figures in one card, each a tap away from the keypad. A barbell set leads
 * with its weight; a calisthenics set or a hold with its count, the weight added to body
 * weight under it. The keypad stands in for the other figure while it is open.
 */
@Composable
private fun SetFigures(
    fields: SetEditorState,
    label: String,
    weightUnit: WeightUnit,
    weightMax: Double,
    hold: Boolean,
    hasWeight: Boolean,
    addedLoad: Boolean,
    weightInvalid: Boolean,
    weightNote: String?,
    countNote: String?,
    keypad: SetField?,
    keypadFresh: Boolean,
    onOpen: (SetField) -> Unit,
    onTyped: (SetField, String) -> Unit,
    onStep: (SetEditorState) -> Unit,
    onFold: () -> Unit,
    onTimeHold: (() -> Unit)?,
) {
    val count = if (hold) SetField.Hold else SetField.Reps
    val order = when {
        !hasWeight -> listOf(count)
        addedLoad -> listOf(count, SetField.Weight)
        else -> listOf(SetField.Weight, count)
    }
    PlainCard(contentPadding = PaddingValues(Space.Screen.dp), spacing = if (loopIsCompact()) Space.Md.dp else Space.Card.dp) {
        order.forEachIndexed { i, field ->
            if (keypad != null && keypad != field) return@forEachIndexed
            if (i > 0 && keypad == null) HorizontalDivider(color = Hairline)
            val style = when {
                order.size == 1 -> Type.FigureLg
                i == 0 -> Type.FigureEntry
                else -> Type.FigureMd
            }
            val value = fields.buffer(field)
            if (field == SetField.Weight) {
                val unit = weightSuffix(weightUnit)
                val by = plateStep(weightUnit)
                val kg = value.toDoubleOrNull()
                // kg keeps a two-decimal load (101.25) through a step; lb is a half-pound grid.
                val decimals = if (weightUnit == WeightUnit.Lb) 1 else 2
                FigureField(
                    label, value, unit, style,
                    steps = listOf(-by, by).map { d ->
                        FigureStep(d, unit, kg?.let {
                            { onStep(fields.typed(field, trimWeightText(formatFixed((it + d).coerceIn(0.0, weightMax), decimals)))) }
                        })
                    },
                    active = keypad == field,
                    onOpen = { onOpen(field) },
                    // Kept free while there is nothing to say, so that the card holds still.
                    caption = if (weightInvalid) {
                        stringResource(Res.string.ui_keypad_range_hint, formatFixed(0.0, decimals), formatFixed(weightMax, decimals), unit)
                    } else {
                        weightNote ?: if (addedLoad) null else ""
                    },
                    invalid = weightInvalid,
                    zeroWord = if (addedLoad && kg == 0.0) stringResource(Res.string.log_field_bodyweight) else null,
                )
            } else {
                val n = value.toIntOrNull()
                val unit = if (hold) stringResource(Res.string.log_unit_seconds) else pluralStringResource(Res.plurals.log_unit_reps, n ?: 0)
                val by = if (hold) HoldStepSec else 1
                FigureField(
                    stringResource(if (hold) Res.string.log_field_hold else Res.string.log_field_reps), value, unit, style,
                    steps = listOf(-by, by).map { d ->
                        FigureStep(d.toDouble(), unit, n?.let { { onStep(fields.typed(field, "${(it + d).coerceIn(1, SetCountMax)}")) } })
                    },
                    active = keypad == field,
                    onOpen = { onOpen(field) },
                    caption = countNote,
                )
            }
            if (keypad == field) {
                KeypadPanel(true, onFold = onFold) {
                    // Done beside the digits keeps the keypad to four rows. A large font
                    // needs the wider keys.
                    CompositionLocalProvider(LocalKeypadBeside provides (LocalKeypadBeside.current || LocalDensity.current.fontScale <= KeypadBesideFontScale)) {
                        NumericKeypad(value, keypadFresh, { onTyped(field, it) }, allowDecimal = field == SetField.Weight, onDone = onFold)
                    }
                }
            }
        }
        if (onTimeHold != null && keypad == null) {
            SecondaryButton(stringResource(Res.string.log_hold_start), onTimeHold, Modifier.fillMaxWidth())
        }
    }
}

private const val KeypadBesideFontScale = 1.3f

/** The effort of the set about to be logged, in reps left: the RIR the core derives the
 *  RPE from. [afterSet] names that set; [target] is only a hint. */
@Composable
private fun ColumnScope.EffortField(picked: Double?, target: Double?, afterSet: Int?, onPick: (Double?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            FieldLabel(
                if (afterSet != null) stringResource(Res.string.log_effort_after_set, afterSet) else stringResource(Res.string.log_field_rpe),
                when {
                    // An older half-point effort matches no cell: say it.
                    picked != null && picked !in RepsLeftValues -> repsLeftFigure(picked)
                    target != null -> stringResource(Res.string.log_rpe_target_hint, repsLeftFigure(target))
                    picked != null -> null
                    else -> stringResource(Res.string.log_optional)
                },
            )
        }
        GlossaryInfo("rpe")
    }
    EffortScaleRow(picked, onPick)
}

/** "Log this set before closing?" over a set that was changed and not logged. [onLog] is
 *  null while the set can't be logged. */
@Composable
private fun UnloggedSetDialog(onKeepEditing: () -> Unit, onLog: (() -> Unit)?, onDiscard: () -> Unit) {
    AppDialog(
        onDismiss = onKeepEditing,
        title = { Text(stringResource(Res.string.log_finish_unsaved_title)) },
        text = { Text(stringResource(Res.string.log_finish_unsaved_body)) },
        confirmButton = {
            if (onLog != null) TextButton(onClick = onLog) { Text(stringResource(Res.string.log_finish_log_it)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onKeepEditing) { Text(stringResource(Res.string.log_keep_editing)) }
                TextButton(onClick = onDiscard) { Text(stringResource(Res.string.log_discard_confirm), color = DangerText) }
            }
        },
    )
}

/** Tells [RestAlarm] the set loop is on a resumed screen, so its own rest cue
 *  covers the rest end and no notification is posted. Lives for the whole loop
 *  sheet, not one exercise's readout: switching exercise mid-rest never hands
 *  the countdown to a notification while the app is open. Each resume also
 *  re-checks the alert's grants (the user may be back from the system prompt or
 *  screen that [RestAlarmNotice] opens). */
@Composable
internal fun RestAlarmInAppScope() {
    val ctx = currentPlatformContext()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    RestAlarm.setInAppVisible(ctx, true)
                    RestAlarm.recheckGrants(ctx)
                }
                Lifecycle.Event.ON_PAUSE -> RestAlarm.setInAppVisible(ctx, false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            RestAlarm.setInAppVisible(ctx, false)
        }
    }
}

