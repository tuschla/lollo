package app.milestone

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.zone.ZoneRulesProvider
import kotlinx.datetime.TimeZoneContext
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Local time on Android against java.time itself, whose rules it used before
 * kotlinx-datetime 0.9: every zone of the tz database around each of its clock changes
 * from 2020 to 2037, and the device's own zone for every id the platform knows.
 */
class LocalTimeJvmParityTest {
    @Test
    fun everyZoneReadsItsChangesAsJavaTimeDoes() {
        val from = LocalDateTime.of(2020, 1, 1, 0, 0).toInstant(ZoneOffset.UTC)
        val until = LocalDateTime.of(2037, 12, 31, 0, 0).toInstant(ZoneOffset.UTC)
        var changes = 0
        for (id in ZoneRulesProvider.getAvailableZoneIds()) {
            val platform = ZoneId.of(id)
            val zone = TimeZoneContext.System.get(id)
            assertEquals(id, zone.id)
            var change = platform.rules.nextTransition(from)
            while (change != null && change.instant < until) {
                changes++
                val at = change.instant.epochSecond
                for (sec in listOf(at - 1, at, at + 1)) {
                    assertEquals("$id offset at $sec", platform.rules.getOffset(Instant.ofEpochSecond(sec)).totalSeconds.toLong(), utcOffsetSec(sec, zone))
                    assertEquals("$id day at $sec", Instant.ofEpochSecond(sec).atZone(platform).toLocalDate().toEpochDay(), localEpochDay(sec, zone))
                }
                for (day in change.dateTimeBefore.toLocalDate().let { listOf(it.minusDays(1), it, it.plusDays(1)) }) {
                    val start = day.atStartOfDay(platform).toEpochSecond()
                    assertEquals("$id start of $day", start * 1000, nextLocalMidnightMillis(day.minusDays(1).atTime(12, 0).atZone(platform).toInstant().toEpochMilli(), zone))
                }
                for (shift in -120L..120L step 15) {
                    val local = change.dateTimeBefore.plusMinutes(shift)
                    val fire = SessionReminder.fireMillis(local.toLocalDate().toEpochDay(), local.hour * 60 + local.minute, zone)
                    assertEquals("$id $local", local.withSecond(0).atZone(platform).toInstant().toEpochMilli(), fire)
                }
                change = platform.rules.nextTransition(change.instant)
            }
        }
        assertEquals("the database has clock changes", true, changes > 1_000)
    }

    @Test
    fun theDeviceZoneIsJavaTimesForEveryPlatformId() {
        val saved = java.util.TimeZone.getDefault()
        try {
            for (id in java.util.TimeZone.getAvailableIDs() + "GMT+02:30" + "GMT-11:00") {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(id))
                assertEquals(id, ZoneId.systemDefault().id, deviceTimeZone().id)
            }
        } finally {
            java.util.TimeZone.setDefault(saved)
        }
    }
}
