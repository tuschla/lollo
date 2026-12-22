package app.milestone

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.main_action_subject
import app.milestone.resources.main_chip_safety
import app.milestone.resources.plan_calis_rate_effort
import app.milestone.resources.plan_calis_unplaced
import app.milestone.resources.plan_check_any_session
import app.milestone.resources.plan_end_exercise
import app.milestone.resources.plan_ended_early
import app.milestone.resources.plan_face_effort
import app.milestone.resources.plan_face_hr
import app.milestone.resources.plan_face_pace_only
import app.milestone.resources.plan_face_per_side
import app.milestone.resources.plan_guide_first_version
import app.milestone.resources.plan_guide_first_weight
import app.milestone.resources.plan_guide_spelled
import app.milestone.resources.plan_guide_spelled_open
import app.milestone.resources.plan_reopen
import app.milestone.resources.plan_run_logged
import app.milestone.resources.plan_set_not_counted
import app.milestone.resources.plan_skip_exercise
import app.milestone.resources.today_last_run
import app.milestone.resources.today_row_started
import app.milestone.resources.today_rung
import app.milestone.resources.today_sets
import app.milestone.resources.today_sets_of
import app.milestone.resources.today_unit_reps
import app.milestone.resources.ui_label_value
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What an open item can do; none of it on a session that is only a preview. */
internal class ItemActions(
    /** The run action's label: "Track run" today, "Log run" for a past day. */
    val runLabel: String,
    val onLog: (PrescriptionView) -> Unit,
    val onRun: () -> Unit,
    val onEnd: (PrescriptionView) -> Unit,
    /** Picks an easier or harder variant; null hides the choice (a past day). */
    val onSetRung: ((LadderId, Int) -> Unit)? = null,
)

/**
 * A session's exercises: the first open one large ([CurrentItem]) while there are
 * [actions], the others as rows under a hairline each, then the settled ones.
 * [onReopen] null hides "Reopen". [ladders] place a bodyweight exercise among its
 * variants, [showGuide] spells the prescription out for a newcomer.
 */
@Composable
internal fun SessionItems(
    items: List<PrescriptionView>,
    weightUnit: WeightUnit,
    painArea: String?,
    actions: ItemActions?,
    onReopen: ((PrescriptionView) -> Unit)?,
    ladders: List<CalisLadderView> = emptyList(),
    showGuide: Boolean = false,
    lastRun: RunResultView? = null,
    ground: Color = BgElevated,
) {
    val (open, settled) = items.partition { !it.done }
    val current = if (actions != null) open.firstOrNull() else null
    Column {
        current?.let { CurrentItem(it, weightUnit, actions!!, ladders, showGuide, lastRun, ground) }
        if (current != null && items.size > 1) Spacer(Modifier.height(Space.Card.dp))
        val rows = open.filterNot { it === current } + settled
        rows.forEachIndexed { i, item ->
            if (i > 0 || current != null) HorizontalDivider(color = Hairline)
            if (item.done) SettledItemRow(item, painArea, onReopen) else OpenItemRow(item, weightUnit, actions)
        }
    }
}

/** An item's one large figure and what stands small beside it. */
internal data class ItemFigure(val value: String, val unit: String?)

private fun range(low: Int, high: Int): String = if (high > low) "$low\u2013$high" else "$low"

/** The weight a lift is done at: the prescribed one, else the one to start from. */
private val PrescriptionView.workKg: Double? get() = load_kg ?: suggested_load_kg

/**
 * The figure of a lift: its weight, the weight added to a bodyweight exercise, the
 * seconds of a hold, else the reps ([reps] is that word). Null when the item states
 * none of them.
 */
