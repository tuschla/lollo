package app.milestone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.import_view
import app.milestone.resources.log_run_saved
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The app's root: decides the window's [WindowLayout] once and hands it down. */
@Composable
internal fun CoachScaffold(session: CoachSession) {
    CompositionLocalProvider(
        LocalWindowLayout provides rememberWindowLayout(),
        LocalRestRunning provides RestAlarm.running,
    ) { CoachScaffoldBody(session) }
}

/**
 * Where the destinations' screen is: its tab and the Log bottom sheet. [sheetOpen]
 * drives whether the ModalBottomSheet is composed; [sheetMode] is which content it
 * shows (the chooser, or one editor). Every field is rememberSaveable
 * ([rememberScaffoldNav]), so a rotation mid-entry keeps the sheet open on the same
 * editor, and hoisted above the full-screen setup and tracker, which can hand over to
 * an editor ("Log run by hand").
 */
@Stable
private class ScaffoldNav(
    selected: MutableState<Dest>,
    sheetOpen: MutableState<Boolean>,
    sheetMode: MutableState<LogMode>,
    sheetStart: MutableState<LogMode>,
    sheetPlanExercise: MutableState<String?>,
    sheetPlanDay: MutableState<Long?>,
    sheetOpens: MutableState<Int>,
) {
    var selected by selected
    var sheetOpen by sheetOpen
    var sheetMode by sheetMode

    /** What the sheet opened on: closing that editor closes the sheet. */
    var sheetStart by sheetStart
        private set

    /** Which coach-prescribed exercise the Set editor should prefill from, or null for a
     *  blank entry. A KEY (not the object): re-resolved against the live model each
     *  recomposition, so it survives rotation without a custom Saver and can't pin a
     *  stale prescription. */
    var sheetPlanExercise by sheetPlanExercise

    /** The plan DAY a past-session Log/Track targets: drives the editor's seed stamp and
     *  the missed-day prescription lookup. null = today's flow. */
    var sheetPlanDay by sheetPlanDay

    /** Keys the sheet's content: an editor reads its prefill once, when it is composed. */
    var sheetOpens by sheetOpens
        private set

    fun resetSheet() {
        sheetPlanExercise = null
        sheetPlanDay = null
    }

    fun openSheet(mode: LogMode, exercise: String? = null, day: Long? = null) =
        moveTo(asOpenNav(showTracker = false).copy(sheetOpen = true, sheetMode = mode, sheetPlanExercise = exercise, sheetPlanDay = day, sheetOpens = sheetOpens + 1))

    fun asOpenNav(showTracker: Boolean) =
        OpenNav(showTracker, selected, sheetOpen, sheetMode, sheetPlanExercise, sheetPlanDay, sheetOpens)

    fun moveTo(next: OpenNav) {
        if (next.sheetOpens != sheetOpens) sheetStart = next.sheetMode
        selected = next.selected
        sheetMode = next.sheetMode
        sheetPlanExercise = next.sheetPlanExercise
        sheetPlanDay = next.sheetPlanDay
        sheetOpens = next.sheetOpens
        sheetOpen = next.sheetOpen
    }
}

@Composable
private fun rememberScaffoldNav(): ScaffoldNav {
    val selected = rememberSaveable(stateSaver = DestSaver) { mutableStateOf(Dest.Today) }
    val sheetOpen = rememberSaveable { mutableStateOf(false) }
    val sheetMode = rememberSaveable { mutableStateOf(LogMode.Chooser) }
    val sheetStart = rememberSaveable { mutableStateOf(LogMode.Chooser) }
    val sheetPlanExercise = rememberSaveable { mutableStateOf<String?>(null) }
    val sheetPlanDay = rememberSaveable { mutableStateOf<Long?>(null) }
    val sheetOpens = rememberSaveable { mutableStateOf(0) }
    return remember { ScaffoldNav(selected, sheetOpen, sheetMode, sheetStart, sheetPlanExercise, sheetPlanDay, sheetOpens) }
}

/** The saved state of a screen another full screen can stand in for ([KeptScreen]):
 *  [registry] while the screen shows, the [values] it left with otherwise. */
private class KeptState(var values: Map<String, List<Any?>>) {
    var registry: SaveableStateRegistry? = null

