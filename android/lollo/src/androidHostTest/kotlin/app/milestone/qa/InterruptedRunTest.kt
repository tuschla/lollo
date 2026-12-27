package app.milestone.qa

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.milestone.ActiveRunStore
import app.milestone.AppFileNames
import app.milestone.AppRuntime
import app.milestone.AppSettings
import app.milestone.Core
import app.milestone.EventDispatcher
import app.milestone.ItemKind
import app.milestone.OpenDest
import app.milestone.PrescriptionView
import app.milestone.R
import app.milestone.RunSession
import app.milestone.TestClock
import app.milestone.WorkoutType
import app.milestone.openIntent
import java.io.File
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * A run the app died under, opened the next morning: too old to record on, so it is
 * offered for saving, once per start. Until it is saved or its discard confirmed, its
 * file stays, whatever else the user does and whenever the process dies.
 */
@RunWith(RobolectricTestRunner::class)
class InterruptedRunTest {

    @get:Rule
    val rule = createAppComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val sidecar get() = File(ctx.filesDir, AppFileNames.ACTIVE_RUN)

    private val offer get() = hasText(str(R.string.main_old_run_title))
    private val start get() = hasText(str(R.string.track_btn_start)) and hasClickAction()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        QaHarness.clearSidecar(ctx)
        shadowOf(ctx as Application).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        AppSettings.setShowRouteMaps(ctx, false)
        QaHarness.seedLog(ctx, listOf(QaHarness.fiveKRunnerProfile()))
    }

    @After
    fun tearDown() {
        QaHarness.teardown()
        RunSession.reset()
        QaHarness.clearSidecar(ctx)
        QaHarness.freshProcess()
    }

    private class Interrupted(val lastFixAt: Long, val km: Double, val movingMin: Double, val file: ByteArray)

    /** A run on [plan] whose process died, then 12 hours. */
    private fun interruptedLastNight(plan: PrescriptionView? = null): Interrupted {
        QaHarness.seedRecordingRun()
        RunSession.followPlan(plan)
        ActiveRunStore.begin()
        RunSession.points.value.forEach { ActiveRunStore.append(it, RunSession.isSegmentStart(it)) }
        awaitRunFileWrites()
        val figures = checkNotNull(Core.savedFigures(RunSession.trackEventForCore(entryId = 0L, workoutType = null, sessionRpe = null)))
        val run = Interrupted(RunSession.points.value.last().observedAt, figures.distance_km, figures.duration_min, sidecar.readBytes())
        QaHarness.killProcess()
        TestClock.offsetMillis += 12 * 3_600_000L
        return run
    }

    private fun startApp() {
        startedActions()
        rule.launchApp()
    }

    private fun restart() {
        QaHarness.killProcess()
        startApp()
    }

    private fun tap(label: Int) =
        rule.onNode(hasText(str(label)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()

    private fun startedActions(): List<String?> {
        val app = shadowOf(ctx as Application)
        return generateSequence { app.nextStartedService }.map { it.action }.toList()
    }

    private fun assertFileKept(run: Interrupted) {
        rule.waitForIdle()
        awaitRunFileWrites()
        assertTrue("the run's file is kept", sidecar.exists())
        assertArrayEquals("as it was", run.file, sidecar.readBytes())
    }

    private fun assertLoggedOnce(run: Interrupted) {
        val saved = EventDispatcher.model.value!!.runs.single()
        assertEquals("dated when it was run", run.lastFixAt, saved.observed_at)
        assertEquals("distance", run.km, saved.distance_km, 1e-9)
        assertEquals("moving time without the hours since", run.movingMin, saved.duration_min, 1e-9)
        assertEquals(1, journeyLog().count { it.variant == "LogRunTrack" })
    }

    private fun saveFromFinishScreen() {
        rule.onNode(hasText(str(R.string.track_btn_save_run)) and hasClickAction()).performClick()
        rule.waitForState { EventDispatcher.model.value?.runs?.size == 1 && !RunSession.saving.value }
    }

    @Test
    fun reviewOpensTheFinishScreenAndSaveLogsTheRunAsItWasRun() {
        val plan = PrescriptionView(exercise = "Easy run", kind = ItemKind.Run, workout_type = WorkoutType.Easy)
        val run = interruptedLastNight(plan)
        startApp()
        rule.waitForNode(offer)
        assertEquals("no resume on it", 0, rule.countOf(hasText(str(R.string.track_action_resume))))
        tap(R.string.main_old_run_review)
        rule.waitForNode(finishScreen)
        assertFalse(RunSession.tracking.value)
        assertEquals("the finish screen cannot record on", 0, rule.countOf(hasText(str(R.string.track_action_resume)) and hasClickAction()))
        assertEquals("nothing records", emptyList<String?>(), startedActions())
        assertEquals("the plan's run type, as after Stop", WorkoutType.Easy, RunSession.finish.value.workoutType)
        assertFileKept(run)
        saveFromFinishScreen()
        assertLoggedOnce(run)
        assertEquals(WorkoutType.Easy, EventDispatcher.model.value!!.runs.single().workout_type)
        assertFalse(sidecar.exists())
    }

    @Test
    fun anOfferPutOffShowsOncePerStartAndKeepsTheRun() {
        val run = interruptedLastNight()
        startApp()
        rule.assertCountEventually(offer, 1)
        tap(R.string.main_old_run_later)
        rule.assertCountEventually(offer, 0)
        checkNotNull(lastScenario).recreate()
        rule.waitForNode(hasText(str(R.string.main_dest_history)))
        rule.waitForIdle()
        assertEquals("not again in this start", 0, rule.countOf(offer))
        assertFileKept(run)

        restart()
        rule.assertCountEventually(offer, 1)
        assertFileKept(run)
    }

    @Test
    fun discardDeletesOnlyOnceConfirmed() {
        val run = interruptedLastNight()
        startApp()
        rule.waitForNode(offer)
        tap(R.string.main_discard)
        rule.waitForNode(hasText(str(R.string.track_discard_title)))
        assertFileKept(run)
        tap(R.string.main_cancel)
        rule.waitForNode(offer)
        assertFileKept(run)

        rule.discardOfferedRun()
        rule.waitForState { !sidecar.exists() }
        restart()
        rule.waitForIdle()
        assertEquals(0, rule.countOf(offer))
        assertEquals(0, EventDispatcher.model.value!!.runs.size)
    }

    private fun openTracker() {
        QaHarness.teardown()
        lastScenario = launchMain(openIntent(ctx, OpenDest.Track))
        rule.waitUntil(30_000) { AppRuntime.bootHandled }
        rule.waitForNode(start)
    }

    @Test
    fun startingARunAsksForTheOldOneFirst() {
        val run = interruptedLastNight()
        startApp()
        rule.waitForNode(offer)
        tap(R.string.main_old_run_later)
        rule.assertCountEventually(offer, 0)

        // The tracker opened and closed without a run leaves the old one alone.
        openTracker()
        rule.onNode(hasContentDescription(str(R.string.track_cd_back)) and hasClickAction()).performClick()
        rule.waitForNode(hasText(str(R.string.main_dest_history)))
        assertFileKept(run)

        openTracker()
        startedActions()
        rule.onNode(start).performClick()
        rule.waitForNode(hasText(str(R.string.main_old_run_first_message)))
        assertFalse(RunSession.armed.value)
        assertFalse("no new run yet", "app.milestone.action.ARM" in startedActions())
        assertFileKept(run)

        // Put off again, Start asks again.
        tap(R.string.main_old_run_later)
        rule.assertCountEventually(offer, 0)
        rule.onNode(start).performClick()
        rule.waitForNode(offer)
        tap(R.string.main_old_run_review)
        rule.waitForNode(finishScreen)
        assertTrue("the tracker's locate preview ends", "app.milestone.action.STOP" in startedActions())
        saveFromFinishScreen()
        assertLoggedOnce(run)
        assertFalse(sidecar.exists())
    }

    @Test
    fun aNewRunStartsOnceTheOldOneIsDiscarded() {
        interruptedLastNight()
        startApp()
        rule.waitForNode(offer)
        tap(R.string.main_old_run_later)
        rule.assertCountEventually(offer, 0)
        openTracker()
        rule.onNode(start).performClick()
        rule.waitForNode(offer)
        rule.discardOfferedRun()
        rule.waitForState { !sidecar.exists() }
        startedActions()
        rule.onNode(start).performClick()
        rule.waitForState { "app.milestone.action.ARM" in startedActions() }
    }

    @Test
    fun aKillAtTheOfferOrOnTheFinishScreenLosesNothing() {
        val run = interruptedLastNight()
        startApp()
        rule.waitForNode(offer)
        restart()
        rule.waitForNode(offer)
        tap(R.string.main_old_run_review)
        rule.waitForNode(finishScreen)
        // Left with Back, the review is still the way to the run in this start.
        lastScenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForNode(hasText(str(R.string.main_dest_history)))
        assertFileKept(run)
        restart()
        rule.assertCountEventually(offer, 1)
        tap(R.string.main_old_run_review)
        rule.waitForNode(finishScreen)
        saveFromFinishScreen()
        assertLoggedOnce(run)
    }

    /** Killed after the save reached the log and before the file was deleted. */
    @Test
    fun aKillBetweenTheSaveAndTheDeleteLogsTheRunOnce() {
        val run = interruptedLastNight()
        startApp()
        rule.waitForNode(offer)
        tap(R.string.main_old_run_review)
        rule.waitForNode(finishScreen)
        saveFromFinishScreen()
        QaHarness.killProcess()
        sidecar.writeBytes(run.file)
        startApp()
        rule.waitForState { !sidecar.exists() }
        assertEquals("not offered again", 0, rule.countOf(offer))
        assertLoggedOnce(run)
    }

    private fun unreadable(): SemanticsMatcher {
        assertTrue(sidecar.setReadable(false) && !sidecar.canRead())
        return hasText(str(R.string.main_unreadable_run_title))
    }

    private fun assertUnreadFileKept(run: Interrupted) {
        rule.waitForIdle()
        awaitRunFileWrites()
        assertTrue(sidecar.setReadable(true))
        assertFileKept(run)
        assertTrue(sidecar.setReadable(false))
    }

    /** The file cannot be read: it stays, a new run waits, and once it reads again the run
     *  is offered and saved whole. */
    @Test
    fun aRunWhoseFileCannotBeReadIsKeptUntilItCan() {
        val run = interruptedLastNight()
        val notice = unreadable()
        startApp()
        rule.waitForNode(notice)
        assertUnreadFileKept(run)
        tap(R.string.main_old_run_later)
        rule.assertCountEventually(notice, 0)

        openTracker()
        startedActions()
        rule.onNode(start).performClick()
        rule.waitForNode(hasText(str(R.string.main_unreadable_run_first_message)))
        assertFalse("no new run yet", "app.milestone.action.ARM" in startedActions())
        assertUnreadFileKept(run)

        // Still unreadable: the same offer.
        tap(R.string.track_btn_try_again)
        rule.waitForNode(hasText(str(R.string.track_btn_try_again)) and isEnabled())
        assertUnreadFileKept(run)

        assertTrue(sidecar.setReadable(true))
        tap(R.string.track_btn_try_again)
        rule.waitForNode(offer)
        tap(R.string.main_old_run_review)
        rule.waitForNode(finishScreen)
        saveFromFinishScreen()
        assertLoggedOnce(run)
    }

    @Test
    fun aRunWhoseFileCannotBeReadIsDiscardedOnlyOnceConfirmed() {
        val run = interruptedLastNight()
        val notice = unreadable()
        startApp()
        rule.waitForNode(notice)
        tap(R.string.main_discard)
        tap(R.string.main_cancel)
        rule.waitForNode(notice)
        assertUnreadFileKept(run)
        rule.discardOfferedRun()
        rule.waitForState { !sidecar.exists() }
    }

    /** The app stays open on "Resume your run?" past the resume window. */
    @Test
    fun aResumeOfferLeftOpenForHoursTurnsIntoTheOfferToSave() {
        interruptedLastNight()
        TestClock.offsetMillis -= 12 * 3_600_000L
        startApp()
        rule.waitForNode(hasText(str(R.string.main_resume_run_title)))
        lastScenario!!.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        TestClock.offsetMillis += 12 * 3_600_000L
        lastScenario!!.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        rule.waitForNode(offer)
        assertEquals(0, rule.countOf(hasText(str(R.string.track_action_resume))))
    }
}