internal fun itemFigure(item: PrescriptionView, unit: WeightUnit, reps: String): ItemFigure? {
    val kg = item.workKg
    val added = item.added_kg ?: 0.0
    return when {
        kg != null && kg > 0.0 -> ItemFigure(loadFigure(kg, unit), weightSuffix(unit))
        item.timed_hold && item.hold_low_sec > 0 -> ItemFigure(range(item.hold_low_sec, item.hold_high_sec), "s")
        added > 0.0 -> ItemFigure("+${loadFigure(added, unit)}", weightSuffix(unit))
        item.reps_low > 0 -> ItemFigure(range(item.reps_low, item.reps_high), reps + repsSuffix(item))
        else -> null
    }
}

/** The core joins the clauses of a prescription with a middle dot: the sets and reps
 *  first, then the effort. */
private val ClauseBreak = Regex("""\s·\s""")

private fun leadClause(item: PrescriptionView): String = item.face_lead.split(ClauseBreak, limit = 2).first()

/** What the core has after "3×8–12" for an exercise without a load: " per side", or
 *  nothing. */
private fun repsSuffix(item: PrescriptionView): String {
    val counted = "${item.sets}×${range(item.reps_low, item.reps_high)}"
    return leadClause(item).takeIf { it.startsWith(counted) }?.removePrefix(counted).orEmpty()
}

/** The effort in the core's own words: "~2 reps left", "pick a weight for ~3 reps left". */
private fun effortText(item: PrescriptionView): String =
    item.face_detail.split(ClauseBreak).drop(1).joinToString(", ")

/** The line under the figure: "4 sets of 3, ~2 reps left", with only what the figure
 *  does not say. */
@Composable
private fun workLine(item: PrescriptionView, unit: WeightUnit): String {
    val n = plannedSetCount(item)
    val added = item.added_kg ?: 0.0
    val loaded = (item.workKg ?: 0.0) > 0.0 || (added > 0.0 && !item.timed_hold)
    val sets = if (loaded && item.reps_low > 0) {
        pluralStringResource(Res.plurals.today_sets_of, n, n, range(item.reps_low, item.reps_high))
    } else {
        pluralStringResource(Res.plurals.today_sets, n, n)
    }
    return listOfNotNull(
        sets,
        if (item.timed_hold && added > 0.0) "+${loadFigure(added, unit)}\u00A0${weightSuffix(unit)}" else null,
        effortText(item),
    ).filter { it.isNotBlank() }.joinToString(", ")
}

/**
 * The exercise the next set belongs to: its name and last time, the figure to do it at
 * with the plates or the variant beside it, the sets, and the one filled action. What
 * is rarely needed (another variant, ending it) stands under the action. Its evidence is
 * behind the session's "?". The return check has no action: any session logged today
 * completes it.
 */
