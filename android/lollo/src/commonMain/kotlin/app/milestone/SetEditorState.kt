package app.milestone

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import app.milestone.resources.Res
import app.milestone.resources.history_set_left
import app.milestone.resources.history_set_left_4plus
import app.milestone.resources.history_set_left_range
import app.milestone.resources.log_band_reps
import app.milestone.resources.log_reps_left
import app.milestone.resources.log_reps_left_4plus
import app.milestone.resources.log_reps_left_range
import app.milestone.resources.log_set_line_effort
import app.milestone.resources.log_set_line_hold
import app.milestone.resources.log_set_line_hold_loaded
import app.milestone.resources.log_set_line_reps
import app.milestone.resources.log_value_with_unit
import kotlin.math.abs

/** The plan item a set of [exercise] belongs to: a lift or calisthenics item of
 *  that name (by [sameExercise]). Never a run item, whose exercise is blank, so a
 *  free set opened from the Log chooser on a run day carries no run prescription.
 *  Null while no exercise is named. */
internal fun planItemFor(items: List<PrescriptionView>, exercise: String): PrescriptionView? {
    if (exercise.isBlank()) return null
    val named = items.filter { it.exercise.isNotBlank() }
    return named.getOrNull(indexOfExercise(named.map { it.exercise }, exercise))
}

/** Whether the set editor's exercise is settled, so its weight, reps and effort
 *  fields show: an edited set, a name the app knows (plan item, own history), the
 *  exercise the editor opened on ([preset]) or one confirmed with "+ Add"
 *  ([added]). A half-typed search term is not. */
internal fun exerciseChosen(exercise: String, known: List<String>, added: String?, preset: String?, editing: Boolean): Boolean {
    if (exercise.isBlank()) return false
    if (editing) return true
    return indexOfExercise(known + listOfNotNull(added, preset), exercise) >= 0
}

/** The sets logged today (since [dayStartSec]) for the loop's exercise, oldest
 *  first: the plan item's own logged sets (matched by entry id, so a free-typed
 *  name variant the core attributed to the item still counts) plus any set with
 *  the same name (by [sameExercise]). */
internal fun todaySetsFor(
    exercise: String,
    item: PrescriptionView?,
    lifts: List<LiftResultView>,
    dayStartSec: Long,
): List<LiftResultView> {
    val ids = item?.logged_sets.orEmpty().map { it.entry_id }.toSet()
    val today = lifts.filter { it.observed_at >= dayStartSec }
    val keys = if (exercise.isNotBlank()) nameKeys(today.map { it.exercise } + exercise) else emptyList()
    return today.filterIndexed { i, l ->
        l.entry_id in ids || (exercise.isNotBlank() && keys[i] == keys.last())
    }.sortedBy { it.observed_at }
}

/** Reps left in reserve at effort [rpe] on the RIR-based scale. */
internal fun repsLeft(rpe: Double): Double = (CoreConstants.RPE_RIR_ANCHOR - rpe).coerceAtLeast(0.0)

/** The RIR-based RPE of [repsLeft] reps left, the inverse of [repsLeft]. */
internal fun rpeOfRepsLeft(repsLeft: Double): Double = CoreConstants.RPE_RIR_ANCHOR - repsLeft

/** Whether [repsLeft] is the open-ended top cell of the scale ("4+"): a lower
 *  bound the core never reads as an exact reserve. */
internal fun isOpenEnded(repsLeft: Double): Boolean = repsLeft >= CoreConstants.OPEN_ENDED_RIR

/** What the set loop's pinned primary action does. */
internal enum class LoopPrimary { Save, LogPlannedSet, LogOffPlanSet, LogBlank, LogExtraSet, Next, FinishSession }

/** The loop's primary action. Outside the loop it is a plain Save. While the
 *  plan item has sets to go it logs the next one. Once the item is complete the
 *  big button moves on: "Next: <exercise>", or "Finish session" after the last
 *  open item, so a habitual extra tap never logs a junk set; only a set the user
 *  has started changing ([dirty]) makes it "Log extra set". An off-plan exercise
 *  logs "Set k"; nothing named yet reads as the sheet's "Log set". */
