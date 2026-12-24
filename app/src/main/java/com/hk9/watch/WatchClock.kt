package com.hk9.watch

import java.util.Calendar
import java.util.TimeZone

/**
 * The watch stamps readings with its own clock and knows nothing about time zones. When the phone's
 * time zone changes (travel, summer time) and the watch's clock is set again, readings it took before
 * that still carry the old clock time. This remembers what the watch's clock was set to and since when,
 * so those readings are saved at the moment they were really taken, not twice and not hours off.
 */
class WatchClock(saved: String = "") {
    /** From [from] on, the watch showed UTC + [offset] (both in milliseconds). */
    private data class Period(val from: Long, val offset: Int)
    private val periods = ArrayList<Period>()

    init {
        saved.split(';').forEach {
            val a = it.substringBefore(':').toLongOrNull(); val b = it.substringAfter(':').toIntOrNull()
            if (a != null && b != null) periods.add(Period(a, b))
        }
    }

    override fun toString() = periods.joinToString(";") { "${it.from}:${it.offset}" }

    /** True when the watch's clock was set for another UTC offset than the phone has now. */
    fun outdated(now: Long, zone: TimeZone = TimeZone.getDefault()) =
        periods.isNotEmpty() && periods.last().offset != zone.getOffset(now)

    /** Call when the watch's clock was set. Returns true when the offset changed. */
    fun set(now: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        val offset = zone.getOffset(now)
        if (periods.lastOrNull()?.offset == offset) return false
        periods.add(Period(now, offset))
        // The watch keeps about a week of readings, so older changes don't matter any more.
        while (periods.size > 1 && now - periods[1].from > KEEP) periods.removeAt(0)
        return true
    }

    /**
     * The real moment of a reading. [stamp] holds the clock time from the watch, read in the phone's zone.
     * After flying west (or when summer time ends) a clock time can happen twice. [known] tells whether this
     * very reading is already saved at a given moment, so one the watch sends again isn't saved twice.
     */
    fun moment(stamp: Calendar, now: Long, known: (Long) -> Boolean): Long {
        val plain = stamp.timeInMillis
        val wall = plain + stamp.timeZone.getOffset(plain)
        val last = periods.lastOrNull() ?: return plain
        if (periods.size == 1) return if (last.offset == stamp.timeZone.getOffset(now)) plain else wall - last.offset
        val fits = periods.indices.mapNotNull { i ->
            val p = periods[i]
            val t = wall - p.offset
            // Hourly readings are stamped with the start of the hour, so allow the hour the clock was set in.
            val start = if (i == 0) Long.MIN_VALUE else Math.floorDiv(p.from + p.offset, HOUR) * HOUR - p.offset
            val end = if (i == periods.lastIndex) now + 2 * 60_000L else periods[i + 1].from
            t.takeIf { it in start..end }
        }
        return fits.firstOrNull(known) ?: fits.lastOrNull() ?: (wall - last.offset)
    }

    /** Clock time to ask the watch from, early enough to get everything taken since [t] on any clock it had. */
    fun askFrom(t: Long): Calendar {
        if (periods.size <= 1) return Calendar.getInstance().apply { timeInMillis = t }
        val wall = periods.indices.filter { i -> i == periods.lastIndex || periods[i + 1].from > t }
            .minOf { i -> maxOf(t, if (i == 0) t else periods[i].from) + periods[i].offset }
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = wall }
    }

    private companion object {
        const val HOUR = 3600_000L
        const val KEEP = 14 * 24 * HOUR
    }
}