@Composable
private fun CurrentItem(
    item: PrescriptionView,
    weightUnit: WeightUnit,
    actions: ItemActions,
    ladders: List<CalisLadderView>,
    showGuide: Boolean,
    lastRun: RunResultView?,
    ground: Color,
) {
    val guide = firstSessionGuide(item, showGuide)
    val isRun = item.kind == ItemKind.Run
    val safetyReason = safetyReasonText(item)
    // Ending the exercise stands beside its sets where there is room, else under the action.
    val end = @Composable { EndAction(item, actions) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val work = if (item.kind == ItemKind.Lift && guide.isEmpty()) workLine(item, weightUnit) else null
    val endLabel = endLabel(item)
    BoxWithConstraints(Modifier.testTag(planItemTag(item))) {
        val width = constraints.maxWidth
        val fits = remember(work, endLabel, width, measurer, density) {
            work != null && measurer.measure(work, Type.Body, maxLines = 1, softWrap = false).size.width +
                with(density) { Space.Md.dp.roundToPx() } + textActionWidthPx(measurer, density, endLabel) <= width
        }
        // A short window needs the height for the action.
        val endBeside = end.takeIf { fits && !LocalWindowLayout.current.shortHeight }
        Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
            if (item.safety_critical && safetyReason == null) Tag(stringResource(Res.string.main_chip_safety), TagTone.Danger)
            when (item.kind) {
                ItemKind.Lift -> LiftFace(item, weightUnit, ladders, work, ground, endBeside)
                ItemKind.Run -> RunFace(item, lastRun)
                ItemKind.ReturnCheck -> Text(item.summary, color = OnBgBody, style = Type.BodyBold)
            }
            safetyReason?.let { Text(it, color = OnBgBody, style = Type.Body) }
            noteOnFace(item)?.let { Text(it, color = OnBgMuted, style = Type.Caption) }
            guide.forEach { Text(it, color = OnBgBody, style = Type.Body) }
            val ladder = item.calis?.let { c -> ladders.firstOrNull { it.ladder == c.ladder } }
            if (item.calis?.needs_effort_rating == true) FaceNote(stringResource(Res.string.plan_calis_rate_effort))
            // A ladder the athlete was never placed on starts at its easiest variant.
            if (ladder != null && ladder.current_rung == null && item.calis.harder?.available == true && actions.onSetRung != null) {
                FaceNote(stringResource(Res.string.plan_calis_unplaced))
            }
            when (item.kind) {
                ItemKind.ReturnCheck -> FaceNote(stringResource(Res.string.plan_check_any_session))
                else -> planItemActionLabel(item, actions.runLabel)?.let { label ->
                    PrimaryButton(
                        label,
                        { if (isRun) actions.onRun() else actions.onLog(item) },
                        modifier = Modifier.padding(top = Space.Sm.dp).fillMaxWidth().testTag("plan-action-filled"),
                        description = stringResource(Res.string.main_action_subject, label, planItemName(item)),
                        minHeight = LargeControlHeight,
                    )
                }
            }
            if (item.kind == ItemKind.Lift) {
                VariantsAndUncounted(item, actions)
                if (endBeside == null) Box(Modifier.offset(x = -TextActionInset)) { end() }
            }
        }
    }
}

@Composable
private fun FaceNote(text: String) = Text(text, color = OnBgMuted, style = Type.Caption)

/** Under the action: the easier and harder variants, and the sets that did not count. */
@Composable
private fun VariantsAndUncounted(item: PrescriptionView, actions: ItemActions) {
    val calis = item.calis
    val onSetRung = actions.onSetRung
    if (calis != null && onSetRung != null) RungChips(calis, ground = BgTop) { onSetRung(calis.ladder, it.rung) }
    // Warm-ups and light sets stay listed but marked, so a floor of empty-bar singles
    // can't pass as the prescribed work.
    item.logged_sets.filter { !it.qualifies }.forEach { set ->
        FaceNote("${set.summary} \u00b7 ${stringResource(Res.string.plan_set_not_counted)}")
    }
}

/** "Skip exercise" while nothing is logged, else "End exercise". */
@Composable
private fun endLabel(item: PrescriptionView): String =
    stringResource(if (item.logged_sets.isEmpty()) Res.string.plan_skip_exercise else Res.string.plan_end_exercise)

/** Ends the exercise. Quiet: it is rarely needed and offers Undo. */
@Composable
private fun EndAction(item: PrescriptionView, actions: ItemActions) {
    val label = endLabel(item)
    TextAction(
        label,
        { actions.onEnd(item) },
        description = stringResource(Res.string.ui_label_value, label, item.exercise),
        tint = OnBgMuted,
    )
}

/** Above this font scale what stands beside a figure moves under it. */
internal const val BesideFontScale = 1.3f

/** The figure at the start and [beside] at the end of one row, or under it at a large
 *  font. */
@Composable
private fun FigureRow(figure: @Composable (Modifier) -> Unit, beside: (@Composable (Modifier) -> Unit)?) {
    if (beside == null) {
        figure(Modifier.fillMaxWidth())
    } else if (LocalDensity.current.fontScale > BesideFontScale) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
            figure(Modifier.fillMaxWidth())
            beside(Modifier)
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
            figure(Modifier.weight(1.15f))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { beside(Modifier) }
        }
    }
}

