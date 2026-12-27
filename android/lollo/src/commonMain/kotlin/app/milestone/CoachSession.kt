package app.milestone

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.milestone.resources.Res
import app.milestone.resources.main_data_unreadable
import app.milestone.resources.main_discard
import app.milestone.resources.main_old_run_first_message
import app.milestone.resources.main_old_run_later
import app.milestone.resources.main_old_run_message
import app.milestone.resources.main_old_run_review
import app.milestone.resources.main_old_run_title
import app.milestone.resources.main_restored_entries
import app.milestone.resources.main_resume_run_message
import app.milestone.resources.main_resume_run_title
import app.milestone.resources.main_save_failed
import app.milestone.resources.track_action_resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.nullable
import org.jetbrains.compose.resources.stringResource

/**
 * Boot + session state for the Coach screen: a state holder
 * ([rememberCoachSession]) for [CoachScaffold]. Every field delegates to the
 * MutableState the factory created, so each keeps its remember/rememberSaveable
 * tier (see the factory).
 */
@Stable
internal class CoachSession(
    loadedState: MutableState<Boolean>,
    modelState: MutableState<ViewModel>,
    showSetupState: MutableState<Boolean>,
    setupInitialState: MutableState<Event.SetProfile?>,
    showTrackerState: MutableState<Boolean>,
    val markOnboardingDone: () -> Unit,
    /** A pending [OpenDest] from an open intent or URL; [CoachScaffold] applies and clears it. */
    val openRequest: OpenRequests,
    /** The platform's run recorder. */
    val tracker: RunTracker,
) {
    var loaded by loadedState
    var model by modelState
    var showSetup by showSetupState
    var setupInitial by setupInitialState
    var showTracker by showTrackerState
}

