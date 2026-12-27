package app.milestone.qa

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import app.milestone.LoopRepeatGuardMs
import app.milestone.EventDispatcher
import app.milestone.R
import app.milestone.RestAlarm
import app.milestone.TestClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/**
 * The set loop's notice about the rest-done alert over the real core (SDK 34, exact
 * alarms not allowed, as on a new Android 14+ install): it shows after the first
 * logged set starts a rest, "Dismiss" ends it for good, and "Allow exact alarms"
 * opens the system screen for this app. While notifications are not allowed either it
 * asks for those.
 */
@RunWith(RobolectricTestRunner::class)
class ExactAlarmNoticeTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val notice = hasTestTag("exact-alarm-notice")
    private val notificationsNotice = hasTestTag("notifications-notice")

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
    }

    @After
    fun tearDown() = QaHarness.teardown()

    private fun open(node: SemanticsMatcher = notice) {
        rule.onNode(node).performClick()
        rule.waitForIdle()
    }

    private fun noticeShown(node: SemanticsMatcher = notice) = rule.onAllNodes(node).fetchSemanticsNodes().isNotEmpty()

    /** Open today's first plan item in the set loop; returns its planned set count. */
    private fun openLoop(): Int {
        QaHarness.seedLog(
            ctx,
            listOf(
                QaHarness.strengthProfile(),
                QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(6)),
                QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(4)),
            ),
        )
        rule.launchApp()
        val first = EventDispatcher.model.value!!.next_session!!.items.first { it.exercise.isNotEmpty() }
        rule.openLoopFor(first.exercise)
        return first.sets
    }

    private fun logSet(n: Int, of: Int) {
        // A later set comes after the loop's double-tap guard.
        if (n > 1) TestClock.offsetMillis += LoopRepeatGuardMs
        rule.tapEditorPrimary()
        rule.waitForNode(hasText(str(R.string.log_set_header_n_of_n, n + 1, of)))
        assertNotNull("the set started a rest", RestAlarm.running.value)
        rule.waitForIdle()
    }

    @Test
    fun shownAfterTheFirstRestAndNotAgainOnceDismissed() {
        val sets = openLoop()
        assertEquals("no notice before a rest", false, noticeShown())
        logSet(1, sets)
        assertEquals("notice after the first rest", true, noticeShown())
        rule.onNode(notice and hasText(str(R.string.log_exact_alarm_short))).assertExists()
        open()
        rule.onNode(hasText(str(R.string.log_exact_alarm_caption))).assertExists()
        rule.onNode(hasText(str(R.string.log_exact_alarm_dismiss)) and hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals("gone once dismissed", false, noticeShown())
        logSet(2, sets)
        assertEquals("not shown again", false, noticeShown())
    }

    /** The notice stands in another part of the editor in landscape, so its open
     *  dialog went with a rotation and came back with the next one, over whatever was
     *  open by then (RandomUiWalkTest.milesAndPounds, "2 dialogs open at once"). */
    @Test
    fun theOpenNoticeDoesNotComeBackAfterTwoRotations() {
        fun rotate(qualifiers: String) {
            RuntimeEnvironment.setQualifiers(qualifiers)
            checkNotNull(lastScenario).recreate()
            rule.waitForNode(notice)
            rule.waitForIdle()
        }
        val caption = hasText(str(R.string.log_exact_alarm_caption))
        logSet(1, openLoop())
        rotate("w891dp-h411dp-land-xxhdpi")
        open()
        rule.onNode(caption).assertExists()
        rotate("w411dp-h891dp-port-xxhdpi")
        rule.onAllNodes(caption).assertCountEquals(0)
        rotate("w891dp-h411dp-land-xxhdpi")
        rule.onAllNodes(caption).assertCountEquals(0)
    }

    @Test
    fun allowOpensTheSystemScreenForThisApp() {
        val sets = openLoop()
        logSet(1, sets)
        open()
        rule.onNode(hasText(str(R.string.log_exact_alarm_allow)) and hasClickAction()).performClick()
        rule.waitForIdle()
        val started = shadowOf(ctx as Application).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, started.action)
        assertEquals("package:${ctx.packageName}", started.dataString)
        assertEquals("gone once used", false, noticeShown())
    }

    /** A new Android 13+ install, notifications not allowed: no rest-done alert can
     *  show, so the loop asks for notifications and says nothing of exact alarms. */
    @Test
    fun withoutNotificationsTheLoopAsksForThemInstead() {
        shadowOf(ctx as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val sets = openLoop()
        logSet(1, sets)
        assertEquals("notice about exact alarms", false, noticeShown())
        assertEquals("notice about notifications", true, noticeShown(notificationsNotice))
    }

    /** The action opens the system prompt; answered "no" for good, it opens the app's
     *  notification settings, and the notice goes once they allow notifications. */
    @Test
    fun allowNotificationsAsksTheSystemThenOpensTheSettings() {
        shadowOf(ctx as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        logSet(1, openLoop())
        open(notificationsNotice)
        rule.onNode(hasText(str(R.string.log_rest_notifications_allow)) and hasClickAction()).performClick()
        rule.waitForIdle()
        lastScenario!!.onActivity { activity ->
            val asked = checkNotNull(shadowOf(activity).lastRequestedPermission) { "no system prompt" }
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())
            activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
        }
        rule.waitForIdle()
        assertEquals("not allowed yet", true, noticeShown(notificationsNotice))
        open(notificationsNotice)
        rule.onNode(hasText(str(R.string.reminder_open_settings)) and hasClickAction()).performClick()
        rule.waitForIdle()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(ctx as Application).nextStartedActivity.action)

        lastScenario!!.moveToState(Lifecycle.State.STARTED)
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        lastScenario!!.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
        assertEquals("gone once allowed", false, noticeShown(notificationsNotice))
    }
}
