package app.milestone.qa

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ApplicationProvider
import app.milestone.ActiveRunStore
import app.milestone.AppFileNames
import app.milestone.AppRuntime
import app.milestone.AppSettings
import app.milestone.AppTheme
import app.milestone.EventDispatcher
import app.milestone.ModalityStash
import app.milestone.OpenDest
import app.milestone.R
import app.milestone.REPO_ROOT
import app.milestone.RestRun
import app.milestone.RunSession
import app.milestone.SavedRest
import app.milestone.SessionReminder
import app.milestone.deviceStore
import app.milestone.openIntent
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.w3c.dom.Element

/**
 * The first start on a new phone that got its data in a phone-to-phone transfer: the
 * files `data_extraction_rules.xml` names for it, and nothing else of the old phone.
 * Android's own copying is not part of this; the rules are read as it reads them.
 */
@RunWith(RobolectricTestRunner::class)
class PhoneTransferTest {

    @get:Rule
    val rule = createAppComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    private val stores = listOf(
        AppFileNames.SETTINGS_STORE, AppFileNames.SETUP_STORE, AppFileNames.DEVICE_STORE, AppFileNames.MODALITY_STORE,
        AppFileNames.RUN_LEVEL_STORE, AppFileNames.REMINDER_STORE, AppFileNames.REST_STORE,
    )

    private fun prefs(store: String) = ctx.getSharedPreferences(store, Context.MODE_PRIVATE)

    private fun clean() {
        QaHarness.reset(ctx)
        QaHarness.clearSidecar(ctx)
        stores.forEach { prefs(it).edit().clear().commit() }
    }

    @Before
    fun setUp() = clean()

    @After
    fun tearDown() {
        QaHarness.teardown()
        RunSession.reset()
        clean()
        QaHarness.freshProcess()
    }

    private fun transferred(): Set<String> {
        val xml = File(REPO_ROOT, "android/lollo/src/androidMain/res/xml/data_extraction_rules.xml")
        val section = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml).getElementsByTagName("device-transfer").item(0) as Element
        val rules = section.getElementsByTagName("include")
        return (0 until rules.length).map { (rules.item(it) as Element).getAttribute("path") }.toSet()
    }

    /** The old phone's data as the new phone gets it, in a new process without its grants. */
    private fun moveToNewPhone() {
        QaHarness.killProcess()
        val moved = transferred()
        ctx.filesDir.listFiles().orEmpty().filter { it.isFile && it.name !in moved }.forEach { it.delete() }
        stores.filter { "$it.xml" !in moved }.forEach { prefs(it).edit().clear().commit() }
        shadowOf(ctx as Application).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
        )
    }

    private val history = listOf(
        QaHarness.hybridFiveKProfile(),
        QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(2)),
        QaHarness.loggedRun(QaHarness.daysAgoAtMidday(1)),
    )

    private fun oldPhone() {
        QaHarness.seedLog(ctx, history)
        AppRuntime.start(ctx)
        AppSettings.setTheme(ctx, AppTheme.Iris)
        ModalityStash.stashRun(ctx, QaHarness.fiveKRunnerProfile())
        SessionReminder.setMinuteOfDay(ctx, 6 * 60)
        ctx.deviceStore().edit { putBoolean("run_location_asked", true) }
        SavedRest.write(ctx, RestRun(1L, 2L, "Back Squat"))
        QaHarness.seedRecordingRun()
        ActiveRunStore.begin()
        RunSession.points.value.forEach { ActiveRunStore.append(it, RunSession.isSegmentStart(it)) }
    }

    private fun assertHistoryMoved() {
        val vm = checkNotNull(EventDispatcher.model.value)
        assertNotNull("profile", vm.profile)
        assertNotNull("plan", vm.program)
        assertEquals("sets", 1, vm.lifts.size)
        assertEquals("runs", 1, vm.runs.size)
        assertEquals("no guided setup", 0, rule.countOf(hasText(str(R.string.setup_step_train_q))))
    }

    @Test
    fun theNewPhoneStartsWithTheLogTheProfileAndTheSettings() {
        oldPhone()
        moveToNewPhone()
        rule.launchApp()
        assertHistoryMoved()
        assertEquals(AppTheme.Iris, AppSettings.theme.value)
        assertEquals("the answers of a side switched off", 4, ModalityStash.run(ctx)?.days)
        assertEquals(6 * 60, SessionReminder.setting(ctx).minuteOfDay)

        // What belongs to the old phone stayed there.
        assertNull("its rest", SavedRest.read(ctx))
        assertFalse("its recording", File(ctx.filesDir, AppFileNames.ACTIVE_RUN).exists())
        assertEquals(0, rule.countOf(hasText(str(R.string.main_resume_run_title))))
        QaHarness.teardown()
        lastScenario = launchMain(openIntent(ctx, OpenDest.Track))
        // The prompt this phone never showed is asked for, not declared blocked.
        rule.waitForNode(hasText(str(R.string.track_perm_rationale)))
    }

    @Test
    fun aLogCopiedMidLineStartsWithEveryWholeEntry() {
        oldPhone()
        QaHarness.logFile(ctx).appendText("{\"LogSet\":{\"exercise\":\"Back Sq")
        moveToNewPhone()
        rule.launchApp()
        assertHistoryMoved()
        assertTrue("the torn line is gone", QaHarness.logFile(ctx).readText().let { it.endsWith("\n") && "Back Sq\n" !in it })
        // The next entry gets its own line.
        QaHarness.reboot(ctx)
        val sent = app.milestone.Core.send(QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(0)))
        assertTrue(sent.persisted)
        assertEquals(2, QaHarness.reboot(ctx).view.lifts.size)
    }

    /** Copied between the two renames of a data import, the log is only the .bak. */
    @Test
    fun aLogCopiedMidImportIsPutBack() {
        oldPhone()
        val log = QaHarness.logFile(ctx)
        assertTrue(log.renameTo(File(log.path + AppFileNames.BAK_SUFFIX)))
        moveToNewPhone()
        rule.launchApp()
        assertHistoryMoved()
    }
}