@Composable
internal fun rememberCoachSession(openRequest: OpenRequests): CoachSession {
    val ctx = currentPlatformContext()
    val res = currentResources()
    // Seed from the process-level EventDispatcher.model so a rotation renders the
    // last content instantly; a cold start (flow still null) shows the splash while
    // the boot effect below restores the log off the main thread and hydrates.
    val loadedState = remember { mutableStateOf(EventDispatcher.model.value != null) }
    val modelState = remember { mutableStateOf(EventDispatcher.model.value ?: ViewModel()) }
    // Every post-event model the serial consumer publishes, including those drained
    // while a previous Activity was torn down. `loaded` stays owned by the boot
    // effect, so the UI is gated until the once-per-process setup decision has run.
    LaunchedEffect(Unit) {
        EventDispatcher.model.collect { vm -> if (vm != null) modelState.value = vm }
    }

    // Surface core notices (an entry not saved, data that couldn't be read).
    // Collected at composition scope; the process-scoped channel holds a notice
    // that arrives while no Activity is collecting (mid-recreation).
    LaunchedEffect(Unit) {
        EventDispatcher.notices.collect { notice ->
            val text = when (notice) {
                CoreNotice.NotSaved -> Res.string.main_save_failed
                CoreNotice.Unreadable -> Res.string.main_data_unreadable
            }
            UiMessages.post(UiMessage(res.getString(text), long = true))
        }
    }

    // Guided setup: shown once on a true fresh install instead of auto-seeding
    // an opinionated profile. Saveable so it survives rotation mid-setup; also
    // gated by a persisted "onboarding_done" flag so a skip doesn't re-prompt
    // on the next launch (first-run only, per the plan).
    val showSetupState = rememberSaveable { mutableStateOf(false) }
    // When non-null the guided setup opens PRE-FILLED from this draft (the Profile
    // "Re-run guided setup" row seeds it from the current profile). null = a
    // first-run pass. Drives the onboarding-flag behaviour at the call site: only a
    // first-run pass (null) touches the onboarding pref on complete/skip.
    val setupInitialState = rememberSaveable(stateSaver = jsonSaver(Event.SetProfile.serializer().nullable)) {
        mutableStateOf<Event.SetProfile?>(null)
    }
    val setupStore = remember { ctx.setupStore() }
    val markOnboardingDone = { setupStore.edit { putBoolean(KEY_ONBOARDING_DONE, true) } }

    // rememberSaveable, not remember: a config change (rotation) recreates this
    // Activity, and a plain remember would reset this to false, bouncing the user
    // off the live tracking screen mid-run even though the foreground service keeps
    // recording. The saveable flag keeps them on the map across recreation.
    val showTrackerState = rememberSaveable { mutableStateOf(false) }

    val session = remember {
        CoachSession(
            loadedState = loadedState,
            modelState = modelState,
            showSetupState = showSetupState,
            setupInitialState = setupInitialState,
            showTrackerState = showTrackerState,
            markOnboardingDone = markOnboardingDone,
            openRequest = openRequest,
            tracker = platformRunTracker(),
        )
    }

    // Boot hydration as ONE exclusive turn of the serial consumer ([bootTurn]): no
    // queued event interleaves with restore/SetToday/GeneratePlan. A re-run
    // (rotation) queues after it, skips the probe and the one-time block, and resends
    // SetToday only when the day or offset changed since the last send. A reboot
    // ([AppRuntime.requestReboot], after a data import) runs it again as a fresh
    // process would, from an emptied core.
    val generation by AppRuntime.bootGeneration.collectAsState()
    LaunchedEffect(generation) {
        val reboot = generation > 0 && !AppRuntime.bootHandled
        // A reboot replaces the shown model: the loading state until it hydrates.
        if (reboot) session.loaded = false
        var fresh = false
        val vm = EventDispatcher.exclusive {
            // First touch of the engine on its own thread: Android's loads the native
            // library in its initializer, which must not run on the UI thread.
            val engine = withContext(CoreDispatcher) { AppCore.engine }
            bootTurn(engine, setupStore, ctx.keyValueStore(AppFileNames.SETTINGS_STORE), AppRuntime, restore = {
                if (reboot) engine.resetForReboot()
                engine.restore(ctx.eventLogPath())
            })?.also { fresh = it.fresh }?.view
        }
        // No model: the core is unavailable. Show the error state, dispatch nothing.
        if (vm == null) {
            EventDispatcher.coreUnavailable.value = true
            return@LaunchedEffect
        }
        // The consumer already published vm in queue order.
        session.model = vm
        // Once per process: a re-run must not recompute showSetup (mid-setup answers)
        // or re-offer run recovery.
        if (!AppRuntime.bootHandled) {
            AppRuntime.bootHandled = true
            // A new process restored with the tracker flag set records nothing (the
            // service is NOT_STICKY): leave it so the resume prompt is the way back.
            if (!RunSession.runActive && !RunSession.locating.value) {
                session.showTracker = false
            }
            // A setup the saved state brought back stays: a re-run, or one opened from
            // Today after a first-run skip (no profile yet).
            val restoredSetup = session.showSetup && (session.setupInitial != null || vm.profile == null)
            session.showSetup = restoredSetup || showSetupOnBoot(fresh, vm, setupStore)
            // A data import just restarted the process: confirm what it restored.
            takeRestoredEntries(setupStore)?.let { restored ->
                UiMessages.post(UiMessage(res.getQuantityString(Res.plurals.main_restored_entries, restored, restored)))
            }
            val tracker = session.tracker
            if (!RunSession.tracking.value && RunSession.points.value.isEmpty() && tracker.hasInterruptedRun(ctx)) {
                // Raised from the read itself, and not cancellable: the check is done for
                // the process, so a screen closed while the run is read, or before an IO
                // thread starts reading it (this effect cancelled), must still leave the
                // offer for the next one.
                withContext(Dispatchers.IO + NonCancellable) {
                    val recovered = tracker.recoverInterruptedRun(ctx)
                    when {
                        // Saved, but the app died before the file was deleted. Not offered:
                        // the runner had finished it. The file goes once the log is on disk.
                        savedAlready(recovered, vm) -> if (AppCore.engine.syncLog()) tracker.discardInterruptedRun()
                        holdsRun(recovered) -> ResumeOffer.raise(recovered)
                        else -> tracker.discardInterruptedRun()
                    }
                }
            }
        }
        session.loaded = true
    }

    // Live only once the boot gate has passed, never during the loading spinner.
    if (session.loaded) {
        // An app left alive across local midnight (or a timezone / DST change) keeps
        // the core dating the plan to the last day it was told. Re-send SetToday on
        // every ON_RESUME whose day or offset differs from the last send; never
        // before boot's first send (`lastToday == null`), which owns the fresh-install path.
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val now = todayEpochDay() to utcOffsetSec()
                    val last = AppRuntime.lastToday
                    if (last != null && last != now) {
                        AppRuntime.lastToday = now
                        EventDispatcher.send(Event.SetToday(now.first, now.second))
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }

    return session
}

/**
 * An interrupted run held for an answer. [beforeNewRun]: asked because the user started
 * another run, not by the boot check.
 */
internal class InterruptedRun(val track: RecoveredTrack, val beforeNewRun: Boolean)

/**
 * The interrupted run offered for resume or saving, held for the process until the offer
 * is answered: boot's once-per-process check raises it, and the screen showing it
 * may close first (after an update Android reopens the app's screen just as the
 * user opens it, then closes the first), so any later screen shows it. Only the
 * most recently composed screen does, so two screens that exist at once never
 * both offer it. An offer closed without an answer ([putOff]) leaves the run's file
 * for the next start.
 */
internal object ResumeOffer {
    private class State {
        val pending = MutableStateFlow<InterruptedRun?>(null)
        val putOff = MutableStateFlow<RecoveredTrack?>(null)
        val hosts = mutableStateListOf<Any>()
    }

    private val state by ProcessLocal { State() }

    val pending: StateFlow<InterruptedRun?> get() = state.pending

    internal val hosts: MutableList<Any> get() = state.hosts

    /** The crash-safe file holds an interrupted run the user has not answered for. */
    val unanswered: Boolean get() = state.pending.value != null || state.putOff.value != null

    fun raise(recovered: RecoveredTrack) {
        state.putOff.value = null
        state.pending.value = InterruptedRun(recovered, beforeNewRun = false)
    }

    /** The offered run, for the first answer only; null once answered. */
    fun take(): RecoveredTrack? = state.pending.getAndUpdate { null }?.track

    /** Close the offer without an answer. */
    fun putOff() {
        state.putOff.value = take() ?: return
    }

    /** Whether an interrupted run must be answered for before a new one records into
     *  its file; one put off is offered again. */
    fun askBeforeNewRun(): Boolean {
        state.putOff.getAndUpdate { null }?.let { state.pending.value = InterruptedRun(it, beforeNewRun = true) }
        return state.pending.value != null
    }
}

/**
 * Crash-recovery consent: an interrupted run's sidecar is offered, never silently
 * resumed or deleted. Discard asks once more, then leaves nothing behind. Resume
 * repopulates the track and
 * restarts the recording service, or, without a precise-location grant (revoked
 * while the app was gone), holds the run for the tracker, which asks for the grant
 * and restarts recording once it is given. A run too old to record on ([resumable])
 * opens stopped on its finish screen instead, or waits for the next start. Composed at
 * the very top of [CoachScaffold], ahead of its full-screen setup/tracker returns, so a
 * tracker screen restored after process death can never hide it.
 */
@Composable
internal fun ResumeRunDialog(session: CoachSession) {
    val ctx = currentPlatformContext()
    val tracker = session.tracker
    val token = remember { Any() }
    DisposableEffect(token) {
        ResumeOffer.hosts += token
        onDispose { ResumeOffer.hosts -= token }
    }
    val isTop by remember { derivedStateOf { ResumeOffer.hosts.lastOrNull() === token } }
    val pending by ResumeOffer.pending.collectAsState()
    val offered = pending
    if (offered == null || !isTop) return
    // Read again when the app comes back: an offer left open can outlast the resume window.
    var resumes by remember(offered) { mutableStateOf(resumable(offered.track, AppClock.nowSec())) }
    LifecycleResumeEffect(offered) {
        resumes = resumable(offered.track, AppClock.nowSec())
        onPauseOrDispose {}
    }
    var confirmDiscard by remember(offered) { mutableStateOf(false) }
    // A run started since boot owns the sidecar now (Start truncated the
    // interrupted one): resuming would replace its live track and discarding would
    // delete its crash-recovery file, so both only drop the stale offer.
    if (confirmDiscard) {
        DiscardRunDialog(
            enabled = true,
            onCancel = { confirmDiscard = false },
            onConfirm = {
                if (ResumeOffer.take() != null && !RunSession.runActive) tracker.discardInterruptedRun()
            },
        )
        return
    }
    AppDialog(
        // Leaving a run that can still record on takes a deliberate choice.
        onDismiss = { if (!resumes) ResumeOffer.putOff() },
        title = { Text(stringResource(if (resumes) Res.string.main_resume_run_title else Res.string.main_old_run_title)) },
        text = {
            Text(
                stringResource(
                    when {
                        offered.beforeNewRun -> Res.string.main_old_run_first_message
                        resumes -> Res.string.main_resume_run_message
                        else -> Res.string.main_old_run_message
                    },
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val recovered = ResumeOffer.take() ?: return@TextButton
                if (RunSession.runActive) return@TextButton
                if (!resumes) {
                    // The open tracker's locate preview has nothing to locate for now.
                    if (session.showTracker) tracker.stop(ctx)
                    RunSession.restoreForReview(recovered)
                } else {
                    RunSession.restore(recovered)
                    if (tracker.hasLocationPermission(ctx)) {
                        tracker.startRecording(ctx)
                    } else {
                        // No grant (revoked mid-run, or a lapsed one-time grant): a
                        // start now would only fail the location service and strand the
                        // run. Hold it as a capture; the tracker asks for location and
                        // restarts recording once it is granted.
                        RunSession.awaitLocationForResume()
                    }
                }
                session.showTracker = true
            }) { Text(stringResource(if (resumes) Res.string.track_action_resume else Res.string.main_old_run_review)) }
        },
        dismissButton = {
            TextButton(onClick = { confirmDiscard = true }) { Text(stringResource(Res.string.main_discard), color = DangerText) }
            if (!resumes) {
                TextButton(onClick = { ResumeOffer.putOff() }) { Text(stringResource(Res.string.main_old_run_later)) }
            }
        },
    )
}