internal fun loopPrimaryAction(
    loop: Boolean,
    liveItem: PrescriptionView?,
    nextItem: PrescriptionView?,
    exerciseNamed: Boolean,
    dirty: Boolean,
): LoopPrimary = when {
    !loop -> LoopPrimary.Save
    liveItem != null && !liveItem.done -> LoopPrimary.LogPlannedSet
    liveItem != null && dirty -> LoopPrimary.LogExtraSet
    liveItem != null && nextItem != null -> LoopPrimary.Next
    liveItem != null -> LoopPrimary.FinishSession
    exerciseNamed -> LoopPrimary.LogOffPlanSet
    else -> LoopPrimary.LogBlank
}

/** The in-session cue the loop shows for [exercise]: the coach's item-scoped
 *  adjustment for it that changes the load or suggests ending the exercise, else
 *  today's session-review verdict to stop here (it names no exercise, so it
 *  applies to the lift in progress). Adjustments that change nothing in this
 *  session ("next time", a new best) stay on Today. */
internal fun inSessionCue(
    exercise: String,
    adjustments: List<AdjustmentView>,
    reviewAdjustments: List<AdjustmentView>,
): AdjustmentView? {
    val named = adjustments.filter { it.exercise != null }
    val keys = nameKeys(named.map { it.exercise.orEmpty() } + exercise)
    return named.filterIndexed { i, _ -> keys[i] == keys.last() }
        .firstOrNull { it.suggested_load_kg != null || it.suggests_end_exercise }
        ?: reviewAdjustments.firstOrNull { it.exercise == null && it.suggests_end_exercise }
}

/** One-tap warm-up steps before the first work set at [workKg] of [exercise], on
 *  [unit]'s plate grid: the core's ramp (`strength::warm_up_ramp`,
 *  STR-WARMUP-001). Empty for a lift off the straight barbell, at or below the
 *  first step, or when the core can't answer. */
internal fun warmUpSteps(workKg: Double, unit: WeightUnit, exercise: String): List<WarmUpStep> =
    AppCore.engine.warmUpRamp(WarmUpQuery(exercise, workKg, unit == WeightUnit.Lb)).orEmpty()

/** The plates on each side of the bar for [kg] of [exercise], largest first in [unit]: the
 *  core's split. Empty for a lift off the straight barbell, and for a load no pair of
 *  plates makes. */
internal fun platesFor(exercise: String, kg: Double, unit: WeightUnit): List<Double> {
    val steps = (if (unit == WeightUnit.Lb) kgToLb(kg) else kg) / plateStep(unit)
    if (abs(steps - steps.roundOrZero()) > PlateTolerance) return emptyList()
    return AppCore.engine.platesPerSide(WarmUpQuery(exercise, kg, unit == WeightUnit.Lb)).orEmpty()
}

/** A pound load comes back from the wire's 0.01 kg grid this much off, in plate pairs. */
private const val PlateTolerance = 0.01

/** [kg] in lb rounded to the nearest half pound, without trailing zeros. */
private fun halfPoundFigure(kg: Double): String = fmtLosslessPrefill((kgToLb(kg) * 2.0).roundOrZero() / 2.0)

/** A load figure for the weight field, set lines and snackbars: lb in whole or
 *  half pounds, kg to at most two decimals, never a trailing ".0" ("135",
 *  "101.25"). The weight field shows exactly this, so a load the core derived
 *  from pounds (`230.0 / LB_PER_KG`) reads "104.33", never every digit. */
internal fun loadFigure(kg: Double, unit: WeightUnit): String =
    if (unit == WeightUnit.Lb) halfPoundFigure(kg) else plateFigure(kg)

/** A plate / load figure with up to two decimals and no trailing zeros
 *  ("20", "2.5", "1.25"). */
internal fun plateFigure(v: Double): String =
    if (v % 1.0 == 0.0) "${v.toLong()}"
    else formatFixed(v, 2).trimEnd('0').trimEnd('.')

