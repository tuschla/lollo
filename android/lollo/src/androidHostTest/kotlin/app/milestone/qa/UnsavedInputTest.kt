package app.milestone.qa

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Parcel
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import app.milestone.ActiveRunStore
import app.milestone.AppRuntime
import app.milestone.AppSettings
import app.milestone.DurableCore
import app.milestone.Event
import app.milestone.EventDispatcher
import app.milestone.HistoryFocus
import app.milestone.KEY_ONBOARDING_DONE
import app.milestone.LoopRepeatGuardMs
import app.milestone.MainActivity
import app.milestone.OpenDest
import app.milestone.R
import app.milestone.RunImportFile
import app.milestone.RunSession
import app.milestone.TestClock
import app.milestone.core.CoreBridge
import app.milestone.core.JniCore
import app.milestone.launchRunImport
import app.milestone.localEpochDay
import app.milestone.openIntent
import app.milestone.setupPrefs
import app.milestone.todayEpochDay
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/**
 * What the user typed or answered, against everything that can come between: an open
 * request from a widget, tile or notification, the run tracker, another entry landing,
 * a night in the background, a failed save, a double tap, Back, and process death.
 */
@RunWith(RobolectricTestRunner::class)
class UnsavedInputTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private var activity: ActivityController<MainActivity>? = null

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
    }

    @After
    fun tearDown() {
        close()
        QaHarness.teardown()
        RunSession.reset()
        QaHarness.clearSidecar(ctx)
        QaHarness.freshProcess()
    }

    private fun close() {
        activity?.pause()?.stop()?.destroy()
        activity = null
    }

    private fun launch(state: Bundle? = null) {
        activity = launchWithSplashWatchdog {
            if (state == null) Robolectric.buildActivity(MainActivity::class.java).setup()
            else Robolectric.buildActivity(MainActivity::class.java).setup(state)
        }
        rule.waitUntil(30_000) { rule.onAllNodes(isRoot()).fetchSemanticsNodes().isNotEmpty() && AppRuntime.bootHandled }
        rule.waitForIdle()
    }

    /** The Activity's saved state after a Parcel round trip, as the OS keeps it for a killed task. */
    private fun saveState(): Bundle {
        val out = Bundle()
        checkNotNull(activity).saveInstanceState(out)
        val p = Parcel.obtain()
        try {
            out.writeToParcel(p, 0)
            p.setDataPosition(0)
            return Bundle.CREATOR.createFromParcel(p).also { it.classLoader = MainActivity::class.java.classLoader }
        } finally {
            p.recycle()
        }
    }

    private fun processDeathAndRestore() {
        val state = saveState()
        close()
        QaHarness.killProcess()
        launch(state)
    }

    private val setupFirstQuestion get() = hasText(str(R.string.setup_step_train_q))

    /** Boot's first-run decision must not close a setup the saved state brought back. */
    @Test
    fun aReRunOfTheGuidedSetupSurvivesProcessDeath() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        rule.selectTab(str(R.string.main_dest_profile))
        rule.openPlanAnswers()
        rule.onNode(hasText(str(R.string.setup_rerun_setup)) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.waitForNode(setupFirstQuestion)

        // Rotation keeps it (the control case).
        checkNotNull(activity).recreate()
        rule.waitForIdle()
        assertTrue("rotation keeps the re-run", rule.countOf(setupFirstQuestion) > 0)

        processDeathAndRestore()
        rule.waitForIdle()
        assertTrue(
            "the re-run of the guided setup is back after process death; on screen: ${rule.screenTexts()}",
            rule.countOf(setupFirstQuestion) > 0,
        )
    }

    private fun weightWell(shown: String) = hasContentDescription("${str(R.string.log_field_weight)}, $shown kg")

    /** The tracker stands in for the whole scaffold, sheets included. */
    @Test
    fun aTrackIntentOverASetLoopKeepsTheTypedWeight() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        rule.typeWeight("122.5")
        rule.onNode(weightWell("122.5")).assertExists()

        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Track))
        rule.waitForNode(hasText(str(R.string.track_btn_start)), 30_000)
        checkNotNull(activity).get().onBackPressedDispatcher.onBackPressed()
        rule.waitForNode(hasText(strPrefix(R.string.log_set_header_n_of_n, 1), substring = true))
        assertEquals(
            "the weight typed before the tracker opened; on screen: ${rule.screenTexts()}",
            1,
            rule.countOf(weightWell("122.5")),
        )
    }

    /** The saved run opens in History only when no half-filled editor waits under the
     *  tracker; else the editor comes back and the run is a tap away. */
    @Test
    fun savingARunOverASetLoopKeepsTheTypedWeight() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        rule.typeWeight("122.5")
        QaHarness.seedRecordingRun()
        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Track))
        rule.stopToFinishReview()
        rule.saveRunAndAwait()
        rule.waitForNode(weightWell("122.5"))
        rule.waitForNode(hasText(str(R.string.log_run_saved)))
        assertEquals(0, rule.countOf(hasTestTag("run-delete")))
    }

    private val todayStartSec get() = QaHarness.daysAgoAtMidday(0) - 43_200L

    private fun todaysSets(exercise: String) =
        checkNotNull(EventDispatcher.model.value).lifts.filter { it.exercise == exercise && it.observed_at >= todayStartSec }

    /** "Log extra set" stays on screen after it logs, so the repeat tap has a target. */
    @Test
    fun aDoubleTapOnLogExtraSetLogsOneSet() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        for (k in 1..4) {
            rule.tapEditorPrimary()
            rule.waitForState { todaysSets("Back Squat").size == k }
            TestClock.offsetMillis += LoopRepeatGuardMs
        }
        val extra = hasText(str(R.string.log_primary_extra_set)) and hasClickAction()
        rule.waitForNode(extra)
        // Two taps 100 ms apart, as a gloved double tap lands.
        rule.onNode(extra).performClick()
        TestClock.offsetMillis += 100
        rule.waitForIdle()
        assertEquals("the extra-set action is still there for a second tap; on screen: ${rule.screenTexts()}", 1, rule.countOf(extra))
        rule.onNode(extra).performClick()
        rule.waitForIdle()
        // Every queued event has been applied once this turn of the serial queue runs.
        QaHarness.onAppScope { EventDispatcher.exclusive { null } }
        assertEquals("4 planned sets + ONE extra", 5, todaysSets("Back Squat").size)
    }

    /** History's edit sheet hangs off the History tab: leaving the tab would drop it. */
    @Test
    fun anOpenIntentKeepsADirtyHistoryEdit() {
        val run = QaHarness.daysAgoAtMidday(1)
        QaHarness.seedLog(ctx, listOf(QaHarness.fiveKRunnerProfile(), Event.LogRun(10.0, 55.0, 0.0, observedAt = run, entryId = run * 1000)))
        launch()
        HistoryFocus.request(run * 1000, run)
        rule.waitForNode(hasTestTag("run-log-details"))
        rule.onNode(hasTestTag("run-log-details")).scrollClearOfChrome().performClick()
        val editTitle = hasText(str(R.string.log_run_title_edit))
        rule.waitForNode(editTitle)
        // Make it dirty: type a 7 on the distance keypad (open on the first field).
        rule.onNode(hasText("7") and hasClickAction() and hasAnyAncestor(hasTestTag("numeric-keypad"))).performClick()
        rule.waitForIdle()

        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Log))
        rule.waitForIdle()
        rule.waitForIdle()
        assertEquals("the dirty run edit is still open; on screen: ${rule.screenTexts()}", 1, rule.countOf(editTitle))
    }

    /** A longer run landing before the edited one flips its derived `spike_flag`. */
    @Test
    fun anEditOpenInHistoryStaysOpenWhenAnotherEntryChangesTheRowsDerivedFields() {
        val older = QaHarness.daysAgoAtMidday(5)
        val run = QaHarness.daysAgoAtMidday(1)
        QaHarness.seedLog(
            ctx,
            listOf(
                QaHarness.fiveKRunnerProfile(),
                Event.LogRun(6.0, 33.0, 0.0, observedAt = older, entryId = older * 1000),
                Event.LogRun(10.0, 55.0, 0.0, observedAt = run, entryId = run * 1000),
            ),
        )
        launch()
        val before = checkNotNull(EventDispatcher.model.value).runs.single { it.entry_id == run * 1000 }
        HistoryFocus.request(run * 1000, run)
        rule.waitForNode(hasTestTag("run-log-details"))
        rule.onNode(hasTestTag("run-log-details")).scrollClearOfChrome().performClick()
        val editTitle = hasText(str(R.string.log_run_title_edit))
        rule.waitForNode(editTitle)

        // An older, longer run arrives (an import in the background).
        val longer = QaHarness.daysAgoAtMidday(3)
        EventDispatcher.send(Event.LogRun(12.0, 66.0, 0.0, observedAt = longer, entryId = longer * 1000))
        rule.waitForState { checkNotNull(EventDispatcher.model.value).runs.size == 3 }
        rule.waitForIdle()
        val after = checkNotNull(EventDispatcher.model.value).runs.single { it.entry_id == run * 1000 }
        assertTrue("the edited row's view changed: $before -> $after", before != after)
        assertEquals("the run editor is still open; on screen: ${rule.screenTexts()}", 1, rule.countOf(editTitle))
    }

    /** The keypad's rule ([app.milestone.editNumericBuffer]): the first key after a tap on the field starts a fresh number. */
    @Test
    fun retypingTheWeightAfterDoneStartsAFreshNumber() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        rule.typeWeight("100")
        rule.onNode(weightWell("100")).assertExists()
        rule.typeWeight("105")
        val well = rule.screenTexts().filter { it.startsWith(str(R.string.log_field_weight) + ",") }
        assertEquals(listOf("${str(R.string.log_field_weight)}, 105 kg"), well)
    }

    /** The sheet opens on Monday; the answers are given and saved on Tuesday. */
    @Test
    fun aCheckinSheetLeftOpenOvernightIsSavedForToday() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        rule.openMorningCheckin()
        val a = checkNotNull(activity)
        a.pause().stop()
        TestClock.offsetMillis += 21 * 3_600_000L // Monday 10:00 -> Tuesday 07:00
        a.start().resume()
        val today = todayEpochDay()
        rule.waitForState { EventDispatcher.model.value?.today_epoch_day == today }
        rule.pickRating("checkin-sleep", 4)
        rule.tapEditorPrimary()
        rule.waitForState { journeyLog().any { it.variant == "SubmitCheckin" } }
        QaHarness.onAppScope { EventDispatcher.exclusive { null } }
        val echo = checkNotNull(checkNotNull(EventDispatcher.model.value).latest_checkin)
        assertEquals("the check-in's local day", today, localEpochDay(echo.observed_at))
        assertTrue("checked in today", checkNotNull(EventDispatcher.model.value).checked_in_today)
    }

    /** The set editor reads its fields once, so a request for another exercise needs a new editor. */
    @Test
    fun aLogSetIntentOverABlankSetEditorOpensTodaysPlanItem() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLogChooser()
        rule.onNode(hasText(str(R.string.main_log_set_title)) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("exercise-search"))
        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.LogSet))
        rule.waitForIdle()
        rule.waitForIdle()
        val header = hasText(strPrefix(R.string.log_set_header_n_of_n, 1), substring = true)
        assertEquals("today's item is open; exercise search: ${rule.countOf(hasTestTag("exercise-search"))}", 1, rule.countOf(header))
    }

    /** A sheet is its own window: a notice in the scaffold's window lies under it. */
    @Test
    fun aSetThatCouldNotBeSavedIsReportedInTheSheetsWindow() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        val log = QaHarness.logFile(ctx)
        assertTrue(log.setWritable(false, false))
        try {
            rule.tapEditorPrimary()
            val notice = hasText(str(R.string.main_save_failed))
            rule.waitForNode(notice)
            val sheet = rule.onNode(hasTestTag("editor-primary")).fetchSemanticsNode().root
            val shown = rule.onNode(notice).fetchSemanticsNode().root
            assertTrue("the notice is in the sheet's window, not under it", sheet === shown)
        } finally {
            log.setWritable(true, true)
        }
    }

    private fun gpx(start: String): ByteArray {
        val t0 = java.time.Instant.parse(start)
        val pts = (0..200).joinToString("") { i ->
            "<trkpt lat=\"${52.5 + i * 0.00027}\" lon=\"13.4\"><time>${t0.plusSeconds(i * 10L)}</time></trkpt>"
        }
        return "<gpx version=\"1.1\"><trk><type>running</type><trkseg>$pts</trkseg></trk></gpx>".toByteArray()
    }

    private fun runFile(name: String = "run.gpx", start: String = "2026-09-20T07:00:00Z") = object : RunImportFile {
        override fun displayName() = name
        override fun readBytes() = gpx(start)
    }

    /** A read-only log stands in for a full disk. A run that is not in the file is not left
     *  in the app either, where a second import would pass over it as a duplicate. */
    @Test
    fun anImportThatWasNotWrittenToTheLogSaysSo() {
        QaHarness.seedLog(ctx, listOf(QaHarness.fiveKRunnerProfile()))
        launch()
        val log = QaHarness.logFile(ctx)
        assertTrue(log.setWritable(false, false))
        try {
            launchRunImport(listOf(runFile())) { ctx.resources }
            val imported = hasText("Imported", substring = true)
            rule.waitUntil(15_000) { rule.countOf(imported) + rule.countOf(hasText(str(R.string.main_save_failed))) > 0 }
            val shown = rule.onAllNodes(imported).fetchSemanticsNodes().size
            assertEquals("lines in the log", 0, QaHarness.logLines(ctx).count { "LogRunTrack" in it })
            assertEquals("runs in the app", 0, checkNotNull(EventDispatcher.model.value).runs.size)
            assertEquals("an unsaved import is not announced as imported", 0, shown)
        } finally {
            log.setWritable(true, true)
        }
    }

    /** The second import must see the run the first one logged. */
    @Test
    fun theSameFileImportedTwiceAtOnceIsLoggedOnce() {
        QaHarness.seedLog(ctx, listOf(QaHarness.fiveKRunnerProfile()))
        launch()
        repeat(2) { launchRunImport(listOf(runFile())) { ctx.resources } }
        rule.waitForState { checkNotNull(EventDispatcher.model.value).runs.isNotEmpty() }
        val end = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < end) { rule.waitForIdle(); Thread.sleep(20) }
        assertEquals(1, checkNotNull(EventDispatcher.model.value).runs.size)
    }

    /** Back folds an open keypad before it closes the editor. */
    @Test
    fun backWithTheWeightKeypadOpenFoldsItAndKeepsTheLoop() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        rule.onAllNodes(hasClickAction() and hasContentDescription(str(R.string.log_field_weight), substring = true))[0]
            .scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("numeric-keypad"))
        Espresso.pressBack()
        rule.waitForIdle()
        assertEquals("keypad folded", 0, rule.countOf(hasTestTag("numeric-keypad")))
        assertEquals("the loop is still open", 1, rule.countOf(hasTestTag("editor-primary")))
    }

    /** An appended digit can make a plausible load, which no range check would catch. */
    @Test
    fun correcting20To5DoesNotRead205() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        rule.openLoopFor("Back squat")
        rule.typeWeight("20")
        rule.typeWeight("5")
        val well = rule.screenTexts().filter { it.startsWith(str(R.string.log_field_weight) + ",") }
        assertEquals(listOf("${str(R.string.log_field_weight)}, 5 kg"), well)
    }

    private val chooserRow get() = hasText(str(R.string.main_morning_checkin_title))

    /** Open [title]'s editor from the Log chooser. */
    private fun openFromChooser(title: Int, more: Boolean = false) {
        rule.openLogChooser()
        if (more) rule.onNode(hasText(str(R.string.log_chooser_more)) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.onNode(hasText(str(title)) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("editor-primary"))
    }

    private fun tapKey(key: String) =
        rule.onNode(hasText(key) and hasClickAction() and hasAnyAncestor(hasTestTag("numeric-keypad"))).performClick()

    /** With an editor open: a night in the background, then [answer] and Save. The
     *  local day of the one [variant] event it logs must be the day of the save. */
    private fun assertSavedForTheDayOfTheSave(variant: String, answer: () -> Unit, save: () -> Unit = { rule.tapEditorPrimary() }) {
        val a = checkNotNull(activity)
        a.pause().stop()
        TestClock.offsetMillis += 21 * 3_600_000L // Monday 10:00 -> Tuesday 07:00
        a.start().resume()
        val today = todayEpochDay()
        rule.waitForState { EventDispatcher.model.value?.today_epoch_day == today }
        answer()
        save()
        rule.waitForState { journeyLog().any { it.variant == variant } }
        val saved = journeyLog().single { it.variant == variant }.payload
        assertEquals("the $variant's local day", today, localEpochDay(saved["observed_at"]!!.jsonPrimitive.long))
    }

    @Test
    fun aPainReportLeftOpenOvernightIsSavedForToday() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        openFromChooser(R.string.main_report_pain)
        assertSavedForTheDayOfTheSave("SubmitReadiness", answer = {})
    }

    @Test
    fun aWeeklyCheckinLeftOpenOvernightIsSavedForToday() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        openFromChooser(R.string.main_weekly_checkin_title)
        assertSavedForTheDayOfTheSave("SubmitWeeklyCheckin", answer = {}) {
            rule.onNode(hasText(str(R.string.log_weekly_nothing)) and hasClickAction()).performClick()
        }
    }

    @Test
    fun aSessionReviewLeftOpenOvernightIsSavedForToday() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        openFromChooser(R.string.main_session_review_title, more = true)
        assertSavedForTheDayOfTheSave("SubmitReview", answer = {
            rule.onNode(toggleRow(str(R.string.log_switch_off_day))).performClick()
        })
    }

    @Test
    fun aRunEditorLeftOpenOvernightIsSavedForToday() {
        QaHarness.seedLog(ctx, listOf(QaHarness.fiveKRunnerProfile()))
        launch()
        openFromChooser(R.string.main_log_run_title)
        assertSavedForTheDayOfTheSave("LogRun", answer = {
            tapKey("5")
            rule.onNode(hasClickAction() and hasContentDescription(str(R.string.log_field_duration), substring = true))
                .scrollClearOfChrome().performClick()
            "3000".forEach { tapKey("$it") }
        })
    }

    @Test
    fun anActivityEditorLeftOpenOvernightIsSavedForToday() {
        QaHarness.seedLog(ctx, listOf(QaHarness.youthProfile()))
        launch()
        rule.openLogChooser()
        rule.onNode(hasText(str(R.string.activity_chooser_sub), substring = true) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("editor-primary"))
        assertSavedForTheDayOfTheSave("LogActivity", answer = {
            rule.onNode(hasText(str(R.string.activity_kind_strength)) and hasClickAction()).scrollClearOfChrome().performClick()
            rule.onNode(hasClickAction() and hasContentDescription(str(R.string.activity_field_minutes)))
                .scrollClearOfChrome().performClick()
            "30".forEach { tapKey("$it") }
        })
    }

    /** Monday's own answers, reopened for editing, are still Monday's on Tuesday:
     *  dated Tuesday they would count as an answer nobody gave. */
    @Test
    fun editingTodaysCheckinOvernightStaysOnItsDay() {
        val monday = QaHarness.PINNED_NOW_MILLIS / 1000
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), Event.SubmitCheckin(observedAt = monday - 600, sleepQuality = 2)))
        launch()
        rule.openMorningCheckin()
        val a = checkNotNull(activity)
        a.pause().stop()
        TestClock.offsetMillis += 21 * 3_600_000L
        a.start().resume()
        rule.pickRating("checkin-mood", 4)
        rule.tapEditorPrimary()
        rule.waitForState { journeyLog().any { it.variant == "SubmitCheckin" && "mood" in it.payload } }
        val saved = journeyLog().last { it.variant == "SubmitCheckin" }.payload
        assertEquals(localEpochDay(monday), localEpochDay(saved["observed_at"]!!.jsonPrimitive.long))
    }

    @Test
    fun backFoldsTheWeeklyCheckinsKeypad() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        openFromChooser(R.string.main_weekly_checkin_title)
        rule.onNode(hasText(str(R.string.log_weekly_more_details)) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.onNode(hasClickAction() and hasContentDescription(str(R.string.log_weekly_velocity_drop), substring = true))
            .scrollClearOfChrome().performClick()
        assertBackFoldsTheKeypad()
    }

    @Test
    fun backFoldsTheMorningCheckinsKeypad() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        rule.openMorningCheckin()
        rule.onNode(toggleRow(str(R.string.log_switch_add_rhr))).scrollClearOfChrome().performClick()
        assertBackFoldsTheKeypad()
    }

    private fun assertBackFoldsTheKeypad() {
        rule.waitForNode(hasTestTag("numeric-keypad"))
        Espresso.pressBack()
        rule.waitForIdle()
        assertEquals("keypad folded", 0, rule.countOf(hasTestTag("numeric-keypad")))
        assertEquals("the editor is still open", 1, rule.countOf(hasTestTag("editor-primary")))
        assertEquals("no discard prompt", 0, rule.countOf(hasText(str(R.string.log_discard_title))))
    }

    /** The loop lies unseen under the tracker of a recording run when the request comes. */
    @Test
    fun aLogIntentOverTheTrackerBringsTheHalfTypedLoopBack() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        rule.typeWeight("122.5")
        QaHarness.seedRecordingRun()
        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Track))
        rule.waitForNode(hasText(str(R.string.track_btn_stop)), 30_000)
        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Log))
        rule.waitForNode(hasText(strPrefix(R.string.log_set_header_n_of_n, 1), substring = true))
        assertEquals("on screen: ${rule.screenTexts()}", 1, rule.countOf(weightWell("122.5")))
        assertEquals("no chooser", 0, rule.countOf(chooserRow))
    }

    /** The in-place edit is a dialog over the loop's sheet, two windows deep. */
    @Test
    fun aTrackIntentOverTheLoopsSetEditKeepsTheTypedWeight() {
        val today = QaHarness.PINNED_NOW_MILLIS / 1000 - 600
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1)), QaHarness.loggedSquat(today)))
        launch()
        rule.openLoopFor("Back Squat", set = 2)
        rule.onNode(hasContentDescription(strPrefix(R.string.log_edit_set_cd), substring = true) and hasClickAction())
            .scrollClearOfChrome().performClick()
        val editTitle = hasText(str(R.string.log_set_title_edit))
        rule.waitForNode(editTitle)
        val inEdit = hasAnyAncestor(isDialog() and hasAnyDescendant(editTitle))
        rule.onNode(hasText("+2.5") and hasClickAction() and inEdit).performClick()
        rule.onNode(weightWell("122.5") and inEdit).assertExists()

        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Track))
        rule.waitForNode(hasText(str(R.string.track_btn_start)), 30_000)
        checkNotNull(activity).get().onBackPressedDispatcher.onBackPressed()
        rule.waitForNode(editTitle)
        assertEquals("on screen: ${rule.screenTexts()}", 1, rule.countOf(weightWell("122.5") and inEdit))
    }

    /** The tap that brings a killed app back carries both the saved state and the request. */
    @Test
    fun anIntentThatRestoresAKilledAppKeepsTheHalfTypedLoop() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        rule.typeWeight("122.5")
        val state = saveState()
        close()
        QaHarness.killProcess()
        activity = launchWithSplashWatchdog {
            Robolectric.buildActivity(MainActivity::class.java).create(state).start().restoreInstanceState(state)
                .newIntent(openIntent(ctx, OpenDest.Log)).resume().visible()
        }
        rule.waitUntil(30_000) { rule.onAllNodes(isRoot()).fetchSemanticsNodes().isNotEmpty() && AppRuntime.bootHandled }
        rule.waitForNode(hasTestTag("editor-primary"))
        assertEquals("on screen: ${rule.screenTexts()}", 1, rule.countOf(weightWell("122.5")))
    }

    /** "View" on an import's notice is offered over an open edit; it waits for the edit. */
    @Test
    fun aRunToViewWaitsForTheOpenHistoryEdit() {
        val run = QaHarness.daysAgoAtMidday(1)
        val other = QaHarness.daysAgoAtMidday(4)
        QaHarness.seedLog(
            ctx,
            listOf(
                QaHarness.fiveKRunnerProfile(),
                Event.LogRun(6.0, 33.0, 0.0, observedAt = other, entryId = other * 1000),
                Event.LogRun(10.0, 55.0, 0.0, observedAt = run, entryId = run * 1000),
            ),
        )
        launch()
        HistoryFocus.request(run * 1000, run)
        rule.waitForNode(hasTestTag("run-log-details"))
        rule.onNode(hasTestTag("run-log-details")).scrollClearOfChrome().performClick()
        val editTitle = hasText(str(R.string.log_run_title_edit))
        rule.waitForNode(editTitle)
        tapKey("7")
        rule.waitForIdle()

        HistoryFocus.request(other * 1000, other)
        rule.waitForIdle()
        rule.waitForIdle()
        assertEquals("the edit is still open; on screen: ${rule.screenTexts()}", 1, rule.countOf(editTitle))

        rule.onNode(hasContentDescription(str(R.string.main_close)) and hasClickAction()).performClick()
        rule.onNode(hasText(str(R.string.log_discard_confirm)) and hasClickAction()).performClick()
        rule.waitForState { rule.countOf(editTitle) == 0 && HistoryFocus.pending.value == null }
    }

    @Test
    fun aLogIntentKeepsTheFinishReviewsAnswers() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        QaHarness.seedRecordingRun()
        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Track))
        rule.stopToFinishReview()
        rule.pickRating("effort-scale", 7)
        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Log))
        rule.waitForIdle()
        rule.waitForIdle()
        assertEquals("on screen: ${rule.screenTexts()}", 1, rule.countOf(finishScreen))
    }

    /** Skipped on first run, then opened from Today: a setup with no profile behind it. */
    @Test
    fun aSetupOpenedFromTodaySurvivesProcessDeath() {
        ctx.setupPrefs().edit().putBoolean(KEY_ONBOARDING_DONE, true).commit()
        launch()
        val cta = hasText(str(R.string.main_setup_prompt_cta)) and hasClickAction()
        rule.waitForNode(cta)
        rule.onNode(cta).scrollClearOfChrome().performClick()
        rule.waitForNode(setupFirstQuestion)
        processDeathAndRestore()
        rule.waitForIdle()
        assertTrue("on screen: ${rule.screenTexts()}", rule.countOf(setupFirstQuestion) > 0)
    }

    private val closeButton get() = hasContentDescription(str(R.string.main_close)) and hasClickAction()

    /** The editor's X returns to where the editor was opened. */
    @Test
    fun closingAnEditorOpenedFromTodayDoesNotOpenTheLogMenu() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        TestClock.offsetMillis += 3 * 3_600_000L // past the midday the logged sets are dated
        val session = checkNotNull(checkNotNull(EventDispatcher.model.value).next_session)
        QaHarness.onAppScope {
            EventDispatcher.exclusive { QaHarness.logPlanItems(session.epoch_day, session.items, firstId = 9_000_000L) }
        }
        val review = hasText(str(R.string.main_session_done_review), substring = true) and hasClickAction()
        rule.waitForNode(review)
        rule.onNode(review).scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("editor-primary"))
        rule.onNode(closeButton).performClick()
        rule.waitForState { rule.countOf(hasTestTag("editor-primary")) == 0 }
        rule.waitForIdle()
        assertEquals("on screen: ${rule.screenTexts()}", 0, rule.countOf(chooserRow))

        // The menu itself offers no finished session to resume, and an editor opened
        // from it still closes back into it.
        rule.openLogChooser()
        assertEquals(0, rule.countOf(hasText(strPrefix(R.string.log_chooser_resume), substring = true)))
        rule.onNode(hasText(str(R.string.main_log_set_title)) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("exercise-search"))
        rule.onNode(closeButton).performClick()
        rule.waitForNode(chooserRow)
    }

    @Test
    fun tappingTheEmptyWeightsHintOpensTheKeypad() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        openFromChooser(R.string.main_log_set_title)
        rule.onNode(hasTestTag("exercise-search")).performTextInput("Curl")
        rule.onNode(hasText(str(R.string.log_add_exercise, "Curl")) and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onNode(hasText(str(R.string.log_hint_enter_weight), substring = true)).performScrollTo().performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(1, rule.countOf(hasTestTag("numeric-keypad")))
    }

    /** "Done for now" asks about the set in the fields; logging it closes the loop on the
     *  session's finish screen. */
    @Test
    fun loggingTheSetFromDoneForNowClosesTheLoop() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        rule.tapEditorPrimary()
        rule.waitForState { todaysSets("Back Squat").size == 1 }
        TestClock.offsetMillis += LoopRepeatGuardMs
        rule.typeWeight("100")
        doneForNowAndLogIt()
        rule.waitForNode(hasTestTag("finish-done"))
        assertEquals("the logger is still open", 0, rule.countOf(hasTestTag("editor-primary")))
        assertEquals(2, todaysSets("Back Squat").size)
    }

    private fun doneForNowAndLogIt() {
        rule.onNode(hasText(str(R.string.log_set_done)) and hasClickAction()).performClick()
        rule.onNode(hasText(str(R.string.log_finish_log_it)) and hasClickAction()).performClick()
    }

    /** The clock of a hold is still running when "Done for now" is tapped. */
    @Test
    fun doneForNowDuringAHoldLogsTheSecondsHeld() {
        QaHarness.seedLog(ctx, listOf(QaHarness.calisthenicsProfile()))
        launch()
        rule.openLoopFor("Dead hang")
        rule.tapEditorPrimary()
        rule.waitForState { todaysSets("Dead hang").size == 1 }
        TestClock.offsetMillis += LoopRepeatGuardMs
        rule.onNode(hasText(str(R.string.log_hold_start)) and hasClickAction()).scrollClearOfChrome().performClick()
        TestClock.offsetMillis += 12_000
        rule.onNode(hasText(str(R.string.log_set_done)) and hasClickAction()).performClick()
        // The hold ended with that tap, not when the question is answered.
        TestClock.offsetMillis += 20_000
        rule.onNode(hasText(str(R.string.log_finish_log_it)) and hasClickAction()).performClick()
        rule.waitForState { todaysSets("Dead hang").size == 2 }
        assertTrue("${todaysSets("Dead hang")}", todaysSets("Dead hang").last().hold_sec in 12..13)
    }

    /** The last set's notice comes once its sheet has closed on the finish screen. */
    @Test
    fun aSetThatCouldNotBeSavedIsReportedOnTheFinishScreen() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(1))))
        launch()
        rule.openLoopFor("Back Squat")
        rule.tapEditorPrimary()
        rule.waitForState { todaysSets("Back Squat").size == 1 }
        TestClock.offsetMillis += LoopRepeatGuardMs
        rule.typeWeight("100")
        val log = QaHarness.logFile(ctx)
        assertTrue(log.setWritable(false, false))
        try {
            doneForNowAndLogIt()
            rule.waitForNode(hasTestTag("finish-done"))
            rule.waitForNode(hasText(str(R.string.main_save_failed)))
            assertEquals("the finish screen is still up", 1, rule.countOf(hasTestTag("finish-done")))
        } finally {
            log.setWritable(true, true)
        }
    }

    /** The tracker takes the place of the menu it was opened from. */
    @Test
    fun theLogMenuDoesNotComeBackAfterTrackRun() {
        QaHarness.seedLog(ctx, listOf(QaHarness.fiveKRunnerProfile()))
        launch()
        rule.openLogChooser()
        rule.onNode(hasText(str(R.string.main_track_run_title)) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.waitForNode(hasText(str(R.string.track_btn_start)), 30_000)
        checkNotNull(activity).get().onBackPressedDispatcher.onBackPressed()
        rule.waitForNode(hasText(str(R.string.main_dest_history)))
        rule.waitForIdle()
        assertEquals("on screen: ${rule.screenTexts()}", 0, rule.countOf(chooserRow))
    }

    /** A run recording with its recovery file, stopped and rated, then the app is killed. */
    private fun killedOnTheFinishScreen() {
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        launch()
        QaHarness.seedRecordingRun()
        ActiveRunStore.begin()
        RunSession.points.value.forEach { ActiveRunStore.append(it, RunSession.isSegmentStart(it)) }
        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Track))
        rule.stopToFinishReview()
        rule.pickRating("effort-scale", 7)
        processDeathAndRestore()
        rule.waitForNode(hasText(str(R.string.main_resume_run_title)))
    }

    @Test
    fun theNextRunDoesNotOpenOnAKilledRunsFinishScreen() {
        killedOnTheFinishScreen()
        rule.onNode(hasText(str(R.string.main_discard)) and hasClickAction()).performClick()
        rule.waitForIdle()
        QaHarness.seedRecordingRun()
        checkNotNull(activity).newIntent(openIntent(ctx, OpenDest.Track))
        rule.waitForNode(hasText(str(R.string.track_btn_stop)) or finishScreen, 30_000)
        assertEquals("on screen: ${rule.screenTexts()}", 0, rule.countOf(finishScreen))
    }

    @Test
    fun aKilledRunThatIsResumedRecordsUnderTheTracker() {
        killedOnTheFinishScreen()
        rule.onNode(hasText(str(R.string.track_action_resume)) and hasClickAction()).performClick()
        rule.waitForNode(hasText(str(R.string.track_btn_stop)) or finishScreen, 30_000)
        assertTrue("the run records", RunSession.tracking.value && !RunSession.paused.value)
        assertEquals("on screen: ${rule.screenTexts()}", 0, rule.countOf(finishScreen))
    }

    /** The disk fills up between the runs of one import: the run the log took is imported,
     *  the other is reported and is not in the app, so its file can be imported again. */
    @Test
    fun anImportTheLogTookInPartReportsTheRestAndCanBeRepeated() {
        val log = QaHarness.logFile(ctx)
        var updates = 0
        QaHarness.freshProcess(object : DurableCore(object : CoreBridge by JniCore {
            override fun update(event: ByteArray): ByteArray? {
                if ("LogRunTrack" in event.decodeToString() && ++updates == 2) log.setWritable(false, false)
                return JniCore.update(event)
            }
        }) {})
        try {
            QaHarness.seedLog(ctx, listOf(QaHarness.fiveKRunnerProfile()))
            launch()
            val files = listOf(runFile("one.gpx", "2026-09-19T07:00:00Z"), runFile("two.gpx", "2026-09-20T07:00:00Z"))
            launchRunImport(files) { ctx.resources }
            val refused = hasText("two.gpx (${str(R.string.import_reason_rejected)})", substring = true)
            rule.waitUntil(30_000) { rule.countOf(refused) > 0 }
            assertEquals("the run that was saved is not reported", 0, rule.countOf(hasText("one.gpx", substring = true)))
            assertEquals("in the app", 1, checkNotNull(EventDispatcher.model.value).runs.size)
            assertEquals("in the log", 1, QaHarness.logLines(ctx).count { "LogRunTrack" in it })

            log.setWritable(true, true)
            launchRunImport(files) { ctx.resources }
            rule.waitForState { checkNotNull(EventDispatcher.model.value).runs.size == 2 }
            assertEquals("in the log", 2, QaHarness.logLines(ctx).count { "LogRunTrack" in it })
        } finally {
            log.setWritable(true, true)
            QaHarness.freshProcess(engine = null)
        }
    }
}
