package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.milestone.resources.Res
import app.milestone.resources.log_rest_left_cd
import app.milestone.resources.main_chip_on_hold
import app.milestone.resources.main_hold_review_health
import app.milestone.resources.main_next_session_overline
import app.milestone.resources.main_plan_item_track
import app.milestone.resources.main_plan_prompt_body
import app.milestone.resources.main_plan_prompt_cta
import app.milestone.resources.main_plan_prompt_title
import app.milestone.resources.main_plan_withheld_empty_body
import app.milestone.resources.main_plan_withheld_empty_cta
import app.milestone.resources.main_plan_withheld_empty_title
import app.milestone.resources.main_plan_withheld_health_body
import app.milestone.resources.main_plan_withheld_health_title
import app.milestone.resources.main_rest_day
import app.milestone.resources.main_rest_pill
import app.milestone.resources.main_session_on_hold
import app.milestone.resources.main_setup_prompt_body
import app.milestone.resources.main_setup_prompt_cta
import app.milestone.resources.main_setup_prompt_title
import app.milestone.resources.today_exercises
import app.milestone.resources.today_join
import app.milestone.resources.today_rest_next
import app.milestone.resources.today_rest_title
import app.milestone.resources.today_sets
import app.milestone.resources.today_strides
import app.milestone.resources.trace_session_cd
import app.milestone.resources.track_step_cooldown
import app.milestone.resources.track_step_warmup
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The smallest size (sp) a headline steps down to so its longest word fits the line. */
private const val HeadlineFloorSp = 22

/** [Type.Headline] at the size where no word of [text] breaks in [widthPx]. */
@Composable
internal fun headlineStyle(text: String, widthPx: Int): TextStyle {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(text, widthPx, density, measurer) {
        var sp = Type.Headline.fontSize.value.toInt()
        while (sp > HeadlineFloorSp &&
            measurer.measure(text, Type.Headline.copy(fontSize = sp.sp)).multiParagraph.minIntrinsicWidth > widthPx
        ) sp -= 2
        Type.Headline.copy(fontSize = sp.sp)
    }
}

/**
 * The top of Today: the day's name as the screen's headline with its [actions] beside it
 * (under it where its longest word leaves them no room), one line of [facts], then
 * [content]. It stands on the ground, not in a card.
 */