/** A drawing over its caption, both at the edge of the card they stand by. The drawing is silent:
 *  the caption says the same. */
@Composable
private fun Captioned(caption: String, drawing: @Composable () -> Unit) {
    val under = LocalDensity.current.fontScale > BesideFontScale
    Column(horizontalAlignment = if (under) Alignment.Start else Alignment.End, verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
        // A short window needs the height for the action.
        if (!LocalWindowLayout.current.shortHeight) Box(Modifier.clearAndSetSemantics { }) { drawing() }
        Text(caption, color = OnBgMuted, style = Type.Caption.merge(TabularFigures), textAlign = if (under) TextAlign.Start else TextAlign.End)
    }
}

@Composable
private fun LiftFace(item: PrescriptionView, unit: WeightUnit, ladders: List<CalisLadderView>, work: String?, ground: Color, onEnd: (@Composable () -> Unit)?) {
    val name = item.face_name.ifBlank { item.exercise }
    val gap = with(LocalDensity.current) { Space.Md.dp.roundToPx() }
    BesideOrStacked(
        lead = { Text(name, color = OnBgBody, style = Type.Title) },
        trail = { lastLine(item)?.let { FaceNote(it) } ?: Box(Modifier) },
        modifier = Modifier.fillMaxWidth(),
    ) { lead, trailWidth, width -> lead.maxIntrinsicWidth(Constraints.Infinity) + gap + trailWidth <= width }
    val figure = itemFigure(item, unit, stringResource(Res.string.today_unit_reps))
    if (figure == null) {
        Text(item.face_detail.ifBlank { item.summary }, color = OnBgBody, style = Type.Body)
        return
    }
    val ladder = item.calis?.let { c -> ladders.firstOrNull { it.ladder == c.ladder && it.rungs.size > 1 } }
    FigureRow(
        figure = { FigureText(figure.value, Type.FigureLg, it, unit = figure.unit) },
        beside = when {
            item.plates_per_side.isNotEmpty() -> { _ ->
                val plates = item.plates_per_side.joinToString(" \u00b7 ") { plateFigure(it) }
                Captioned(stringResource(Res.string.plan_face_per_side, plates)) { PlateStack(item.plates_per_side, unit) }
            }
            ladder != null -> { _ ->
                Captioned(stringResource(Res.string.today_rung, item.calis.rung + 1, ladder.rungs.size)) {
                    RungTrace(ladder.rungs.size, item.calis.rung, ground = ground)
                }
            }
            else -> null
        },
    )
    // Null: a newcomer's guide says the same in a sentence.
    if (work == null) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(work, color = OnBgBody, style = Type.Body.copy(fontWeight = FontWeight.Medium), modifier = Modifier.weight(1f, fill = false))
        if (onEnd != null) Box(Modifier.offset(x = TextActionInset)) { onEnd() }
    }
}

/** A run: its distance, time or repeats, the pace and heart rate to run it at, how it is
 *  built, and beside the figure the route of the last run with one. */
@Composable
private fun RunFace(item: PrescriptionView, lastRun: RunResultView?) {
    val unit = rememberDistanceUnit()
    val head = runFaceHead(item, unit)
    val target = item.run_target
    if (head == null || target == null) {
        Text(item.summary, color = OnBgBody, style = Type.BodyBold)
    } else {
        // The core joins a figure and its unit with a no-break space.
        val cut = head.lastIndexOf('\u00A0').takeIf { it > 0 && it >= head.length - 5 }
        FigureRow(
            figure = { m ->
                FigureText(if (cut != null) head.substring(0, cut).replace('\u00A0', ' ') else head, Type.FigureLg, m, unit = cut?.let { head.substring(it + 1) })
            },
            beside = lastRun?.let { r ->
                { _ ->
                    Captioned(stringResource(Res.string.today_last_run, runDistLabel(r.distance_km, unit))) { RouteThumb(r.route, Modifier) }
                }
            },
        )
        val targets = listOfNotNull(
            target.pace_label.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.plan_face_pace_only, it) },
            target.hr_label.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.plan_face_hr, it) },
        )
        targets.forEach { Text(it, color = OnBgBody, style = Type.Body.copy(fontWeight = FontWeight.Medium)) }
        if (target.effort_detail.isNotBlank()) FaceNote(stringResource(Res.string.plan_face_effort, target.effort_detail))
        item.run_structure?.let { runStructureLine(it) }?.takeIf { it.isNotBlank() }?.let { FaceNote(it) }
    }
    val logged = runProgressText(currentResources(), item, unit)
    if (logged.isNotBlank()) FaceNote(stringResource(Res.string.plan_run_logged, logged))
}