    companion object {
        val Saver = Saver<KeptState, Map<String, List<Any?>>>(
            save = { it.registry?.performSave() ?: it.values },
            restore = { KeptState(it) },
        )
    }
}

@Composable
private fun rememberKeptState(): KeptState = rememberSaveable(saver = KeptState.Saver) { KeptState(emptyMap()) }

/**
 * [content] with every `rememberSaveable` in it kept in [state] while it is not shown.
 * Not a `SaveableStateHolder`: the map that one hands the Activity to save changes when
 * the closing Activity takes the screen down, sheets first, so a rotation would lose
 * what is typed in a sheet.
 */
@Composable
private fun KeptScreen(state: KeptState, content: @Composable () -> Unit) {
    val parent = LocalSaveableStateRegistry.current
    val registry = remember(state) { SaveableStateRegistry(state.values) { parent?.canBeSaved(it) ?: true } }
    CompositionLocalProvider(LocalSaveableStateRegistry provides registry, content = content)
    // After the content, so it leaves first, while the content's values are still there.
    DisposableEffect(state, registry) {
        state.registry = registry
        onDispose {
            state.values = registry.performSave()
            state.registry = null
        }
    }
}

@Composable
private fun CoachScaffoldBody(session: CoachSession) {
    val nav = rememberScaffoldNav()
    // The destinations' screen keeps its state while the setup or the tracker stands in
    // for it, so a request that opens the tracker leaves a half-filled editor intact.
    val covered = session.showSetup || session.showTracker
    val destinations = rememberKeptState()
    val isCovered = { session.showSetup || session.showTracker }
    val unsaved = rememberSaveable(saver = UnsavedInput.saver(isCovered)) { UnsavedInput(covered = isCovered) }
    val trackerUnsaved = remember { UnsavedInput() }
    // A Profile Focus switch that needs the new side's answers opens the setup at
    // those questions (null = a plain re-run or first run).
    var setupSwitchTo by rememberSaveable { mutableStateOf<Modality?>(null) }
    // The day whose finish screen shows. It comes up under the Log sheet, which then slides
    // off it, and stands in for the destinations once that has closed.
    var finishDay by rememberSaveable { mutableStateOf<Long?>(null) }
    // A run "View" action (import confirmation) asks History to open that run:
    // switch tabs while it is pending; History opens the sheet and consumes it.
    // An editor with unsaved input is finished first.
    val historyFocus by HistoryFocus.pending.collectAsState()
    LaunchedEffect(historyFocus, unsaved.present) {
        if (historyFocus != null && !unsaved.present) {
            finishDay = null
            nav.selected = Dest.History
        }
    }

    // Today's scroll position, hoisted so finishing a session, or coming back from the
    // setup or the tracker, returns Today to its top.
    val todayListState = rememberLazyListState()
    LaunchedEffect(covered) { if (covered) todayListState.requestScrollToItem(0) }

    // Crash-recovery consent, ahead of the full-screen returns below so neither
    // the setup nor a tracker restored after process death can hide it.
    ResumeRunDialog(session)

    // An open intent (widget, Quick Settings tile, Live Update tap) asks for a
    // destination: apply it once and clear it. While the guided setup shows, the
    // setup stays and the request waits for it to be completed or skipped;
    // [routeOpen] keeps unsaved input and a tracker that holds a service.
    val openDest by session.openRequest.collectAsState()
    LaunchedEffect(openDest, session.showSetup) {
        val dest = openDest ?: return@LaunchedEffect
        if (session.showSetup) return@LaunchedEffect
        session.openRequest.value = null
        val next = routeOpen(
            dest,
            nav.asOpenNav(session.showTracker),
            session.model,
            unsavedInput = unsaved.present,
            trackerPinned = trackerUnsaved.present ||
                (!RunSession.tracking.value && (RunSession.armed.value || RunSession.locating.value)),
        )
        session.showTracker = next.showTracker
        finishDay = null
        nav.moveTo(next)
    }

    if (session.showSetup) {
        // Guided setup replaces the whole scaffold on first run. Completing it
        // writes ONE SetProfile (same wire as the full editor); skipping leaves the
        // profile empty and drops into the normal empty Today. Either way the
        // onboarding flag is set so it never re-prompts.
        // GuidedSetup is a full-screen replacement (outside the Scaffold that
        // owns the system-bar insets), so under edge-to-edge its header would sit
        // under the status bar and, in landscape, its edge under the camera
        // cutout. The insets belong on the full-screen container, which lives
        // here at the call site, not inside GuidedSetup's own content.
        Box(Modifier.fillMaxSize().background(BgTop).statusBarsPadding().navigationBarsPadding().displayCutoutPadding()) {
            // A re-run (setupInitial != null) must NOT touch the onboarding pref:
            // it's a returning user reviewing their answers, not first-run onboarding.
            val firstRun = session.setupInitial == null
            GuidedSetup(
                initial = session.setupInitial,
                switchTo = setupSwitchTo,
                calisLadders = session.model.calisthenics_ladders,
                onComplete = { draft, rungs ->
                    val today = session.model.today()
                    EventDispatcher.send(draft.effectiveFrom(today))
                    // Calisthenics self-placement: each answered ladder starts at
                    // its rung (after the profile, before the plan is generated).
                    rungs.forEach(EventDispatcher::send)
                    // Zero-tap after setup: now that a profile exists, generate the
                    // plan immediately so the user lands on Today's prescription in
                    // THIS session (not only after a relaunch). The core preserves
                    // this anchor on later boots.
                    EventDispatcher.send(Event.GeneratePlan(today))
                    if (firstRun) session.markOnboardingDone()
                    session.showSetup = false
                    session.setupInitial = null
                    setupSwitchTo = null
                },
                onSkip = {
                    if (firstRun) session.markOnboardingDone()
                    session.showSetup = false
                    session.setupInitial = null
                    setupSwitchTo = null
                },
            )
        }
        return
    }

    if (session.showTracker) {
        // The tracking screen replaces this whole scaffold, so it receives the
        // live model and re-pins the SafetyBanner itself (chrome §5: the banner is
        // on EVERY screen, never scrollable or dismissable). onEvent keeps the
        // banner's undo/Add-details paths live during a run.
        val runSavedText = stringResource(Res.string.log_run_saved)
        val viewLabel = stringResource(Res.string.import_view)
        CompositionLocalProvider(LocalUnsavedInput provides trackerUnsaved) {
            RunTrackingScreen(
                model = session.model,
                onEvent = EventDispatcher::send,
                onFinish = {
                    // The run save routes through EventDispatcher.exclusive,
                    // so the consumer already published the saved model in queue order and
                    // the model collector re-seeds session.model. Nothing to publish here.
                    session.showTracker = false
                },
                onSaved = { entryId, observedAt ->
                    val open = { HistoryFocus.request(entryId, observedAt) }
                    if (unsaved.present) {
                        // The half-filled editor under the tracker comes back first.
                        UiMessages.post(UiMessage(runSavedText, actionLabel = viewLabel, onAction = open))
                    } else {
                        // History looks the run up in the model it is shown with.
                        EventDispatcher.model.value?.let { session.model = it }
                        nav.selected = Dest.History
                        open()
                    }
                    session.showTracker = false
                },
                onLogRunManually = {
                    session.showTracker = false
                    // A half-filled editor under the tracker comes back instead.
                    if (!unsaved.present) nav.openSheet(LogMode.Run)
                },
            )
        }
        return
    }

    val ctx = currentPlatformContext()
    val setupStore = remember(ctx) { ctx.setupStore() }
    val scope = rememberCoroutineScope()
    val finish = finishDay?.let { day -> finishSummary(session.model).takeIf { day == session.model.today() } }
    finishDay?.let { day ->
        LaunchedEffect(day, finish?.complete) {
            // A hold, a deleted set or the next day leaves nothing to show.
            if (finish == null) finishDay = null else markFinishShown(setupStore, day, finish.complete)
        }
    }

    Box {
        if (finish == null || nav.sheetOpen) KeptScreen(destinations) {
            CompositionLocalProvider(LocalUnsavedInput provides unsaved) {
                DestinationsScaffold(
                    session,
                    nav,
                    todayListState,
                    onFinish = { closeSheet ->
                        scope.launch {
                            // The set logger moves on before the core has the last set: its turn
                            // comes after every set sent so far.
                            EventDispatcher.exclusive { null }
                            EventDispatcher.model.value?.let { model ->
                                session.model = model
                                finishSummary(model)
                                    ?.takeIf { !finishShown(setupStore, model.today(), it.complete) }
                                    ?.let { finishDay = model.today() }
                            }
                            closeSheet()
                        }
                    },
                    // Re-run guided setup (Profile's row, Today's "nothing to plan" card): seed
                    // the wizard from the current profile (or SEED when none) and open it
                    // pre-filled; a Focus switch opens it at the new side's questions. A re-run
                    // leaves the onboarding pref untouched (handled at the call site).
                    rerunSetup = { switchTo ->
                        session.setupInitial = session.model.profile?.let { Event.SetProfile.from(it) } ?: Event.SetProfile.SEED
                        setupSwitchTo = switchTo
                        session.showSetup = true
                    },
                )
            }
        }
        if (finish != null) {
            FinishScreen(
                finish,
                session.model,
                onReviewSets = {
                    val day = session.model.today()
                    finishDay = null
                    nav.selected = Dest.History
                    HistoryFocus.requestLiftDay(day)
                },
                onClose = { finishDay = null },
            )
        }
    }
}

