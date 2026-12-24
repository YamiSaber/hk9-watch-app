package com.hk9.watch

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Calendar
import java.util.TimeZone

/** Readings keep their real moment when the phone's time zone changes. */
class WatchClockTest {
    private val before = TimeZone.getDefault()
    @After fun restore() = TimeZone.setDefault(before)

    private fun at(s: String) = Instant.parse(s).toEpochMilli()
    private fun phone(zone: String) = TimeZone.setDefault(TimeZone.getTimeZone(zone))
    /** A stamp as the app reads it from the watch: clock time, in the phone's zone. */
    private fun stamp(s: String): Calendar { val (d, t) = s.split(' '); val (y, m, day) = d.split('-').map { it.toInt() }
        val (h, mi) = t.split(':').map { it.toInt() }
        return Calendar.getInstance().apply { clear(); set(y, m - 1, day, h, mi) } }
    private fun wall(c: Calendar) = "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    private val none: (Long) -> Boolean = { false }

    @Test fun withoutAChangeEverythingStaysAsBefore() {
        phone("Europe/Berlin")
        val now = at("2026-06-10T10:00:00Z")
        val c = WatchClock(); val s = stamp("2026-06-10 11:30")
        assertEquals(s.timeInMillis, c.moment(s, now, none))
        assertTrue(c.set(now)); assertFalse(c.set(now + 1)); assertFalse(c.outdated(now))
        assertEquals(s.timeInMillis, c.moment(s, now, none))
        assertEquals("11:00", wall(c.askFrom(at("2026-06-10T09:00:00Z"))))
    }

    @Test fun flyingEastSkipsAndShiftsNothing() {
        phone("UTC")
        val c = WatchClock(); c.set(at("2026-06-10T08:00:00Z"))
        phone("Asia/Dubai")                                            // +4, landed at 12:20 UTC = 16:20
        val landed = at("2026-06-10T12:20:00Z")
        assertTrue(c.outdated(landed)); assertTrue(c.set(landed))
        // Last synced 11:00 UTC. Asking from 15:00 (new clock) would miss what was taken in the air.
        assertEquals("11:00", wall(c.askFrom(at("2026-06-10T11:00:00Z"))))
        val now = at("2026-06-10T13:00:00Z")
        assertEquals(at("2026-06-10T11:30:00Z"), c.moment(stamp("2026-06-10 11:30"), now, none))
        assertEquals(at("2026-06-10T12:40:00Z"), c.moment(stamp("2026-06-10 16:40"), now, none))
        assertEquals("hourly stamp of the hour of landing", at("2026-06-10T12:00:00Z"), c.moment(stamp("2026-06-10 16:00"), now, none))
        // Survives an app restart.
        assertEquals(at("2026-06-10T11:30:00Z"), WatchClock(c.toString()).moment(stamp("2026-06-10 11:30"), now, none))
    }

    @Test fun flyingWestDoesNotSaveReadingsTwice() {
        phone("UTC")
        val c = WatchClock(); c.set(at("2026-06-10T08:00:00Z"))
        phone("America/New_York")                                      // -4, landed at 18:00 UTC = 14:00
        val landed = at("2026-06-10T18:00:00Z"); c.set(landed)
        val old = at("2026-06-10T17:30:00Z")
        // Right after landing 17:30 is still in the future here, so it must be from the old clock.
        assertEquals(old, c.moment(stamp("2026-06-10 17:30"), landed + 60_000, none))
        // Later the watch sends it again: recognised, not saved a second time four hours off.
        val later = at("2026-06-10T22:00:00Z")
        assertEquals(old, c.moment(stamp("2026-06-10 17:30"), later) { it == old })
        // A different reading at the same clock time is a new one.
        assertEquals(at("2026-06-10T21:30:00Z"), c.moment(stamp("2026-06-10 17:30"), later, none))
    }

    @Test fun summerTimeEndsAndOldChangesAreForgotten() {
        phone("Europe/Berlin")
        val c = WatchClock(); c.set(at("2026-10-24T10:00:00Z"))
        val now = at("2026-10-25T01:00:30Z")
        assertTrue(c.outdated(now)); c.set(now)
        assertEquals(at("2026-10-25T00:30:00Z"), c.moment(stamp("2026-10-25 02:30"), now + 1000, none))
        phone("Europe/London"); c.set(at("2026-12-01T10:00:00Z")); phone("Europe/Berlin"); c.set(at("2026-12-20T10:00:00Z"))
        assertEquals(2, c.toString().split(';').size)
        assertEquals(ZoneOffset.ofHours(1).totalSeconds * 1000, c.toString().substringAfterLast(':').toInt())
    }
}
