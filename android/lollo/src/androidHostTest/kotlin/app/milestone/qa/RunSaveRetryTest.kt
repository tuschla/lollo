package app.milestone.qa

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.milestone.ActiveRunStore
import app.milestone.AppFileNames
import app.milestone.AppPath
import app.milestone.DurableCore
import app.milestone.EventDispatcher
import app.milestone.OpenDest
import app.milestone.R
import app.milestone.RunSession
import app.milestone.TestClock
import app.milestone.WorkoutType
import app.milestone.core.JniCore
import app.milestone.eventLogPath
import app.milestone.openIntent
import java.io.File
import java.io.IOException
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * A tracked run is logged once however often its save is tried: after a failed
 * save, and after a kill between the log append and the recovery file's delete. After
 * a failed save the core holds the run and the log may or may not: whatever the runner
 * does next, the app and the log both end where that says.
 */
@RunWith(RobolectricTestRunner::class)
class RunSaveRetryTest {

    /** The app's engine on a disk that can refuse a sync. */
    private class Engine : DurableCore(JniCore) {
        @Volatile var refusesSync = false

        override fun sync(file: AppPath) {
            if (refusesSync) throw IOException("sync refused")
            super.sync(file)
        }
    }

    @get:Rule
    val rule = createAppComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val sidecar get() = File(ctx.filesDir, AppFileNames.ACTIVE_RUN)
    private val engine = Engine()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        QaHarness.freshProcess(engine)
        QaHarness.clearSidecar(ctx)
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
    }

    @After
    fun tearDown() {
        QaHarness.teardown()
        QaHarness.clearSidecar(ctx)
        QaHarness.freshProcess(engine = null)
    }

    private fun loggedRuns() = journeyLog().filter { it.variant == "LogRunTrack" }
    private fun loggedIds() = loggedRuns().map { it.payload.getValue("entry_id").jsonPrimitive.long }

    /** A recording run with its crash-safe file, as the recorder leaves them. */
    private fun recordRun() {
        QaHarness.seedRecordingRun()
        ActiveRunStore.begin()
        RunSession.points.value.forEach { ActiveRunStore.append(it, RunSession.isSegmentStart(it)) }
        ActiveRunStore.flush()
    }

    /** What the disk refuses: a run's whole line, or only to put it on the disk. */
    private enum class Refusal { Append, Sync }

    private var live: AppPath? = null

    private fun refuse(what: Refusal) = when (what) {
        Refusal.Sync -> engine.refusesSync = true
        Refusal.Append -> {
            live = checkNotNull(engine.detachLog())
            engine.reattachLog(File(ctx.filesDir, "missing/${AppFileNames.EVENT_LOG}"))
        }
    }

    private fun accept(what: Refusal) = when (what) {
        Refusal.Sync -> engine.refusesSync = false
        Refusal.Append -> engine.reattachLog(live)
    }

    private fun pickType(type: WorkoutType) = rule.onNodeWithTag("run-type-${type.name}").performScrollTo().performClick()

    /** Stop and Save run, with [effort] given; the save fails and the tracker keeps the run. */
    private fun saveAndFail(effort: Int? = null) {
        rule.stopToFinishReview()
        if (effort != null) rule.pickRating("effort-scale", effort)
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithText(str(R.string.track_btn_save_run)).performClick()
            RunSession.markStopped()
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitForNode(hasText(str(R.string.track_toast_save_failed)))
        rule.waitForState { !RunSession.saving.value }
        assertTrue("the run is kept", RunSession.points.value.isNotEmpty())
        assertTrue("and its recovery file", sidecar.exists())
    }

    private fun saveAgain() {
        rule.onNode(hasText(str(R.string.track_btn_save_run)) and hasClickAction()).performClick()
        rule.waitForState { !RunSession.saving.value && RunSession.points.value.isEmpty() }
        assertFalse(sidecar.exists())
    }

    private fun discard() {
        rule.onNode(hasContentDescription(str(R.string.track_cd_discard_run)) and hasClickAction()).performClick()
        rule.onNode(hasText(str(R.string.log_discard_confirm)) and hasClickAction()).performClick()
    }

    private fun assertOneRunRated(effort: Int?, type: WorkoutType?) {
        assertOneRun(alsoAfterRestart = false)
        val shown = EventDispatcher.model.value!!.runs.single()
        assertEquals("in the app", effort to type, shown.session_rpe to shown.workout_type)
        val kept = QaHarness.reboot(ctx).view.runs.single()
        assertEquals("after a restart", effort to type, kept.session_rpe to kept.workout_type)
    }

    private fun assertOneRun(alsoAfterRestart: Boolean = true) {
        assertEquals("in the log", 1, loggedRuns().size)
        assertEquals("in the app", 1, EventDispatcher.model.value?.runs?.size)
        if (alsoAfterRestart) assertEquals("after a restart", 1, QaHarness.reboot(ctx).view.runs.size)
    }

    @Test
    fun savingAgainAfterARefusedSyncLogsTheRunOnce() {
        recordRun()
        rule.launchOnTracker()
        engine.refusesSync = true
        saveAndFail()
        engine.refusesSync = false
        saveAgain()
        assertOneRun()
    }

    /** The append itself fails (a full disk): the core holds the run, the log does
     *  not. The next try writes the line without a second run in the core. */
    @Test
    fun savingAgainAfterARefusedAppendWritesTheRunOnce() {
        recordRun()
        rule.launchOnTracker()
        val live = checkNotNull(engine.detachLog())
        engine.reattachLog(File(ctx.filesDir, "missing/${AppFileNames.EVENT_LOG}"))
        saveAndFail()
        assertEquals(0, loggedRuns().size)
        engine.reattachLog(live)
        saveAgain()
        assertOneRun()
    }

    private fun theRetrySavesTheNewAnswers(refusal: Refusal) {
        recordRun()
        rule.launchOnTracker()
        refuse(refusal)
        saveAndFail(effort = 4)
        accept(refusal)
        rule.pickRating("effort-scale", 8)
        pickType(WorkoutType.Interval)
        saveAgain()
        assertOneRunRated(8, WorkoutType.Interval)
    }

    @Test
    fun answersChangedAfterARefusedAppendAreSaved() = theRetrySavesTheNewAnswers(Refusal.Append)

    @Test
    fun answersChangedAfterARefusedSyncAreSaved() = theRetrySavesTheNewAnswers(Refusal.Sync)

    /** The run is in the log when the disk fills up: the new effort's own line is refused
     *  once before it is taken. */
    @Test
    fun answersRefusedOnTheRetryAreSavedOnTheNext() {
        recordRun()
        rule.launchOnTracker()
        refuse(Refusal.Sync)
        saveAndFail(effort = 4)
        accept(Refusal.Sync)
        refuse(Refusal.Append)
        rule.pickRating("effort-scale", 8)
        rule.onNode(hasText(str(R.string.track_btn_save_run)) and hasClickAction()).performClick()
        rule.waitForState { !RunSession.saving.value }
        assertTrue("the run is kept", RunSession.points.value.isNotEmpty())
        accept(Refusal.Append)
        saveAgain()
        assertOneRunRated(8, null)
    }

    /** Back from the finish screen of a failed save, then into the tracker again. */
    @Test
    fun theFinishScreenComesBackWithItsAnswers() {
        recordRun()
        rule.launchOnTracker()
        refuse(Refusal.Append)
        saveAndFail(effort = 4)
        accept(Refusal.Append)
        pickType(WorkoutType.Interval)
        lastScenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForNode(hasText(str(R.string.main_dest_history)))
        QaHarness.teardown()
        lastScenario = launchMain(openIntent(ctx, OpenDest.Track))
        rule.waitForNode(finishScreen)
        rule.onNodeWithTag("run-type-${WorkoutType.Interval.name}").performScrollTo().assertIsSelected()
        saveAgain()
        assertOneRunRated(4, WorkoutType.Interval)
    }

    private fun discardingLeavesNothing(refusal: Refusal) {
        recordRun()
        rule.launchOnTracker()
        refuse(refusal)
        saveAndFail()
        accept(refusal)
        discard()
        rule.waitForState { RunSession.points.value.isEmpty() }
        rule.waitForNode(hasText(str(R.string.main_dest_history)))
        assertFalse(sidecar.exists())
        assertEquals("in the app", 0, EventDispatcher.model.value!!.runs.size)
        assertEquals("after a restart", 0, QaHarness.reboot(ctx).view.runs.size)
    }

    @Test
    fun aRunDiscardedAfterARefusedAppendIsGone() = discardingLeavesNothing(Refusal.Append)

    @Test
    fun aRunDiscardedAfterARefusedSyncIsGone() = discardingLeavesNothing(Refusal.Sync)

    /** The run is in the log and the log takes no more: the discard says so, and the run
     *  stays on the finish screen until the discard goes through. */
    @Test
    fun aDiscardTheLogRefusesKeepsTheRunAndSaysSo() {
        recordRun()
        rule.launchOnTracker()
        refuse(Refusal.Sync)
        saveAndFail()
        accept(Refusal.Sync)
        refuse(Refusal.Append)
        discard()
        rule.waitForNode(hasText(str(R.string.track_toast_discard_failed)))
        rule.waitForNode(finishScreen)
        assertTrue("its recovery file is kept", sidecar.exists())
        accept(Refusal.Append)
        discard()
        rule.waitForState { RunSession.points.value.isEmpty() }
        assertEquals("after a restart", 0, QaHarness.reboot(ctx).view.runs.size)
    }

    private val resumeOffer get() = hasText(str(R.string.main_resume_run_title))

    /** Killed after a save whose line the log took: the run is logged as it was saved. */
    @Test
    fun aKillAfterARefusedSyncKeepsTheSavedRun() {
        recordRun()
        rule.launchOnTracker()
        refuse(Refusal.Sync)
        saveAndFail(effort = 4)
        accept(Refusal.Sync)
        QaHarness.killProcess()
        ActiveRunStore.start(ctx)
        rule.launchApp()
        rule.waitForState { !sidecar.exists() }
        assertEquals("resume offer", 0, rule.countOf(resumeOffer))
        assertOneRunRated(4, null)
    }

    /** Killed after a save the log refused: the run is offered again, and discarding it
     *  there leaves nothing. */
    @Test
    fun aKillAfterARefusedAppendOffersTheRunAgain() {
        recordRun()
        rule.launchOnTracker()
        refuse(Refusal.Append)
        saveAndFail(effort = 4)
        accept(Refusal.Append)
        QaHarness.killProcess()
        ActiveRunStore.start(ctx)
        rule.launchApp()
        rule.waitForNode(resumeOffer)
        rule.onNode(hasText(str(R.string.main_discard)) and hasClickAction()).performClick()
        rule.waitForState { !sidecar.exists() }
        assertEquals("after a restart", 0, QaHarness.reboot(ctx).view.runs.size)
    }

    /** Save gave up waiting for the recorder to stop; the runner goes on instead. */
    @Test
    fun aRunWhoseStopWasNotConfirmedCanGoOn() {
        recordRun()
        rule.launchOnTracker()
        rule.stopToFinishReview()
        rule.onNodeWithText(str(R.string.track_btn_save_run)).performClick()
        rule.waitForNode(hasText(str(R.string.track_toast_save_failed)))
        rule.waitForState { !RunSession.saving.value }
        rule.onNode(hasText(str(R.string.track_action_resume)) and hasClickAction()).performClick()
        rule.waitForNode(hasText(str(R.string.track_btn_stop)))
        assertEquals("the finish screen", 0, rule.countOf(finishScreen))
        assertFalse(RunSession.paused.value)
    }

    /** The recorder confirms its stop only after Save gave up waiting for it. */
    @Test
    fun aRunWhoseStopIsConfirmedLateCanStillBeSaved() {
        recordRun()
        rule.launchOnTracker()
        rule.stopToFinishReview()
        rule.pickRating("effort-scale", 4)
        rule.onNodeWithText(str(R.string.track_btn_save_run)).performClick()
        rule.waitForNode(hasText(str(R.string.track_toast_save_failed)))
        rule.waitForState { !RunSession.saving.value }
        assertEquals(0, loggedRuns().size)
        RunSession.markStopped()
        saveAgain()
        assertOneRunRated(4, null)
    }

    /** Save the run, then put its recovery file back and end the process: a kill
     *  after the append and before the delete. */
    private fun saveAndDieBeforeTheDelete() {
        recordRun()
        val file = sidecar.readBytes()
        rule.launchOnTracker()
        rule.stopToFinishReview()
        rule.saveRunAndAwait()
        QaHarness.killProcess()
        sidecar.writeBytes(file)
        ActiveRunStore.start(ctx)
    }

    @Test
    fun aRunSavedBeforeAKillIsNotOfferedAgain() {
        // The resume offer ages the run against the wall clock.
        TestClock.offsetMillis = 0
        saveAndDieBeforeTheDelete()
        rule.launchApp()
        rule.waitForState { !sidecar.exists() }
        assertEquals("resume offer", 0, rule.countOf(hasText(str(R.string.main_resume_run_title))))
        assertOneRun()
    }

    /** Were the run brought back all the same, saving it logs nothing new. */
    @Test
    fun aSavedRunBroughtBackFromItsFileIsNotLoggedTwice() {
        saveAndDieBeforeTheDelete()
        engine.restore(ctx.eventLogPath())
        RunSession.restore(ActiveRunStore.recover())
        val saved = engine.saveRun(RunSession.trackEventForCore(RunSession.entryId(), workoutType = null, sessionRpe = null))
        assertTrue(saved.accepted && saved.persisted)
        assertEquals(1, loggedRuns().size)
        assertEquals(1, saved.view.runs.size)
    }

    /** Two runs of the same fixes and dates differ in their ids alone. */
    @Test
    fun twoRunsAreBothSaved() {
        repeat(2) {
            recordRun()
            rule.launchOnTracker()
            rule.stopToFinishReview()
            rule.saveRunAndAwait()
            QaHarness.teardown()
        }
        val ids = loggedIds()
        assertEquals(2, ids.size)
        assertNotEquals(ids[0], ids[1])
        assertEquals(2, QaHarness.reboot(ctx).view.runs.size)
    }
}