/** A ± chip's fixed-decimal result without trailing zeros ("295.0" → "295",
 *  "103.80" → "103.8"). */
internal fun trimWeightText(text: String): String =
    text.toDoubleOrNull()?.let { fmtLosslessPrefill(it) } ?: text

/** Most reps or hold seconds the keypad takes: three digits, well past any real set. */
internal const val SetCountMax = 999

/** Digits [SetCountMax] has. */
private const val SetCountDigits = 3

/** One tap on a hold's ± discs, seconds. */
internal const val HoldStepSec = 5

/** The reps a set opens on when its prescription carries no rep band. */
private const val UnbandedRepsSeed = 5

/** The hold seconds a set opens on with no prescribed or logged hold. */
private const val UnbandedHoldSeed = 20

/** The weight field's ceiling in kg (lb converts it exactly): a plausibility
 *  bound for a typed set load, well above any real lift. */
internal const val SetWeightMaxKg = 400.0

/** The ± chips on a load field, in its display unit: a plate pair and a bigger
 *  jump in kg, the natural lb steps in lb. */
internal fun plateSteps(unit: WeightUnit): List<Double> =
    if (unit == WeightUnit.Lb) PlateStepsLb else PlateStepsKg

private val PlateStepsKg = listOf(-2.5, 2.5, 5.0)
private val PlateStepsLb = listOf(-5.0, 5.0, 10.0)

/** One tap on the set logger's ± weight discs: the smallest plate pair of [plateSteps]. */
internal fun plateStep(unit: WeightUnit): Double = plateSteps(unit).first { it > 0 }

/** NEW-entry seed from a coach prescription. weightText null → keep the editor's fresh default. */
internal data class SetPrefill(
    val exercise: String,
    val weightText: String?,   // loadFigure display string; the seeded kg lives in weightKgVerbatim
    val weightKgVerbatim: Double?, // seeded wire kg; an untouched Save emits it while on the wire grid (resolveSaveWeightKg)
    val reps: Int,
    val holdSec: Int,
    // The prescribed effort, shown as a HINT on the effort scale only. Never a
    // field value: effort is the athlete's own per-set rating, so a NEW set opens
    // unrated whatever the target. Null when the item carries no RPE target.
    val targetRpe: Double?,
)

/** A cue load the lifter applied in the loop ("Use 295 lb") for one plan item,
 *  stamped when applied, so a reopened loop keeps it until a set is logged. */
internal data class AppliedCue(val kg: Double, val atSec: Long)

/** The cue loads applied in today's loops, process-scoped like the rest timer:
 *  closing and reopening the sheet must not drop the load the lifter chose. Keyed
 *  by today's date and the exercise, so only today's loop reads them; read on the
 *  main thread only. */
internal object AppliedCueLoads {
    /** Today's cues by exercise ([nameKey]); [dayStartSec] is the day they are for. */
    private class Today(var dayStartSec: Long, val byExercise: HashMap<String, AppliedCue> = HashMap())

    private val today by ProcessLocal { Today(Long.MIN_VALUE) }

    private fun current(): HashMap<String, AppliedCue> {
        val t = today
        val day = localDayStartSec(AppClock.nowSec())
        if (t.dayStartSec != day) {
            t.dayStartSec = day
            t.byExercise.clear()
        }
        return t.byExercise
    }

    fun record(item: PrescriptionView, kg: Double) {
        current()[nameKey(item.exercise)] = AppliedCue(kg, AppClock.nowSec())
    }

    fun forItem(item: PrescriptionView): AppliedCue? = current()[nameKey(item.exercise)]
}

/** Build a NEW-entry seed from a coach prescription. The weight prefers a cue
 *  load applied after today's newest work set, then that set (a reopened loop
 *  never falls back to the plan), then the plan and the last set; with none, the
 *  editor's fresh default stays rather than inventing a load (HARD RULE 1). Reps
 *  and hold seconds are those of that work set, before the first one the band
 *  midpoint; the RPE target rides along as a hint, never for a ballistic power item. */
