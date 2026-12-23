package app.milestone

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * The rest-end alarm is a system alarm with a broadcast PendingIntent to
 * [RestEndReceiver], so the rest-done alert comes after the app is frozen or its
 * process is gone: exact while exact alarms are allowed (always below Android 12),
 * inexact otherwise; one alarm per rest, replaced by the next rest and removed
 * with the rest. Without exact alarms the set loop's notice asks once. Runs on
 * the shared SDK 34 config (exact alarms need the user's grant there) unless a
 * test pins another SDK.
 */
@RunWith(RobolectricTestRunner::class)
class RestAlarmDeliveryTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val am get() = app.getSystemService(AlarmManager::class.java)

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        resetRest(app)
    }

    @After
    fun tearDown() = resetRest(app)

    private fun posted() = postedRest(app)
    private fun title(n: Notification?) = n?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
    private val resting get() = app.getString(R.string.log_rest_notif_title, "Back squat")
    private val restDone get() = app.getString(R.string.log_rest_notif_done_title)
    private fun alarm() = shadowOf(am).scheduledAlarms.single()
    private fun deliver(intent: Intent) = RestEndReceiver().onReceive(app, intent)

    private fun assertRestEndAlarm(a: ShadowAlarmManager.ScheduledAlarm, before: Long, after: Long, restSec: Int) {
        assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, a.type)
        assertTrue("trigger ${a.triggerAtTime} is the rest end", a.triggerAtTime in (before + restSec * 1000L)..(after + restSec * 1000L))
        assertTrue("allowed while idle", a.isAllowWhileIdle)
        val op = shadowOf(a.operation)
        assertTrue(op.isBroadcastIntent)
        assertTrue("immutable", op.flags and PendingIntent.FLAG_IMMUTABLE != 0)
        assertEquals(RestEndReceiver::class.java.name, op.savedIntent.component?.className)
        assertEquals(RestAlarmPlatform.ACTION_REST_END, op.savedIntent.action)
    }

    @Test
    fun withExactAlarmsAllowedTheAlarmIsExact() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val before = SystemClock.elapsedRealtime()
        RestAlarm.schedule(app, 90, "Back squat")
        val a = alarm()
        assertRestEndAlarm(a, before, SystemClock.elapsedRealtime(), 90)
        assertEquals("exact", ShadowAlarmManager.WINDOW_EXACT, a.windowLengthMs)
        assertNull("no notice", RestAlarm.notice.value)
    }

    @Test
    fun withoutExactAlarmsTheAlarmIsInexactButStillSet() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val before = SystemClock.elapsedRealtime()
        RestAlarm.schedule(app, 90, "Back squat")
        val a = alarm()
        assertRestEndAlarm(a, before, SystemClock.elapsedRealtime(), 90)
        assertEquals("inexact", ShadowAlarmManager.WINDOW_HEURISTIC, a.windowLengthMs)
        assertEquals("the loop's notice asks", RestNotice.LateAlarm, RestAlarm.notice.value)
    }

    /** Below Android 12 exact alarms need no grant. */
    @Test
    @Config(sdk = [30])
    fun belowAndroid12TheAlarmIsExactWithoutAGrant() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val before = SystemClock.elapsedRealtime()
        RestAlarm.schedule(app, 90, "Back squat")
        val a = alarm()
        assertRestEndAlarm(a, before, SystemClock.elapsedRealtime(), 90)
        assertEquals("exact", ShadowAlarmManager.WINDOW_EXACT, a.windowLengthMs)
        assertNull("no notice", RestAlarm.notice.value)
    }

    /** The process that scheduled the rest is gone when the alarm fires: the
     *  receiver, in a fresh process with only the saved rest, replaces the
     *  countdown with the rest-done alert naming the next set's exercise. */
    @Test
    fun aFreshProcessPostsTheDoneAlertInPlaceOfTheCountdown() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val restAlert = AppSettings.restAlert.value
        AppSettings.setRestAlert(app, false)
        try {
            RestAlarm.schedule(app, 90, "Back squat")
            RestAlarm.setNextSet(app, RestNextSet("Bench press", "Set 1 of 3"))
            assertEquals(resting, title(posted()))
            val fired = restEndBroadcast(app)

            AppRuntime.resetForTest(clock = TestClock)
            deliver(fired)

            val n = posted()!!
            assertEquals(restDone, title(n))
            assertEquals(app.getString(R.string.log_rest_notif_done_body, "Bench press"), n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertEquals("not ongoing", 0, n.flags and Notification.FLAG_ONGOING_EVENT)
            assertFalse("no chronometer", n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            assertEquals("the countdown is gone", 1, shadowOf(nm).allNotifications.size)
            assertEquals(RestAlarmPlatform.CHANNEL_DONE, n.channelId)
            // The saved "Rest timer alert" off is read in the fresh process.
            assertFalse(AppSettings.restAlert.value)

            nm.cancelAll()
            deliver(fired)
            assertNull(posted())
        } finally {
            AppSettings.setRestAlert(app, restAlert)
        }
    }

    /** The app swiped away mid-rest and opened again: the rest runs on, in the app and
     *  outside, with one alarm at the same moment, and its alert still names the next set. */
    @Test
    fun aRestartShowsTheRunningRestWithItsAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val before = SystemClock.elapsedRealtime()
        RestAlarm.schedule(app, 90, "Back squat")
        RestAlarm.setNextSet(app, RestNextSet("Bench press", "Set 1 of 3"))
        val run = RestAlarm.running.value
        nm.cancelAll()

        restart()

        assertEquals(run, RestAlarm.running.value)
        assertTrue("same rest end", alarm().triggerAtTime in (before + 89_000L)..(SystemClock.elapsedRealtime() + 90_000L))
        val n = posted()!!
        assertEquals(resting, title(n))
        assertEquals(
            countdownText(app.resources, "Back squat", RestNextSet("Bench press", "Set 1 of 3")),
            n.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        fireRestEnd(app)
        assertEquals(app.getString(R.string.log_rest_notif_done_body, "Bench press"), posted()!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun aRestartShowsNoRestThatIsOverOrCancelled() {
        RestAlarm.schedule(app, 90, "Back squat")
        TestClock.offsetMillis += 91_000L
        try {
            restart()
            assertNull(RestAlarm.running.value)
            RestAlarm.schedule(app, 90, "Back squat")
            RestAlarm.cancel(app)
            restart()
            assertNull(RestAlarm.running.value)
        } finally {
            TestClock.offsetMillis -= 91_000L
        }
    }

    /** A countdown the user swiped away does not come back with the app. */
    @Test
    fun aRestartLeavesADismissedCountdownAway() {
        RestAlarm.schedule(app, 90, "Back squat")
        RestDismissReceiver().onReceive(app, Intent().putExtra(RestAlarmPlatform.EXTRA_REST_START, RestAlarm.running.value!!.startMillis))
        assertNull(posted())
        restart()
        assertNull(posted())
        assertEquals("Back squat", RestAlarm.running.value?.exercise)
    }

    private fun restart() {
        AppRuntime.resetForTest(clock = TestClock)
        AppRuntime.start(app)
    }

    /** After the session's last set the loop's primary is FinishSession, so it
     *  reports no next set: the rest-done alert names none. */
    @Test
    fun restDoneAfterTheLastSetPromisesNoNextSet() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        RestAlarm.schedule(app, 90, "Back squat")
        RestAlarm.setNextSet(app, restNextSet(app.resources, LoopPrimary.FinishSession, "Back squat", null, null, 5, null))
        RestAlarm.setInAppVisible(app, false)
        fireRestEnd(app)

        val n = posted()!!
        assertEquals(restDone, title(n))
        assertNull("no next set follows the session's last set", n.extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    /** The countdown's timeout is the rest end, as is the exact alarm, so the
     *  system can remove the countdown's id just after the alert is posted: the
     *  alert has its own id and stays. */
    @Test
    fun theCountdownsTimeoutAtTheRestEndLeavesTheDoneAlert() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        RestAlarm.schedule(app, 90, "Back squat")
        assertEquals(resting, title(shadowOf(nm).getNotification(AndroidIds.REST_COUNTDOWN_NOTIFICATION)))
        fireRestEnd(app)
        assertNull("the countdown is taken down explicitly", shadowOf(nm).getNotification(AndroidIds.REST_COUNTDOWN_NOTIFICATION))

        // The countdown's setTimeoutAfter fires: the system cancels its id.
        nm.cancel(AndroidIds.REST_COUNTDOWN_NOTIFICATION)

        assertEquals(restDone, title(shadowOf(nm).getNotification(AndroidIds.REST_DONE_NOTIFICATION)))
        assertEquals(1, shadowOf(nm).allNotifications.size)
        RestAlarm.cancel(app)
        assertEquals(0, shadowOf(nm).allNotifications.size)
    }

    @Test
    fun cancelRemovesTheAlarmAndItsBroadcastDoesNothing() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        RestAlarm.schedule(app, 90, "Back squat")
        val fired = restEndBroadcast(app)
        RestAlarm.cancel(app)
        assertTrue(shadowOf(am).scheduledAlarms.isEmpty())
        deliver(fired)
        assertNull(posted())
    }

    /** A new rest replaces the alarm (same PendingIntent); the old rest's
     *  broadcast, if it was already on its way, does nothing. */
    @Test
    fun aNewRestReplacesTheAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        RestAlarm.schedule(app, 90, "Back squat")
        val first = restEndBroadcast(app)
        TestClock.offsetMillis += 5_000L
        try {
            val before = SystemClock.elapsedRealtime()
            RestAlarm.schedule(app, 60, "Back squat")
            val a = alarm()
            assertRestEndAlarm(a, before, SystemClock.elapsedRealtime(), 60)
            deliver(first)
            assertEquals("still counting down", resting, title(posted()))
            fireRestEnd(app)
            assertEquals(restDone, title(posted()))
        } finally {
            TestClock.offsetMillis -= 5_000L
        }
    }

    @Test
    fun anotherBroadcastIsIgnored() {
        RestAlarm.schedule(app, 90, "Back squat")
        deliver(Intent(app, RestEndReceiver::class.java).putExtra(RestAlarmPlatform.EXTRA_REST_START, RestAlarm.running.value!!.startMillis))
        assertEquals(resting, title(posted()))
    }

    @Test
    fun theNoticeIsShownOnceAndStaysDismissed() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        RestAlarm.schedule(app, 90, "Back squat")
        assertEquals(RestNotice.LateAlarm, RestAlarm.notice.value)
        RestAlarm.dismissNotice(app)
        assertNull(RestAlarm.notice.value)
        RestAlarm.schedule(app, 90, "Back squat")
        assertNull("not again", RestAlarm.notice.value)
        AppRuntime.resetForTest(clock = TestClock)
        RestAlarm.schedule(app, 90, "Back squat")
        assertNull("not after a restart", RestAlarm.notice.value)
        assertEquals("the alarm is still set, inexact", ShadowAlarmManager.WINDOW_HEURISTIC, alarm().windowLengthMs)
    }

    /** Back from the system screen with exact alarms allowed: the notice goes and
     *  the running rest's alarm becomes exact, still at the rest end. */
    @Test
    fun aGrantSeenOnResumeMakesTheRunningRestExact() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val before = SystemClock.elapsedRealtime()
        RestAlarm.schedule(app, 90, "Back squat")
        val after = SystemClock.elapsedRealtime()
        RestAlarm.recheckGrants(app)
        assertEquals("still not allowed: the notice stays", RestNotice.LateAlarm, RestAlarm.notice.value)
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, alarm().windowLengthMs)

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        RestAlarm.recheckGrants(app)
        assertNull(RestAlarm.notice.value)
        val a = alarm()
        assertEquals("exact", ShadowAlarmManager.WINDOW_EXACT, a.windowLengthMs)
        assertTrue("same rest end", a.triggerAtTime in (before + 89_000L)..(after + 90_000L))
    }

    /** Notifications not allowed and exact alarms not either: the notice is about
     *  notifications, since no alert comes. Once they are allowed it goes, the running
     *  rest's end alerts, and the next rest asks about exact alarms. */
    @Test
    fun withoutNotificationsTheNoticeAsksForThemFirst() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        RestAlarm.schedule(app, 90, "Back squat")
        assertEquals(RestNotice.NotificationsOff, RestAlarm.notice.value)
        RestAlarm.recheckGrants(app)
        assertEquals("still not allowed", RestNotice.NotificationsOff, RestAlarm.notice.value)

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        RestAlarm.recheckGrants(app)
        assertNull(RestAlarm.notice.value)
        fireRestEnd(app)
        assertEquals(restDone, title(posted()))
        RestAlarm.schedule(app, 90, "Back squat")
        assertEquals(RestNotice.LateAlarm, RestAlarm.notice.value)
    }

    /** Dismissed, neither notice shows: a late alert is not worth a word when none comes. */
    @Test
    fun theNotificationsNoticeStaysDismissed() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        RestAlarm.schedule(app, 90, "Back squat")
        RestAlarm.dismissNotice(app)
        AppRuntime.resetForTest(clock = TestClock)
        RestAlarm.schedule(app, 90, "Back squat")
        assertNull(RestAlarm.notice.value)
    }

    /** iOS asks for notifications as the rest starts and hears the answer later: the
     *  notice follows the answer, and only while a rest runs. */
    @Test
    fun theNoticeFollowsAnAnswerThatComesDuringTheRest() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        RestAlarm.schedule(app, 90, "Back squat")
        assertNull("nothing is known yet", RestAlarm.notice.value)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        RestAlarm.onNotificationsAnswered(app)
        assertEquals(RestNotice.NotificationsOff, RestAlarm.notice.value)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        RestAlarm.onNotificationsAnswered(app)
        assertNull("allowed after all", RestAlarm.notice.value)

        RestAlarm.cancel(app)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        RestAlarm.onNotificationsAnswered(app)
        assertNull("no rest, nothing to miss", RestAlarm.notice.value)
    }
}
