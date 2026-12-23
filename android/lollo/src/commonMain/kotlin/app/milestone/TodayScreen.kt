package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.log_undo
import app.milestone.resources.main_moved_to
import app.milestone.resources.main_remove_plan
import app.milestone.resources.main_remove_plan_message
import app.milestone.resources.main_remove_plan_title
import org.jetbrains.compose.resources.stringResource

/** Where Today's actions lead outside the screen. */
internal class TodayActions(
    val onEvent: (Event) -> Unit,
    val onStartSetup: () -> Unit,
    // Re-runs guided setup seeded from the profile (a profile with nothing to plan).
    val onRerunSetup: () -> Unit,
    // Opens Profile at a row (the way to fix a plan that can't be built).
    val onOpenProfile: (ProfileRowId) -> Unit,
    // Opens the Log sheet on one editor (today's check-in, the session review).
    val onOpenSheet: (LogMode) -> Unit,
    val onLogPlanItem: (PrescriptionView) -> Unit,
    val onLogPastItem: (PrescriptionView, Long) -> Unit,
    val onLogPastRun: (Long) -> Unit,
    val onTrackRun: () -> Unit,
    // Opens the page of a lift in History, by its match key.
    val onOpenExercise: (key: String) -> Unit,
)

/** What Today's cards share: the model, the ways out of the screen, and the state that
 *  outlives a card scrolled away or moved ([TodayCardView]). */
internal class TodayScope(
    val model: ViewModel,
    val actions: TodayActions,
    /** The area an active pain report names: an exercise it stopped reads
     *  "Stopped · <area>" in the session and in the week alike. */
    val painArea: String?,
    val onMove: (from: Long, to: Long) -> Unit,
    val onRemovePlan: () -> Unit,
    val onResolve: (ReadinessSignal) -> Unit,
    val onRemovePain: () -> Unit,
    /** The day open under the week's line (-1 = none). */
    val openDay: Long,
    val onOpenDay: (Long) -> Unit,
) {
    val today: Long = model.today()
    val weightUnit: WeightUnit = model.weightUnit()
}

/**
 * Today: the cards [todayCards] lists, in its order. While training is blocked the
 * pinned banner carries the call. On a wide window the week stands in a second column
 * (visual-design-system §5 "Adaptive layout").
 */
