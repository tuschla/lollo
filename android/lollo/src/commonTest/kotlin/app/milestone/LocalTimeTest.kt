package app.milestone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext

/**
 * Local days, times and offsets where the clocks change, on both platforms. Every
 * expected instant is worked out by hand in UTC from the zone's published offsets (tz
 * database), so a new kotlinx-datetime that reads a change another way fails here.
 * The reminder's and the midnight tick's cases are in [ReminderClockTest].
 */
class LocalTimeTest {
    private fun sec(utc: String) = Instant.parse(utc).epochSeconds
    private fun day(date: String) = LocalDate.parse(date).toEpochDays()
    private fun zone(id: String) = TimeZoneContext.System.get(id)

    @Test
    fun aDayStartsAtItsFirstInstant() {
        val berlin = zone("Europe/Berlin")
        // The 23-hour and the 25-hour day, and the first half hour after the latter.
        assertEquals(sec("2026-03-28T23:00:00Z"), localDayStartSec(sec("2026-03-29T10:00:00Z"), berlin))
        assertEquals(sec("2026-10-24T22:00:00Z"), localDayStartSec(sec("2026-10-25T22:59:59Z"), berlin))
        assertEquals(sec("2026-10-25T23:00:00Z"), localDayStartSec(sec("2026-10-25T23:30:00Z"), berlin))
        // Havana skips 2026-03-08 00:00 (-05:00 -> -04:00): the day starts at 01:00.
        val havana = zone("America/Havana")
        assertEquals(sec("2026-03-08T05:00:00Z"), localDayStartSec(sec("2026-03-08T12:00:00Z"), havana))
        // It falls back at 01:00 -04:00 on 2026-11-01, so midnight comes twice (04:00Z and
        // 05:00Z): the day starts at the first, also when asked from the repeated hour.
        assertEquals(sec("2026-11-01T04:00:00Z"), localDayStartSec(sec("2026-11-01T04:30:00Z"), havana))
        assertEquals(sec("2026-11-01T04:00:00Z"), localDayStartSec(sec("2026-11-01T05:30:00Z"), havana))
        // A quarter-hour offset (+05:45).
        assertEquals(sec("2026-05-31T18:15:00Z"), localDayStartSec(sec("2026-06-01T00:00:00Z"), zone("Asia/Kathmandu")))
    }

    /** Samoa crossed the date line (-10:00 -> +14:00) after 2011-12-29: the 30th has no
     *  hour, so it starts and ends where the 31st starts. */
    @Test
    fun aDayTheZoneSkippedIsEmpty() {
        val apia = zone("Pacific/Apia")
        assertEquals(day("2011-12-29"), localEpochDay(sec("2011-12-30T09:59:59Z"), apia))
        assertEquals(day("2011-12-31"), localEpochDay(sec("2011-12-30T10:00:00Z"), apia))
        assertEquals(sec("2011-12-30T10:00:00Z") * 1000, nextLocalMidnightMillis(sec("2011-12-29T22:00:00Z") * 1000, apia))
        assertEquals(sec("2011-12-30T10:00:00Z"), localDayStartSec(sec("2011-12-30T22:00:00Z"), apia))
        // Noon of the missing day moves on by the 24 hours that are missing.
        assertEquals(sec("2011-12-30T22:00:00Z"), planDayObservedAt(day("2011-12-30"), apia))
    }

    @Test
    fun theLocalDayChangesAtMidnight() {
        val berlin = zone("Europe/Berlin")
        assertEquals(day("2026-03-28"), localEpochDay(sec("2026-03-28T22:59:59Z"), berlin))
        assertEquals(day("2026-03-29"), localEpochDay(sec("2026-03-28T23:00:00Z"), berlin))
        assertEquals(day("2026-10-25"), localEpochDay(sec("2026-10-25T22:59:59Z"), berlin))
        assertEquals(day("2026-10-26"), localEpochDay(sec("2026-10-25T23:00:00Z"), berlin))
        // Before 1970, and the millisecond before a midnight.
        assertEquals(-1L, localEpochDay(-1L, TimeZone.UTC))
        assertEquals(-1L, localEpochDayAtMillis(-1L, TimeZone.UTC))
        assertEquals(0L, localEpochDay(-1L, zone("Asia/Tokyo")))
    }

    @Test
    fun noonOfAPlanDayFollowsTheOffsetOfThatDay() {
        val berlin = zone("Europe/Berlin")
        assertEquals(sec("2026-03-28T11:00:00Z"), planDayObservedAt(day("2026-03-28"), berlin))
        assertEquals(sec("2026-03-29T10:00:00Z"), planDayObservedAt(day("2026-03-29"), berlin))
        assertEquals(sec("2026-10-25T11:00:00Z"), planDayObservedAt(day("2026-10-25"), berlin))
    }

    /** A run keeps the UTC offset its start had, to the second of a change. */
    @Test
    fun aRunsUtcOffsetIsTheOneAtItsStart() {
        val berlin = zone("Europe/Berlin")
        assertEquals(3_600L, utcOffsetSec(sec("2026-03-29T00:59:59Z"), berlin))
        assertEquals(7_200L, utcOffsetSec(sec("2026-03-29T01:00:00Z"), berlin))
        assertEquals(7_200L, utcOffsetSec(sec("2026-10-25T00:59:59Z"), berlin))
        assertEquals(3_600L, utcOffsetSec(sec("2026-10-25T01:00:00Z"), berlin))
        assertEquals(20_700L, utcOffsetSec(sec("2026-06-01T00:00:00Z"), zone("Asia/Kathmandu")))
        assertEquals(-12_600L, utcOffsetSec(sec("2026-01-15T12:00:00Z"), zone("America/St_Johns")))
        // Lord Howe moves by half an hour: +11:00 -> +10:30 on 2026-04-04T15:00Z.
        assertEquals(39_600L, utcOffsetSec(sec("2026-04-04T14:59:59Z"), zone("Australia/Lord_Howe")))
        assertEquals(37_800L, utcOffsetSec(sec("2026-04-04T15:00:00Z"), zone("Australia/Lord_Howe")))
    }

    /** The widget snapshot stores a zone's id and is dropped under another one, so an id
     *  reads back as it was written. */
    @Test
    fun aZoneKeepsItsIdAndOffset() {
        val winter = sec("2026-01-15T12:00:00Z")
        val cases = listOf(
            Triple("UTC", "UTC", 0L),
            Triple("GMT", "GMT", 0L),
            Triple("Z", "Z", 0L),
            Triple("Etc/UTC", "Etc/UTC", 0L),
            Triple("Etc/GMT-2", "Etc/GMT-2", 7_200L),
            Triple("GMT+02:00", "GMT+02:00", 7_200L),
            Triple("GMT-3", "GMT-03:00", -10_800L),
            Triple("+05:30", "+05:30", 19_800L),
            Triple("Europe/Berlin", "Europe/Berlin", 3_600L),
            Triple("Asia/Calcutta", "Asia/Calcutta", 19_800L),
        )
        for ((given, id, offset) in cases) {
            assertEquals(id, zone(given).id, given)
            assertEquals(offset, utcOffsetSec(winter, zone(given)), given)
            assertEquals(zone(given), zone(id), given)
        }
    }

    @Test
    fun anUnknownZoneIdIsRefused() {
        for (id in listOf("", "Mars/Olympus", "Europe", "GMT+19", "+25:00")) {
            assertFailsWith<IllegalTimeZoneException>(id) { zone(id) }
        }
    }
}