/**
 * An item that is not the current one: its name, and its sets at the end ("3×8 @ 60 kg").
 * With [actions] a tap logs it; without, it is a preview.
 */
@Composable
private fun OpenItemRow(item: PrescriptionView, weightUnit: WeightUnit, actions: ItemActions?) {
    val isRun = item.kind == ItemKind.Run
    val name = planItemName(item)
    val unit = rememberDistanceUnit()
    val lead = when (item.kind) {
        ItemKind.ReturnCheck -> ""
        ItemKind.Run -> runFaceHead(item, unit) ?: item.face_lead
        ItemKind.Lift -> {
            val kg = item.suggested_load_kg?.takeIf { item.load_kg == null && '@' !in item.face_lead }
            if (kg == null) leadClause(item) else "${leadClause(item)} @\u00A0${loadFigure(kg, weightUnit)}\u00A0${weightSuffix(weightUnit)}"
        }
    }
    val detail = if (item.sets_done > 0) {
        stringResource(Res.string.today_row_started, item.sets_done, plannedSetCount(item), lead)
    } else {
        lead
    }.takeIf { it != name }.orEmpty()
    val label = if (actions == null) null else planItemActionLabel(item, actions.runLabel)
    val cd = label?.let { stringResource(Res.string.main_action_subject, it, name) }
    val gap = with(LocalDensity.current) { Space.Md.dp.roundToPx() }
    val safetyReason = safetyReasonText(item)
    Box(Modifier.testTag(planItemTag(item))) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(
                    if (cd == null) Modifier else Modifier
                        .clip(AppShapes.Cell)
                        .clickable(role = Role.Button) { if (isRun) actions!!.onRun() else actions!!.onLog(item) }
                        .semantics { contentDescription = cd },
                )
                .heightIn(min = ActionMinHeight)
                .padding(vertical = Space.Md.dp),
            verticalArrangement = Arrangement.spacedBy(Space.Xs.dp, Alignment.CenterVertically),
        ) {
            if (item.safety_critical && safetyReason == null) Tag(stringResource(Res.string.main_chip_safety), TagTone.Danger)
            BesideOrStacked(
                lead = { Text(name, color = OnBgBody, style = Type.BodyBold) },
                trail = { Text(detail, color = OnBgMuted, style = Type.Body.merge(TabularFigures)) },
                modifier = Modifier.fillMaxWidth(),
            ) { l, trailWidth, width -> l.maxIntrinsicWidth(Constraints.Infinity) + gap + trailWidth <= width }
            safetyReason?.let { Text(it, color = OnBgBody, style = Type.Caption) }
            noteOnFace(item)?.let { FaceNote(it) }
            val logged = if (isRun) runProgressText(currentResources(), item, unit) else ""
            if (logged.isNotBlank()) FaceNote(stringResource(Res.string.plan_run_logged, logged))
        }
    }
}

/** A settled item as one row: its sets with a ✓, "Ended early k/N", or its
 *  [settledLabel]; a skip or a pain stop has a neutral dash. An exercise the user ended
 *  offers "Reopen"; a run, the return check and an item done by its sets have nothing to
 *  reopen. */