@Composable
internal fun DayHead(
    title: String,
    facts: String?,
    tag: String,
    actions: (@Composable RowScope.() -> Unit)? = null,
    chips: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    BoxWithConstraints(Modifier.testTag(tag).fillMaxWidth()) {
        val style = headlineStyle(title, constraints.maxWidth)
        Column(verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
            val name = @Composable { Text(title, color = OnBgBody, style = style, modifier = Modifier.semantics { heading() }) }
            if (actions == null) {
                name()
            } else {
                BesideOrStacked(
                    lead = name,
                    trail = { Row(verticalAlignment = Alignment.CenterVertically, content = actions) },
                    modifier = Modifier.fillMaxWidth(),
                ) { lead, trailWidth, width -> lead.minIntrinsicWidth(Constraints.Infinity) + trailWidth <= width }
            }
            FactsLine(facts, chips)
            content?.invoke(this)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactsLine(facts: String?, chips: (@Composable () -> Unit)?) {
    if (facts.isNullOrBlank() && chips == null) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
        verticalArrangement = Arrangement.spacedBy(Space.Sm.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (!facts.isNullOrBlank()) Text(facts, color = OnBgMuted, style = Type.Body)
        chips?.invoke()
    }
}

/** "4 exercises, 14 sets", "5 of 14 sets done" once one is logged, a run's distance or
 *  time; null for a session of neither. */
@Composable
private fun sessionFacts(s: SessionPlanView): String? {
    val lifts = s.items.filter { it.kind == ItemKind.Lift }
    if (lifts.isEmpty()) {
        val run = s.runItem ?: s.items.firstOrNull { it.kind == ItemKind.Run } ?: return null
        return runFaceHead(run, rememberDistanceUnit())
    }
    val sets = lifts.sumOf(::plannedSetCount)
    val done = lifts.sumOf { minOf(it.sets_done, plannedSetCount(it)) }
    return if (done > 0) {
        pluralStringResource(Res.plurals.trace_session_cd, sets, done, sets)
    } else {
        stringResource(
            Res.string.today_join,
            pluralStringResource(Res.plurals.today_exercises, lifts.size, lifts.size),
            pluralStringResource(Res.plurals.today_sets, sets, sets),
        )
    }
}

/** A lift session's exercises as [SessionTrace] draws them. */
internal fun traceExercises(items: List<PrescriptionView>): List<TraceExercise> =
    items.filter { it.kind == ItemKind.Lift }.map { TraceExercise(it.face_name.ifBlank { it.exercise }, plannedSetCount(it), it.sets_done, shortSets(it)) }

/** A planned run as a line: a node for the warm-up, for each repeat and for each whole
 *  kilometer or mile, the ones already run filled. Empty for a run without either. */
@Composable
private fun runParts(item: PrescriptionView, unit: DistanceUnit): List<TraceExercise> {
    val s = item.run_structure
    val warmUp = stringResource(Res.string.track_step_warmup)
    val coolDown = stringResource(Res.string.track_step_cooldown)
    val head = runFaceHead(item, unit) ?: return emptyList()
    val whole = item.run_head_km?.let { metersToDisplay(it * 1000.0, unit).toInt() } ?: 0
    val logged = metersToDisplay(item.run_logged_km * 1000.0, unit).toInt()
    val main = when {
        s != null && s.reps > 0 -> TraceExercise(head, s.reps, 0)
        s != null && s.run_walk.isNotEmpty() -> TraceExercise(head, s.run_walk.size, 0)
        whole > 0 -> TraceExercise(head, whole, minOf(logged, whole))
        else -> return emptyList()
    }
    return listOfNotNull(
        TraceExercise(warmUp, 1, 0).takeIf { (s?.warmup_min ?: 0) > 0 },
        main,
        TraceExercise(coolDown, 1, 0).takeIf { (s?.cooldown_min ?: 0) > 0 },
        s?.takeIf { it.strides_reps > 0 }?.let { TraceExercise(stringResource(Res.string.today_strides), it.strides_reps, 0) },
    )
}

/** The session as its line: a node per set, or per part of a run. */
@Composable
private fun SessionLine(s: SessionPlanView) {
    val lifts = remember(s.items) { traceExercises(s.items) }
    if (lifts.isNotEmpty()) {
        val open = s.items.filter { it.kind == ItemKind.Lift }.indexOfFirst { !it.done }
        // In landscape the names give their line to the card, which has the current one.
        SessionTrace(lifts, Modifier.padding(top = Space.Sm.dp).testTag("session-trace"), current = open, labels = !LocalWindowLayout.current.shortHeight)
        return
    }
    val run = s.items.firstOrNull { it.kind == ItemKind.Run } ?: return
    val parts = runParts(run, rememberDistanceUnit())
    // Its words are the card's under it.
    if (parts.isNotEmpty()) {
        SessionTrace(parts, Modifier.padding(top = Space.Sm.dp).clearAndSetSemantics { }, current = -1, kind = TraceKind.Run)
    }
}

/**
 * The session's name, its size and its line. "Move" and the one "?" over all its evidence
 * stand beside the name. A safety-critical adjustment that reshaped the session keeps its
 * SAFETY card here; any other is stated once, in the card under this one, and leaves the
 * "Adjusted" tag here.
 */
@Composable
internal fun SessionHead(card: TodayCard.SessionHead, scope: TodayScope) {
    val s = card.view
    var open by rememberSaveable(s.epoch_day, s.title) { mutableStateOf(false) }
    val hasEvidence = s.items.isNotEmpty() || card.coachStatus.isNotEmpty() || card.adjustment != null
    val rest = if (card.today && s.actionable) LocalRestRunning.current.collectAsState().value else null
    val facts = sessionFacts(s)
    DayHead(
        title = s.title,
        // A short window has no bar above with the date.
        facts = if (card.today && !LocalWindowLayout.current.shortHeight) facts else listOfNotNull(planDateLabel(s.epoch_day), facts).joinToString(" \u00b7 "),
        tag = if (card.today) "todays-session" else "next-session",
        actions = { HeadActions(s, scope, open, hasEvidence) { open = !open } },
        chips = if (card.adjusted || rest != null) {
            {
                if (card.adjusted) AdjustedChip()
                // A rest running from the set loop stays visible after the sheet closes.
                rest?.let { RestTag(it) }
            }
        } else {
            null
        },
    ) {
        SessionMoveNotes(s)
        BreakNote(s)
        if (s.status == SessionStatus.Blocked) Tag(stringResource(Res.string.main_chip_on_hold), TagTone.Danger)
        if (open) {
            PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
                card.coachStatus.forEach { PanelAdjustment(it) }
                card.adjustment?.takeIf { !it.safety_critical }?.let { PanelAdjustment(it, showSummary = false) }
                SessionItemsEvidence(s.items)
            }
        }
        card.adjustment?.takeIf { it.safety_critical }?.let { a ->
            EvidenceCard(
                a.summary, a.evidence,
                confidenceInWhy = false, why = a.why,
                glossary = a.glossary, spokenSubject = a.subject,
                proseSummary = a.prose,
            )
        }
        SessionLine(s)
    }
}

/** "Move", used rarely and so quiet, and the "?", its disc ending at the content edge. */
@Composable
private fun RowScope.HeadActions(s: SessionPlanView, scope: TodayScope, open: Boolean, hasEvidence: Boolean, onToggle: () -> Unit) {
    SessionMoveAction(s, scope.today, scope.onMove)
    if (hasEvidence) Box(Modifier.offset(x = DisclosureEdgeInset)) { DisclosureButton(open, subject = s.title, onClick = onToggle) }
}

/** "Rest 1:42" while a rest from the set loop is still running; nothing once it
 *  is over. Ticks every second only while shown. */
@Composable
private fun RestTag(run: RestRun) {
    val now = rememberTicker(1_000L)
    val leftSec = ((run.endAtMillis - now) / 1000L).toInt()
    if (leftSec <= 0) return
    val clock = fmtClock(leftSec)
    Tag(
        stringResource(Res.string.main_rest_pill, clock),
        TagColors(AccentTint, OnBgBody),
        description = stringResource(Res.string.log_rest_left_cd, clock),
    )
}

/** The session's exercises in one card, the current one large. */
@Composable
internal fun SessionItemsCard(card: TodayCard.SessionItems, scope: TodayScope) {
    val s = card.view
    if (s.items.isEmpty()) {
        Text(
            stringResource(if (s.status == SessionStatus.Blocked) Res.string.main_session_on_hold else Res.string.main_rest_day),
            color = OnBgMuted,
            style = Type.Body,
        )
        return
    }
    val res = currentResources()
    val onEvent = scope.actions.onEvent
    val live = card.today && s.actionable
    val lastRun = remember(scope.model.runs) { scope.model.runs.lastOrNull { it.route.isNotEmpty() } }
    PlainCard(contentPadding = SessionCardPadding) {
        SessionItems(
            s.items,
            weightUnit = scope.weightUnit,
            painArea = scope.painArea,
            actions = if (!live) null else ItemActions(
                runLabel = stringResource(Res.string.main_plan_item_track),
                onLog = scope.actions.onLogPlanItem,
                onRun = scope.actions.onTrackRun,
                onEnd = { endExerciseWithUndo(res, it, scope.today, onEvent) },
                onSetRung = { ladder, rung -> onEvent(Event.SetCalisthenicsRung(ladder, rung, AppClock.nowSec())) },
            ),
            onReopen = if (live) ({ reopenExercise(it, scope.today, onEvent) }) else null,
            ladders = scope.model.calisthenics_ladders,
            showGuide = scope.model.today_surface.show_guide,
            lastRun = lastRun,
        )
    }
}

/** The rows at the foot have their own height, so the foot needs less than the sides. */
private val SessionCardPadding = PaddingValues(start = Space.Sheet.dp, top = Space.Sheet.dp, end = Space.Sheet.dp, bottom = Space.Md.dp)

/** A plan rest day: what comes next, and when. The week stands right under it. */
@Composable
internal fun RestHead(card: TodayCard.RestHead) {
    DayHead(
        title = stringResource(Res.string.today_rest_title),
        facts = stringResource(Res.string.today_rest_next, card.next.title, planDateLabel(card.next.epoch_day)),
        tag = "rest-day",
    )
}

/** The next session on a day with nothing left to do: its day, its exercises, "Move" and
 *  its "?". Nothing here can be started. */
@Composable
internal fun NextSessionCard(card: TodayCard.NextSession, scope: TodayScope) {
    val s = card.view
    var open by rememberSaveable(s.epoch_day, s.title) { mutableStateOf(false) }
    Box(Modifier.testTag("next-session")) {
        PlainCard(contentPadding = SessionCardPadding) {
            BesideOrStacked(
                lead = {
                    Column {
                        TileOverline(stringResource(Res.string.main_next_session_overline), color = OnBgMuted)
                        SheetTitle(s.title)
                    }
                },
                trail = { Row(verticalAlignment = Alignment.CenterVertically) { HeadActions(s, scope, open, s.items.isNotEmpty()) { open = !open } } },
                modifier = Modifier.fillMaxWidth(),
            ) { lead, trailWidth, width -> lead.minIntrinsicWidth(Constraints.Infinity) + trailWidth <= width }
            Text(
                listOfNotNull(planDateLabel(s.epoch_day), sessionFacts(s)).joinToString(" \u00b7 "),
                color = OnBgMuted,
                style = Type.Body,
            )
            SessionMoveNotes(s)
            BreakNote(s)
            if (open) SessionItemsEvidence(s.items)
            SessionItems(s.items, scope.weightUnit, scope.painArea, actions = null, onReopen = null)
        }
    }
}

/**
 * No plan: the name of that, one sentence, a session's line still without a set in it, and
 * the one action that changes it. Where a plan can't be built it says why and where to fix
 * it, never a dead button.
 */
@Composable
internal fun NoPlanCard(prompt: PlanPrompt, scope: TodayScope) {
    val (title, body, cta) = when (prompt) {
        PlanPrompt.Setup -> Triple(Res.string.main_setup_prompt_title, Res.string.main_setup_prompt_body, Res.string.main_setup_prompt_cta)
        PlanPrompt.Generate -> Triple(Res.string.main_plan_prompt_title, Res.string.main_plan_prompt_body, Res.string.main_plan_prompt_cta)
        PlanPrompt.HealthHold -> Triple(Res.string.main_plan_withheld_health_title, Res.string.main_plan_withheld_health_body, Res.string.main_hold_review_health)
        PlanPrompt.NothingToPlan -> Triple(Res.string.main_plan_withheld_empty_title, Res.string.main_plan_withheld_empty_body, Res.string.main_plan_withheld_empty_cta)
    }
    val actions = scope.actions
    DayHead(title = stringResource(title), facts = stringResource(body), tag = "no-plan") {
        FinishTrace(EmptySession, Modifier.fillMaxWidth().padding(vertical = Space.Lg.dp).height(150.dp), silent = true)
        PrimaryButton(
            stringResource(cta),
            onClick = {
                when (prompt) {
                    PlanPrompt.Setup -> actions.onStartSetup()
                    PlanPrompt.Generate -> actions.onEvent(Event.GeneratePlan(scope.today))
                    PlanPrompt.HealthHold -> actions.onOpenProfile(holdProfileRow(scope.model.hold_reason, scope.model.profile?.health))
                    PlanPrompt.NothingToPlan -> actions.onRerunSetup()
                }
            },
            modifier = Modifier.fillMaxWidth(),
            minHeight = LargeControlHeight,
        )
    }
}

private val EmptySession = List(3) { TraceExercise("", 3, 0) }