/** The three destinations under their chrome, with the Log sheet and the app-wide
 *  legend and glossary sheets over them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DestinationsScaffold(
    session: CoachSession,
    nav: ScaffoldNav,
    todayListState: LazyListState,
    // "Finish session" or "Done for now" in the Log sheet, which the call closes when it is
    // ready.
    onFinish: (closeSheet: () -> Unit) -> Unit,
    rerunSetup: (Modality?) -> Unit,
) {
    val ctx = currentPlatformContext()
    val liveTracking by RunSession.tracking.collectAsState()
    val trackRun = { session.showTracker = true }

    // Clear all data, gated behind a confirm dialog (Profile's Danger zone opens
    // it). The banner's own confirms live in SafetyBannerHost.
    var confirmClearAll by rememberSaveable { mutableStateOf(false) }
    // The Profile row a banner action ("Check age", "Review health answers")
    // opens: Profile scrolls to and expands it, then clears this.
    var profileFocus by rememberSaveable { mutableStateOf<ProfileRowId?>(null) }
    // Profile's "Your plan answers" fold, kept here so leaving the tab and coming
    // back finds it as the user left it.
    var planAnswersOpen by rememberSaveable { mutableStateOf(false) }
    // "How evidence grading works" legend sheet, opened from the "?" on grade
    // badges. Static copy; no coaching logic.
    var showLegend by rememberSaveable { mutableStateOf(false) }
    // Glossary bottom-sheet: the term key to open it scrolled to, or null
    // when closed. Opened from tappable term chips app-wide. Static UI copy;
    // definitions of jargon, NOT KB training claims.
    var glossaryTerm by rememberSaveable { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()

    // The Log button, on every destination. Reopening always resets to the chooser
    // so the sheet never reappears mid-editor.
    val openLog: () -> Unit = { nav.openSheet(LogMode.Chooser) }

    // The bottom bar's measured height: the top chrome keeps the app bar off it.
    var bottomBarPx by remember { mutableIntStateOf(0) }
    // The floating bar's own measured height, kept while the rail replaces it, so
    // the rail decision below is judged against the bar it would bring back.
    var navBarPx by remember { mutableIntStateOf(0) }
    // The chrome gives way to the pinned safety banner, never the reverse: when the
    // banner leaves too little room above the floating bar (a portrait phone at a
    // large font under a hold), a side rail carries the destinations and Log,
    // beside the banner instead of under it. A wide or a short window always takes
    // the rail (visual-design-system §5 "Adaptive layout").
    var bannerRail by remember { mutableStateOf(false) }
    val windowLayout = LocalWindowLayout.current
    val navRail = bannerRail || windowLayout.navRail
    val contentRoomPx = with(LocalDensity.current) { ContentRoomUnderBanner.roundToPx() }
    Row(Modifier.fillMaxSize().background(BgTop)) {
        if (navRail) {
            MilestoneNavRail(
                nav.selected,
                onSelect = { nav.selected = it },
                onLog = openLog,
                showBrand = windowLayout.shortHeight,
            )
        }
        Scaffold(
            // Beside the rail the scaffold no longer touches the start edge: the
            // rail took the start inset (a landscape camera cutout, a side
            // navigation bar), so the content does not pad for it a second time.
            modifier = Modifier.weight(1f).then(
                if (navRail) Modifier.consumeWindowInsets(NavigationRailDefaults.windowInsets.only(WindowInsetsSides.Start)) else Modifier,
            ),
            containerColor = BgTop,
            // M3 lays the snackbar above the whole bottom bar: the run chip and the
            // floating bar with its Log button.
            snackbarHost = { UiMessageHost() },
            topBar = {
                // Chrome §5 stacking order: status bar → SAFETY BANNER → app bar.
                // The DO-NOT-TRAIN banner is the topmost element below the status
                // bar on EVERY destination: it renders ABOVE the brand app bar,
                // never scrolls, never dismisses (HARD RULE 3 / INVARIANT 3). The
                // under-18 plan pause is no training stop: it is Today's first card
                // (YouthHoldCard), below the app bar, and the host renders nothing.
                TopChrome(
                    bottomBarPx = bottomBarPx,
                    navBarPx = navBarPx,
                    contentRoomPx = contentRoomPx,
                    onNeedsRail = { if (bannerRail != it) bannerRail = it },
                    banner = {
                        SafetyBannerHost(
                            session.model,
                            onEvent = EventDispatcher::send,
                            modifier = Modifier
                                .padding(horizontal = Space.Screen.dp)
                                .padding(top = Space.Md.dp),
                            onAddDetails = { nav.openSheet(LogMode.Readiness) },
                            onOpenProfile = { row -> profileFocus = row; nav.selected = Dest.Profile },
                        )
                    },
                    // Brand lockup IS the title on destinations (chrome §2): no
                    // secondary title string anywhere in content. No overflow menu:
                    // "Clear all data" lives only in Profile's Danger zone, since a
                    // destructive action a tap away on every screen is too easy to hit.
                    // A short window gives the bar's height to the content; the
                    // route mark tops the rail instead.
                    // Today carries its date there, and no other destination needs one.
                    appBar = {
                        if (!windowLayout.shortHeight) {
                            BrandTopBar(if (nav.selected == Dest.Today) planDateLabel(session.model.today()) else null)
                        }
                    },
                )
            },
            bottomBar = {
                Column(Modifier.onSizeChanged { bottomBarPx = it.height }) {
                    // Run-in-progress chip pinned just above the nav bar (chrome §4),
                    // below content, never above the safety banner (which is topmost).
                    if (liveTracking && !session.showTracker) {
                        RunInProgressChip { session.showTracker = true }
                    }
                    // The bar and its Log button; with the rail, Log is the rail's
                    // header instead.
                    if (!navRail) {
                        FloatingNavBar(
                            nav.selected,
                            onSelect = { nav.selected = it },
                            onLog = openLog,
                            modifier = Modifier.onSizeChanged { navBarPx = it.height },
                        )
                    }
                }
            },
        ) { pad ->
            ClearAllDataDialog(
                visible = confirmClearAll,
                onDismiss = { confirmClearAll = false },
                onClear = {
                    // Every logged family + derived coaching output; the profile
                    // (training configuration) stays. ONE batch: a single core turn with
                    // one view decode and one published model, never a run of partial
                    // models. The logged ClearPlan keeps the plan removed on the next
                    // boot.
                    EventDispatcher.sendAll(
                        listOf(
                            Event.ClearSets, Event.ClearRuns, Event.ClearReadiness,
                            Event.ClearCheckins, Event.ClearReview, Event.ClearWeeklyCheckin, Event.ClearRacePrediction,
                            Event.ClearHypertrophyPlan, Event.ClearProtein, Event.ClearHrZones,
                            Event.ClearPlan, Event.ClearActivities,
                        ),
                    )
                },
            )
            // The floating bar floats over the destination's bottom edge (the content
            // shows under and around it); each list ends with the bar's height as
            // padding ([LocalBottomChromeInset]). Beside the rail the destination ends
            // above the bottom chrome (the run chip) as before.
            val layoutDirection = LocalLayoutDirection.current
            val contentPad = if (navRail) {
                pad
            } else {
                PaddingValues(
                    start = pad.calculateStartPadding(layoutDirection),
                    top = pad.calculateTopPadding(),
                    end = pad.calculateEndPadding(layoutDirection),
                )
            }
            CompositionLocalProvider(
                LocalEvidenceLegend provides { showLegend = true },
                LocalGlossary provides { term -> glossaryTerm = term },
                LocalBottomChromeInset provides if (navRail) 0.dp else pad.calculateBottomPadding(),
            ) {
                // Destinations are pure projections of the one hoisted `model`.
                Box(Modifier.fillMaxSize().padding(contentPad)) {
                    when (nav.selected) {
                        Dest.Today -> {
                            TodayDestination(
                                model = session.model,
                                listState = todayListState,
                                actions = TodayActions(
                                    onEvent = EventDispatcher::send,
                                    onOpenProfile = { row -> profileFocus = row; nav.selected = Dest.Profile },
                                    onStartSetup = {
                                        // First-run entry point (no seed): keep the onboarding
                                        // pref semantics at the call site above.
                                        session.setupInitial = null
                                        session.showSetup = true
                                    },
                                    onRerunSetup = { rerunSetup(null) },
                                    onLogPlanItem = { nav.openSheet(LogMode.Set, exercise = it.exercise) },
                                    onLogPastItem = { item, day -> nav.openSheet(LogMode.Set, exercise = item.exercise, day = day) },
                                    onLogPastRun = { day -> nav.openSheet(LogMode.Run, day = day) },
                                    onTrackRun = trackRun,
                                    onOpenExercise = { key -> nav.selected = Dest.History; HistoryFocus.requestExercise(key) },
                                    onOpenSheet = { mode -> nav.openSheet(mode) },
                                ),
                            )
                        }
                        Dest.History -> HistoryDestination(
                            model = session.model,
                            onEvent = EventDispatcher::send,
                            onTrackRun = trackRun,
                            onLogSet = { nav.openSheet(LogMode.Set) },
                            logSheetOpen = nav.sheetOpen,
                        )
                        Dest.Profile -> ProfileDestination(
                            ctx = ctx,
                            model = session.model,
                            onEvent = EventDispatcher::send,
                            onClearAll = { confirmClearAll = true },
                            onRerunSetup = rerunSetup,
                            focusRow = profileFocus,
                            onFocusHandled = { profileFocus = null },
                            planAnswersOpen = planAnswersOpen,
                            onPlanAnswersOpenChange = { planAnswersOpen = it },
                        )
                    }
                }

                // Re-resolve the tapped plan item against the LIVE model each recomposition
                // (by key, not object): a stale key (plan cleared) or a day under a training
                // hold (its row carries no items) resolves to null and the editor opens
                // blank, no error path. Mirrors History's resolveHistoryEntry.
                val planPrefill = nav.sheetPlanExercise?.let { key ->
                    // The day's own row keeps its items after they complete (the hero moves
                    // on once the whole day is done), so the loop editor still sees the item
                    // it is logging and can show "Exercise complete". Prefer an open item
                    // with this name; fall back to the finished one.
                    val day = nav.sheetPlanDay ?: session.model.today()
                    val items = session.model.week_plan.firstOrNull { it.epoch_day == day }?.items.orEmpty()
                    items.firstOrNull { it.exercise == key && !it.done } ?: items.firstOrNull { it.exercise == key }
                }
                val planObservedAt = nav.sheetPlanDay?.takeIf { it != session.model.today() }?.let(::planDayObservedAt)

                if (nav.sheetOpen) {
                    val closed = {
                        nav.resetSheet()
                        nav.sheetOpen = false
                    }
                    EditorSheet(onClosed = closed) { close ->
                        val dismissSheet: () -> Unit = { nav.resetSheet(); close() }
                        key(nav.sheetOpens) {
                            LogSheetContent(
                                mode = nav.sheetMode,
                                model = session.model,
                                onMode = {
                                    if (it == LogMode.Chooser && nav.sheetStart != LogMode.Chooser) {
                                        // The editor was opened directly, not from the chooser.
                                        dismissSheet()
                                    } else {
                                        if (it == LogMode.Chooser) nav.resetSheet()
                                        nav.sheetMode = it
                                    }
                                },
                                onEvent = EventDispatcher::send,
                                onTrackRun = {
                                    // The tracker takes the sheet down before its close has run.
                                    nav.sheetOpen = false
                                    trackRun()
                                },
                                onDismiss = dismissSheet,
                                planPrefill = planPrefill,
                                onPlanPrefill = { nav.sheetPlanExercise = it },
                                planObservedAt = planObservedAt,
                                // Finishing a session shows its finish screen, and returns
                                // Today to its top, where its done state is: on Today with a scroll, under another
                                // destination (the sheet opened there) for its next visit.
                                onFinishSession = {
                                    onFinish(dismissSheet)
                                    if (nav.selected == Dest.Today) {
                                        scope.launch { todayListState.animateScrollToItem(0) }
                                    } else {
                                        todayListState.requestScrollToItem(0)
                                    }
                                },
                            )
                        }
                    }
                }
                if (showLegend) {
                    AppSheet(onDismiss = { showLegend = false }) {
                        EvidenceLegendSheet(session.model.grade_definitions)
                    }
                }
                glossaryTerm?.let { term ->
                    AppSheet(onDismiss = { glossaryTerm = null }) { GlossarySheet(term) }
                }
            }
        }
    }
}

/** The least height the safety banner must leave the destination above the
 *  floating bar before the side rail takes the destinations: one 48dp row and its
 *  24dp gutter, so the screen still shows a row of its content. */