internal fun prescriptionPrefill(p: PrescriptionView, weightUnit: WeightUnit, appliedCue: AppliedCue? = null): SetPrefill {
    val lastWork = p.logged_sets.lastOrNull { it.qualifies }
    val cueKg = appliedCue?.takeIf { lastWork == null || it.atSec >= lastWork.observed_at }?.kg
    val kg = cueKg ?: lastWork?.weight_kg ?: p.added_kg ?: p.load_kg ?: p.suggested_load_kg
        ?: p.last_set?.takeIf { it.weight_kg > 0.0 && it.hold_sec == null }?.weight_kg
    // Display uses the field's own format (kg to two decimals, lb to the half
    // pound); an untouched Save resolves through `resolveSaveWeightKg`, which
    // emits this kg only when it is on the 0.01 kg wire grid, else the text shown.
    val text = kg?.let { loadFigure(it, weightUnit) }
    return SetPrefill(
        exercise = p.exercise,
        weightText = text,
        weightKgVerbatim = kg,
        reps = when {
            lastWork != null && lastWork.hold_sec == null && lastWork.reps > 0 -> lastWork.reps
            p.reps_low > 0 -> ((p.reps_low + maxOf(p.reps_low, p.reps_high)) / 2.0).roundOrZero().toInt()
            else -> UnbandedRepsSeed
        },
        holdSec = when {
            lastWork?.hold_sec != null -> lastWork.hold_sec
            p.hold_low_sec > 0 -> ((p.hold_low_sec + maxOf(p.hold_low_sec, p.hold_high_sec)) / 2.0).roundOrZero().toInt()
            else -> UnbandedHoldSeed
        },
        targetRpe = if (p.calis?.ballistic == true) null else p.target_rpe,
    )
}

/** Immutable initial field values for [LogSetEditor], resolved from an edited row
 *  ([initial]) or a coach prescription ([rx]); with neither, exercise and weight
 *  seed EMPTY and reps/RPE stay unset (null) so the editor fabricates nothing
 *  (HARD RULE 1). RPE seeds ONLY from an edited row that recorded one: a
 *  prescription's target is never an answer. */
internal data class FreshSetSeed(
    val exercise: String,
    val weightText: String,
    val reps: Int?,
    val rpe: Double?,
    val holdSec: Int,
    // The seeded wire kg an untouched Save emits while it is on the wire grid
    // ([resolveSaveWeightKg]): the edited row's stored kg, or a prescription's
    // verbatim load. Null when nothing seeded a load. Held as one value so a
    // chip-switch reseed swaps it wholesale and one exercise's load never rides
    // into another.
    val weightKgVerbatim: Double?,
)

internal fun freshSetSeed(
    initial: LiftResultView?,
    rx: SetPrefill?,
    weightUnit: WeightUnit,
): FreshSetSeed {
    val exercise = initial?.exercise ?: rx?.exercise ?: ""
    val weightText = when {
        // An edited row renders its stored kg as the field's display figure; the
        // untouched-Save path resolves it through resolveSaveWeightKg.
        initial != null -> loadFigure(initial.weight_kg, weightUnit)
        rx?.weightText != null -> rx.weightText
        else -> ""
    }
    return FreshSetSeed(
        exercise = exercise,
        weightText = weightText,
        reps = (initial?.reps ?: rx?.reps)?.coerceAtLeast(1),
        // 0.0 on the wire means "not recorded": an unrated set stays unrated.
        rpe = initial?.rpe?.takeIf { it > 0.0 },
        holdSec = initial?.hold_sec ?: rx?.holdSec ?: UnbandedHoldSeed,
        weightKgVerbatim = initial?.weight_kg ?: rx?.weightKgVerbatim,
    )
}

/**
 * The set editor's entry fields, held as one saveable value so every re-seed of
 * the gym-floor loop is a pure reducer ([reseededTo], [afterLoggedSet],
 * [withWorkingLoad]). [weightFresh] is the calculator-style flag: the first key
 * after a (re)seed replaces the buffer, and an untouched Save emits the seeded
 * [weightVerbatim] kg ([resolveSaveWeightKg]). [reps] null = no count entered, [holdSec] 0 = no
 * seconds entered; [rpe] null = unrated.
 */
