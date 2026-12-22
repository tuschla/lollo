package app.milestone.qa

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.milestone.ActiveRunStore
import app.milestone.AppFileNames
import app.milestone.AppPath
import app.milestone.DurableCore
import app.milestone.EventDispatcher
import app.milestone.R
import app.milestone.RunSession
import app.milestone.TestClock
import app.milestone.core.JniCore
import app.milestone.eventLogPath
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

/** A tracked run is logged once however often its save is tried: after a failed
 *  save, and after a kill between the log append and the recovery file's delete. */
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
    val rule = createEmptyComposeRule()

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

    /** Stop and Save run; the save fails and the tracker keeps the run. */
    private fun saveAndFail() {
        rule.stopToFinishReview()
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

    private fun assertOneRun() {
        assertEquals("in the log", 1, loggedRuns().size)
        assertEquals("in the app", 1, EventDispatcher.model.value?.runs?.size)
        assertEquals("after a restart", 1, QaHarness.reboot(ctx).view.runs.size)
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