private val ContentRoomUnderBanner = 72.dp

/**
 * The destinations' top chrome under the status bar: the safety [banner], then
 * the [appBar] (the wordmark). The banner always shows whole and is never folded
 * or overlapped (INVARIANT 3; its own Layout in SafetyBanner.kt caps only its
 * extras). The app bar is brand chrome only, so when the banner leaves it no room
 * above the bottom bar ([bottomBarPx], the Scaffold places the two from opposite
 * edges) it is left out instead of being laid over the navigation labels.
 * [onNeedsRail] reports whether a banner leaves less than [contentRoomPx] between
 * it and the floating bar ([navBarPx]): the bar would then all but meet the banner
 * (a portrait phone at a large font under a hold), so the host swaps it for a side
 * rail.
 */
@Composable
private fun TopChrome(
    bottomBarPx: Int,
    navBarPx: Int,
    contentRoomPx: Int,
    onNeedsRail: (Boolean) -> Unit,
    banner: @Composable () -> Unit,
    appBar: @Composable () -> Unit,
) {
    Layout(listOf(banner, appBar), Modifier.background(BgTop).statusBarsPadding()) { (bannerSlot, appBarSlot), c ->
        val loose = c.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val banners = bannerSlot.map { it.measure(loose) }
        val bars = appBarSlot.map { it.measure(loose) }
        val bannerHeight = banners.sumOf { it.height }
        val barHeight = bars.sumOf { it.height }
        onNeedsRail(bannerHeight > 0 && c.hasBoundedHeight && c.maxHeight - bannerHeight - navBarPx < contentRoomPx)
        val showBar = !c.hasBoundedHeight || bannerHeight + barHeight <= c.maxHeight - bottomBarPx
        val width = if (c.hasBoundedWidth) c.maxWidth else (banners + bars).maxOfOrNull { it.width } ?: 0
        layout(width, bannerHeight + if (showBar) barHeight else 0) {
            var y = 0
            for (p in if (showBar) banners + bars else banners) {
                p.placeRelative(0, y)
                y += p.height
            }
        }
    }
}

/** Decode-safe saver for the selected bottom-nav tab: stores the enum NAME and
 *  falls back to Today when the saved name no longer exists (e.g. "Coach"
 *  from a build before the Today+Coach merge). The default saver Java-serializes
 *  the enum, and a removed constant would throw inside readObject. */
private val DestSaver = androidx.compose.runtime.saveable.Saver<Dest, String>(
    save = { it.name },
    restore = { name -> Dest.entries.firstOrNull { it.name == name } ?: Dest.Today },
)