@Composable
internal fun TodayDestination(
    model: ViewModel,
    listState: LazyListState,
    actions: TodayActions,
) {
    val res = currentResources()
    var confirmRemovePlan by rememberSaveable { mutableStateOf(false) }
    var resolveSignal by rememberSaveable { mutableStateOf<ReadinessSignal?>(null) }
    var removePain by rememberSaveable { mutableStateOf(false) }
    var openDay by rememberSaveable { mutableStateOf(-1L) }
    val scope = TodayScope(
        model = model,
        actions = actions,
        painArea = painAreaLabel(model.active_pain?.area),
        onMove = { from, to ->
            actions.onEvent(Event.MoveSession(from, to))
            openDay = to
            UiMessages.post(
                UiMessage(
                    res.getString(Res.string.main_moved_to, planDateLabel(to)),
                    actionLabel = res.getString(Res.string.log_undo),
                    onAction = { actions.onEvent(Event.MoveSession(to, from)) },
                ),
            )
        },
        onRemovePlan = { confirmRemovePlan = true },
        onResolve = { resolveSignal = it },
        onRemovePain = { removePain = true },
        openDay = openDay,
        onOpenDay = { openDay = it },
    )
    val layout = LocalWindowLayout.current
    val shortWindow = isShortWindow()
    val trend = remember(model.lifts, model.next_session, model.week_plan) { e1rmTrend(model) }
    val cards = remember(model, trend, shortWindow) { todayCards(model, trend, shortWindow) }

    // A card fades in where it appears and slides where it moves; one that goes is gone.
    val placement = Motion.spec<IntOffset>(Motion.Medium)
    val fadeIn = Motion.spec<Float>(Motion.Medium)
    fun LazyListScope.cards(shown: List<TodayCard>) = items(shown, key = { it.key }) { card ->
        Box(Modifier.animateItem(fadeInSpec = fadeIn, placementSpec = placement, fadeOutSpec = null)) { TodayCardView(card, scope) }
    }
    // The floating bar (with Log) lies over the list's foot: the last row scrolls
    // clear of it. Beside the rail the inset is 0.
    val bottom = Space.Lg.dp + LocalBottomChromeInset.current
    val spacing = Arrangement.spacedBy(Space.Screen.dp)
    val (session, week) = cards.partition { it.pane == TodayPane.Session }
    if (layout.twoPane && week.isNotEmpty()) {
        TwoPaneRow(
            first = {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxSize().testTag("today-session-pane"),
                    contentPadding = PaddingValues(start = Space.Screen.dp, end = Space.Md.dp, top = Space.Md.dp, bottom = bottom),
                    verticalArrangement = spacing,
                ) { cards(session) }
            },
            second = {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxSize().testTag("today-week-pane"),
                    contentPadding = PaddingValues(start = Space.Md.dp, end = Space.Screen.dp, top = Space.Md.dp, bottom = bottom),
                    verticalArrangement = spacing,
                ) { cards(week) }
            },
        )
    } else {
        ReadableWidth { gutter ->
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = gutter, end = gutter, top = Space.Md.dp, bottom = bottom),
                verticalArrangement = spacing,
            ) { cards(cards) }
        }
    }

    if (confirmRemovePlan) ClearConfirmDialog(
        title = stringResource(Res.string.main_remove_plan_title),
        message = stringResource(Res.string.main_remove_plan_message),
        confirmLabel = stringResource(Res.string.main_remove_plan),
        onDismiss = { confirmRemovePlan = false },
        onClear = { actions.onEvent(Event.ClearPlan) },
    )
    HoldResolveDialog(
        resolution = resolveSignal?.let { sig -> model.hold_resolutions.firstOrNull { it.signal == sig } },
        model = model,
        onDismiss = { resolveSignal = null },
        onEvent = actions.onEvent,
    )
    RemoveReportDialog(
        signal = if (removePain) ReadinessSignal.Pain else null,
        onDismiss = { removePain = false },
        onEvent = actions.onEvent,
        model = model,
    )
}

/** Below this height (dp) a note of its own above the session would push the session's
 *  button under the floating bar. */
private const val ShortWindowDp = 740

@Composable
private fun isShortWindow(): Boolean {
    val height = LocalWindowInfo.current.containerSize.height
    return with(LocalDensity.current) { height.toDp() } < ShortWindowDp.dp
}

@Composable
private fun TodayCardView(card: TodayCard, scope: TodayScope) {
    when (card) {
        TodayCard.YouthHold -> YouthHoldCard(scope.model, scope.actions.onOpenProfile)
        is TodayCard.Hold -> HoldCard(card.evidence)
        TodayCard.StillWorks -> StillWorksNote()
        is TodayCard.YouthActivity -> YouthWeek(card.view, scope)
        is TodayCard.Headline -> HeadlineCard(card, scope)
        is TodayCard.SafetyCall -> SafetyCallCard(card, scope)
        is TodayCard.Resolution -> HoldResolutionCard(card, scope)
        is TodayCard.PainReport -> PainReportCard(card, scope)
        is TodayCard.SessionHead -> SessionHead(card, scope)
        is TodayCard.SessionItems -> SessionItemsCard(card, scope)
        is TodayCard.RestHead -> RestHead(card)
        is TodayCard.DoneHead -> DoneHead(card, scope)
        is TodayCard.DoneItems -> DoneItemsCard(card, scope)
        is TodayCard.NextSession -> NextSessionCard(card, scope)
        is TodayCard.NoPlan -> NoPlanCard(card.prompt, scope)
        is TodayCard.Coaching -> CoachingCard(card, scope)
        is TodayCard.Notes -> NotesFold(card, scope) { TodayCardView(it, scope) }
        is TodayCard.Feedback -> FeedbackCard(card.view, card.winAdvice)
        is TodayCard.EngineNote -> EngineNoteCard(card.row)
        TodayCard.Readiness -> ReadinessStrip(scope)
        TodayCard.Week -> WeekSection(scope)
        TodayCard.EmptyHint -> EmptyHint()
        is TodayCard.Progress -> E1rmTrendCard(card.trend, scope.weightUnit) { scope.actions.onOpenExercise(card.trend.key) }
    }
}
