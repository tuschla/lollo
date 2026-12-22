package app.milestone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.datetime.TimeZone
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.timeIntervalSince1970
import platform.UserNotifications.UNCalendarNotificationTrigger

class IosReminderTest {
    /** The trigger's date does not depend on the phone's calendar: the components
     *  name the Gregorian one their year is in. */
    @Test
    fun theReminderFiresOnTheGregorianDay() {
        val day = todayEpochDay() + 2
        val minute = SessionReminder.DEFAULT_MINUTE_OF_DAY
        val components = reminderComponents(day, minute)
        assertEquals(NSCalendarIdentifierGregorian, components.calendar?.calendarIdentifier)
        val trigger = UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(components, repeats = false)
        val next = assertNotNull(trigger.nextTriggerDate(), "the reminder is still to come")
        assertEquals(SessionReminder.fireMillis(day, minute, TimeZone.currentSystemDefault()), (next.timeIntervalSince1970 * 1000).toLong())
    }
}