internal data class SetEditorState(
    val exercise: String,
    val weightText: String,
    val weightFresh: Boolean,
    val weightVerbatim: Double?,
    val reps: Int?,
    val holdSec: Int,
    val rpe: Double?,
) {
    companion object {
        fun from(seed: FreshSetSeed) = SetEditorState(
            exercise = seed.exercise,
            weightText = seed.weightText,
            weightFresh = true,
            weightVerbatim = seed.weightKgVerbatim,
            reps = seed.reps,
            holdSec = seed.holdSec,
            rpe = seed.rpe,
        )

        val Saver: Saver<SetEditorState, Any> = listSaver(
            save = { listOf(it.exercise, it.weightText, it.weightFresh, it.weightVerbatim, it.reps, it.holdSec, it.rpe) },
            restore = {
                SetEditorState(
                    exercise = it[0] as String,
                    weightText = it[1] as String,
                    weightFresh = it[2] as Boolean,
                    weightVerbatim = it[3] as Double?,
                    reps = it[4] as Int?,
                    holdSec = it[5] as Int,
                    rpe = it[6] as Double?,
                )
            },
        )
    }
}

/** The field of a set the in-form keypad types into. */
internal enum class SetField { Weight, Reps, Hold }

/** The keypad buffer [field] shows. */
internal fun SetEditorState.buffer(field: SetField): String = when (field) {
    SetField.Weight -> weightText
    SetField.Reps -> reps?.toString().orEmpty()
    SetField.Hold -> if (holdSec > 0) "$holdSec" else ""
}

/** The fields after the keypad left [text] in [field]. A count keeps [SetCountDigits]
 *  digits, and a zero is no count. */
internal fun SetEditorState.typed(field: SetField, text: String): SetEditorState {
    if (field == SetField.Weight) return copy(weightText = text, weightFresh = false)
    val count = text.take(SetCountDigits).toIntOrNull()?.takeIf { it > 0 }
    return if (field == SetField.Reps) copy(reps = count) else copy(holdSec = count ?: 0)
}

/** The set the loop logged last, as its line and its Undo need it. */
internal data class LoggedSet(
    val entryId: Long,
    val exercise: String,
    /** "120 kg × 3 · 2 reps left". */
    val line: String,
    /** Its place among the work sets when it was logged; null for a set past the plan. */
    val number: Int?,
    val warmUp: Boolean = false,
    /** It started the running rest, so undoing it ends that rest. */
    val startedRest: Boolean = false,
) {
    companion object {
        /** Saves "no set" as an empty list. */
        val Saver: Saver<LoggedSet?, Any> = listSaver(
            save = { s -> if (s == null) emptyList() else listOf(s.entryId, s.exercise, s.line, s.number, s.warmUp, s.startedRest) },
            restore = {
                if (it.isEmpty()) {
                    null
                } else {
                    LoggedSet(it[0] as Long, it[1] as String, it[2] as String, it[3] as Int?, it[4] as Boolean, it[5] as Boolean)
                }
            },
        )
    }
}

/** A set sent to the core and not in its view yet. [before] and [after] are the fields
 *  around the save, so that a save the core refuses can put them back. */
internal data class PendingSet(
    val entryId: Long,
    val exercise: String,
    val weightKg: Double,
    /** It fills a slot of the plan item for sure ([surelyCounts]). */
    val counts: Boolean,
    val warmUp: Boolean,
    val before: SetEditorState,
    val after: SetEditorState,
)

/**
 * Whether a set at [kg] is certain to count toward [item], so the loop can mark it
 * before the core has answered: it carries at least the load the plan or today's sets
 * ask for. A lighter set may be a warm-up, which is the core's call; it is marked once
 * the core's view has it.
 */