@Composable
private fun SettledItemRow(item: PrescriptionView, painArea: String?, onReopen: ((PrescriptionView) -> Unit)?) {
    val isLift = item.kind == ItemKind.Lift
    val isCheck = item.kind == ItemKind.ReturnCheck
    val skipped = !isCheck && item.status.isSkipped
    val label = when {
        isCheck -> ""
        !skipped && item.ended_early -> stringResource(Res.string.plan_ended_early, item.sets_done, plannedSetCount(item))
        else -> settledLabel(
            item.status,
            if (isLift) "${item.sets_done}/${plannedSetCount(item)}" else runProgressText(currentResources(), item, rememberDistanceUnit()),
            painArea,
        )
    }
    Row(
        Modifier.testTag(planItemTag(item)).fillMaxWidth().heightIn(min = ActionMinHeight).padding(vertical = Space.Sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        SettledMark(skipped)
        Text(planItemName(item), color = OnBgMuted, style = Type.Body, modifier = Modifier.weight(1f))
        if (label.isNotBlank()) Text(label, color = OnBgMuted, style = Type.Caption.merge(TabularFigures))
        if (onReopen != null && isLift && (item.ended_early || (skipped && item.status != ItemStatus.StoppedPain))) {
            val reopen = stringResource(Res.string.plan_reopen)
            TextAction(reopen, { onReopen(item) }, description = stringResource(Res.string.ui_label_value, reopen, item.exercise))
        }
    }
}

/** The prescribed reps in reserve as a whole number, or null for a half-point target the
 *  guide can't state plainly. An open-ended "4+" reads as its least, 4. */
internal fun prescribedRir(rpe: Double): Int? {
    val rir = repsLeft(rpe)
    return when {
        isOpenEnded(rir) -> CoreConstants.OPEN_ENDED_RIR.toInt()
        rir % 1.0 == 0.0 -> rir.toInt()
        else -> null
    }
}

/** For an item with no load to start from (never logged, no prescribed or
 *  suggested load): the reps a first weight should be liftable for, reps_low
 *  plus the prescribed reps in reserve. Null otherwise. */
internal fun PrescriptionView.firstWeightReps(): Int? {
    if (reps_low <= 0 || last_set != null || logged_sets.isNotEmpty() || load_kg != null || suggested_load_kg != null) return null
    return target_rpe?.let(::prescribedRir)?.let { reps_low + it }
}

/**
 * Plain-language lines for a newcomer's current lift, from the item's own numbers:
 * the prescription spelled out ("5 sets of 5 reps, stopping with about 3 reps left")
 * while the core says to guide ([TodaySurfaceView.show_guide]), and, when the item has no
 * history and no load to start from, how to pick a first weight: one you could
 * lift about reps + reps-in-reserve times (the definition of reps in reserve).
 * A bodyweight exercise picks its version (the easier / harder rung) instead of
 * a weight. The reps-left target is said once, in the spelled-out line.
 */
@Composable
private fun firstSessionGuide(item: PrescriptionView, showGuide: Boolean): List<String> {
    if (item.kind != ItemKind.Lift || item.timed_hold || !showGuide) return emptyList()
    if (item.sets <= 0 || item.reps_low <= 0) return emptyList()
    val rpe = item.target_rpe ?: return emptyList()
    val rir = prescribedRir(rpe) ?: return emptyList()
    val reps = range(item.reps_low, item.reps_high)
    val bodyweight = item.calis != null && (item.added_kg ?: 0.0) == 0.0
    return buildList {
        add(
            if (isOpenEnded(repsLeft(rpe))) {
                stringResource(Res.string.plan_guide_spelled_open, item.sets, reps, rir)
            } else {
                pluralStringResource(Res.plurals.plan_guide_spelled, rir, item.sets, reps, rir)
            },
        )
        item.firstWeightReps()?.let {
            add(stringResource(if (bodyweight) Res.string.plan_guide_first_version else Res.string.plan_guide_first_weight, it))
        }
    }
}