internal fun surelyCounts(item: PrescriptionView, kg: Double): Boolean =
    kg >= (item.load_kg ?: item.added_kg ?: item.logged_sets.maxOfOrNull { it.weight_kg } ?: 0.0)

/** This plan item with the [pending] sets that surely count already on it. */
internal fun PrescriptionView.withPending(pending: List<PendingSet>): PrescriptionView {
    val ahead = pending.count { p -> p.counts && p.exercise == exercise && logged_sets.none { it.entry_id == p.entryId } }
    if (ahead == 0) return this
    val sets = sets_done + ahead
    return copy(sets_done = sets, done = done || sets >= plannedSetCount(this))
}

/** Every field re-seeded for [name] from its open plan item (in [items]), else
 *  its last logged set (in [recentLifts]), else just renamed, so a chip switch
 *  never carries one exercise's load into another. Effort is never seeded (it is
 *  rated fresh) and the buffer is fresh again. [cueFor] is the cue load the
 *  lifter applied to an item ([AppliedCueLoads.forItem]). */
internal fun SetEditorState.reseededTo(
    name: String,
    items: List<PrescriptionView>,
    recentLifts: List<LiftResultView>,
    weightUnit: WeightUnit,
    cueFor: (PrescriptionView) -> AppliedCue?,
): SetEditorState {
    val open = planItemFor(items.filter { !it.done }, name)
    val last = if (open == null) {
        val spellings = recentLifts.map { it.exercise }.distinct()
        val keys = nameKeys(spellings + name)
        val same = spellings.filterIndexedTo(HashSet()) { i, _ -> keys[i] == keys.last() }
        recentLifts.lastOrNull { it.exercise in same }
    } else {
        null
    }
    val seeded = when {
        open != null -> {
            val rx = prescriptionPrefill(open, weightUnit, cueFor(open))
            copy(
                exercise = open.exercise,
                weightText = rx.weightText ?: if (open.timed_hold || open.added_kg == 0.0) "0" else "",
                weightVerbatim = rx.weightKgVerbatim,
                reps = rx.reps,
                holdSec = rx.holdSec,
            )
        }
        last != null -> copy(
            exercise = last.exercise,
            weightText = loadFigure(last.weight_kg, weightUnit),
            weightVerbatim = last.weight_kg,
            reps = last.reps.coerceAtLeast(1),
            holdSec = last.hold_sec ?: holdSec,
        )
        // No plan item and no logged set to reseed from (an EDIT sheet, or an
        // unrecognised name): just rename, keeping the entered values.
        else -> copy(exercise = name)
    }
    return seeded.copy(rpe = null, weightFresh = true)
}

/** The fields after the loop logged [kg] under [name]: the next set opens on what was just
 *  done (an untouched Save repeats the load actually logged), and effort is rated anew. */
internal fun SetEditorState.afterLoggedSet(name: String, kg: Double): SetEditorState =
    copy(exercise = name, weightVerbatim = kg, weightFresh = true, rpe = null)

/** The fields with [item]'s working load restored after a warm-up, when the plan
 *  prescribes one (else unchanged); a hold keeps its seconds. */
internal fun SetEditorState.withWorkingLoad(
    item: PrescriptionView,
    holdMode: Boolean,
    weightUnit: WeightUnit,
    cueFor: (PrescriptionView) -> AppliedCue?,
): SetEditorState {
    val rx = prescriptionPrefill(item, weightUnit, cueFor(item))
    if (rx.weightText == null || rx.weightKgVerbatim == null) return this
    return copy(weightText = rx.weightText, weightVerbatim = rx.weightKgVerbatim, reps = if (holdMode) reps else rx.reps)
}

/** Planned set count for a lift/calisthenics item: at least 1 even when the core
 *  omitted `sets`, so "k of N" and the slot row never render 0 slots. Runs carry
 *  no set count (their completion is distance/time), so callers gate on discipline. */
internal fun plannedSetCount(item: PrescriptionView): Int = maxOf(item.sets, 1)

/** The counted sets of [item] that fell short of its reps or its hold time, as the core
 *  judged them ([ItemSetView.short]). */
internal fun shortSets(item: PrescriptionView): List<ShortSet> =
    item.logged_sets.filter { it.qualifies }.mapIndexedNotNull { i, s ->
        if (s.short) ShortSet(i, s.hold_sec ?: s.reps, seconds = s.hold_sec != null) else null
    }

/** The 1-based set number the next Save logs, clamped to the planned count so a
 *  fully-logged item reads "N of N", never "N+1 of N". */
internal fun nextSetNumber(item: PrescriptionView): Int =
    (item.sets_done + 1).coerceIn(1, plannedSetCount(item))

/** The next open lift item to move to once [exercise] completes: the first
 *  not-done named item that is not [exercise] itself (a run item has no name and
 *  is logged elsewhere). Null when nothing else is open. */
internal fun nextOpenItem(items: List<PrescriptionView>, exercise: String): PrescriptionView? {
    val open = items.filter { !it.done && it.exercise.isNotBlank() }
    val keys = nameKeys(open.map { it.exercise } + exercise)
    return open.filterIndexed { i, _ -> keys[i] != keys.last() }.firstOrNull()
}

/** Whether [kg] sits on the 0.01 kg wire grid every typed load is saved on
 *  ([lbToKgWire] for lb, the kg field's two decimals). A load off it was never
 *  entered by a lifter: the core's exact lb divisions (`230.0 / LB_PER_KG`). */
private fun onKgWireGrid(kg: Double): Boolean = (kg * 100.0).roundOrZero() / 100.0 == kg

/** The wire kg an editor Save emits: 0 for a bodyweight rung; the seeded
 *  verbatim kg while the weight buffer is untouched ([weightFresh]) and that kg
 *  is on the wire grid ([onKgWireGrid]), so an untouched Save is lossless (a
 *  100 kg set shown as "220.5" lb stays 100 kg) and a loop repeat re-emits the
 *  load actually saved; otherwise the displayed buffer, converting lb→kg, so an
 *  off-grid seed (102.05828… kg shown as "102.06" or "225" lb) stores what the
 *  field shows. Null when the buffer parses to nothing. */
internal fun resolveSaveWeightKg(
    bodyweightMode: Boolean,
    weightFresh: Boolean,
    weightVerbatim: Double?,
    weightText: String,
    weightUnit: WeightUnit,
): Double? = when {
    bodyweightMode -> 0.0
    weightFresh && weightVerbatim != null && onKgWireGrid(weightVerbatim) -> weightVerbatim
    else -> weightText.toDoubleOrNull()
        ?.let { if (weightUnit == WeightUnit.Lb) lbToKgWire(it) else it }
}

/** Build the set event for the editor: a fresh [Event.LogSet] when adding, or an
 *  [Event.AmendSet] targeting the logged set when editing. */
internal fun setEditEvent(
    initial: LiftResultView?,
    exercise: String,
    weightKg: Double,
    reps: Int,
    rpe: Double,
    observedAt: Long,
    holdSec: Int? = null,
): Event = when {
    initial == null -> Event.LogSet(exercise, weightKg, reps, rpe, observedAt, holdSec = holdSec)
    // observedAtFallback is the row's ORIGINAL stamp, so the core replaces the
    // matched row instead of duplicating it.
    else -> Event.AmendSet(initial.entry_id, exercise, weightKg, reps, rpe, observedAt, observedAtFallback = initial.observed_at, holdSec = holdSec)
}

/** The reps left at effort [rpe] as a bare figure: "2", "4+", "1–2" for a half point. */
internal fun repsLeftFigure(rpe: Double): String {
    val rir = repsLeft(rpe)
    val n = rir.toInt()
    return when {
        isOpenEnded(rir) -> "${CoreConstants.OPEN_ENDED_RIR.toInt()}+"
        rir % 1.0 == 0.0 -> "$n"
        else -> "$n\u2013${n + 1}"
    }
}

/** Plain "reps left" for an RPE on the RIR-based scale: 10 → "0 reps left",
 *  9 → "1 rep left", 8 → "2 reps left", 6 or below → "4+ reps left", a half
 *  point → a range ("1–2 reps left"). Always says "reps", so it never reads as
 *  sets. The one wording for effort in the editor, the loop and History; [short]
 *  is History's set-table column ("2 left"), beside a load that already says what
 *  is counted. */
internal fun repsLeftText(res: PlatformResources, rpe: Double, short: Boolean = false): String {
    val rir = repsLeft(rpe)
    val n = rir.toInt()
    return when {
        isOpenEnded(rir) -> res.getString(if (short) Res.string.history_set_left_4plus else Res.string.log_reps_left_4plus)
        rir % 1.0 == 0.0 -> res.getQuantityString(if (short) Res.plurals.history_set_left else Res.plurals.log_reps_left, n, n)
        else -> res.getString(if (short) Res.string.history_set_left_range else Res.string.log_reps_left_range, n, n + 1)
    }
}

/** The primary History/line summary for a logged set. A timed hold renders its
 *  seconds ("30 s hold", "30 s hold · +10 kg" when loaded); a reps×load set
 *  renders "100 kg × 5". " · 2 reps left" follows ONLY when an effort was
 *  recorded. A set without a load reads "12 reps"; one [added] to body weight
 *  "+10 kg × 5". A number and its unit never break across lines. Never fabricates
 *  an effort or a "0 kg × 1" hold. */
internal fun liftSetLine(
    res: PlatformResources,
    holdSec: Int?,
    weightKg: Double,
    reps: Int,
    rpe: Double,
    rpeRecorded: Boolean,
    weightUnit: WeightUnit,
    added: Boolean = false,
): String {
    val load = res.getString(Res.string.log_value_with_unit, loadFigure(weightKg, weightUnit), weightSuffix(weightUnit))
    val base = when {
        holdSec != null && weightKg > 0.0 -> res.getString(Res.string.log_set_line_hold_loaded, holdSec, load)
        holdSec != null -> res.getString(Res.string.log_set_line_hold, holdSec)
        weightKg == 0.0 -> res.getQuantityString(Res.plurals.log_band_reps, reps, reps)
        else -> res.getString(Res.string.log_set_line_reps, if (added) "+$load" else load, reps)
    }
    return if (rpeRecorded) res.getString(Res.string.log_set_line_effort, base, repsLeftText(res, rpe)) else base
}

/** What the set editor reads from the model, built once for every host (the Log
 *  sheet, a History edit, the loop's nested edit), so each editor matches holds,
 *  bodyweight rungs and quick picks the same way. */
data class SetEditorInputs(
    /** The user's own exercises, newest first (the wire list is oldest first). */
    val recentExercises: List<String> = emptyList(),
    /** Today's and this week's prescribed exercises: the quick picks' tail, after
     *  today's open items and the recents. */
    val plannedExercises: List<String> = emptyList(),
    /** Prescribed timed-hold rungs (plan items and the ladders' rungs): a set of
     *  one of them is a hold (seconds), its weight the added load. */
    val holdExercises: Set<String> = emptySet(),
    /** Prescribed pure-bodyweight rungs (added load 0, a rung that takes no belt
     *  or vest): no load to enter. A load-capable rung keeps its field even at 0. */
    val bodyweightExercises: Set<String> = emptySet(),
) {
    companion object {
        fun from(model: ViewModel): SetEditorInputs {
            val planItems = model.next_session?.items.orEmpty() + model.week_plan.flatMap { it.items }
            return SetEditorInputs(
                recentExercises = model.lifts.asReversed().map { it.exercise }.distinct(),
                plannedExercises = planItems.map { it.exercise }.filter { it.isNotEmpty() }.distinct(),
                holdExercises = (
                    planItems.filter { it.timed_hold }.map { it.exercise } +
                        model.calisthenics_ladders.flatMap { it.rungs }.filter { it.timed_hold }.map { it.name }
                    ).toSet(),
                bodyweightExercises = planItems.filter { it.added_kg == 0.0 && it.calis?.load_capable != true }.map { it.exercise }.toSet(),
            )
        }
    }
}
