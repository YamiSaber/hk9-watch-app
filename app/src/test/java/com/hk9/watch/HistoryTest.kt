package com.hk9.watch

import android.util.JsonReader
import android.util.JsonWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.random.Random

/** Saved readings must never be lost: not for their age or number, not by a crash or a damaged file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HistoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L

    private fun load(f: SafeFile): Pair<List<Sample>, String?> {
        val list = ArrayList<Sample>()
        val note = f.read { t -> JsonReader(t).let { HealthJson.readSamples(it, list); HealthJson.end(it) } }
        return list to note
    }
    private fun save(f: SafeFile, list: List<Sample>) = f.write { o -> JsonWriter(o).let { HealthJson.writeSamples(it, list); it.flush() } }

    @Test fun oldAndManyReadingsAreKept() {
        val all = (0 until 100_000).map { Sample(now - it * 5 * 60_000L, null, 60 + it % 40) }   // almost a year
        assertEquals(all, WatchState.mergeAll(all.shuffled(Random(1))))
        val sleep = (0 until 700).map { SleepSeg(now - it * day, 1, 60) }
        assertEquals(700, WatchState.mergeSleep(sleep).size)
    }

    @Test fun quickMergeGivesTheSameResultAsAFullOne() {
        val r = Random(7)
        fun some(n: Int, days: Int) = List(n) {
            Sample(now - r.nextInt(days * 24) * 3600_000L, r.nextInt(500).takeIf { it > 250 }, r.nextInt(60, 64).takeIf { it > 60 }, charger = r.nextInt(9) == 0)
        }
        repeat(200) {
            val saved = WatchState.mergeAll(some(300, 90))
            val batch = some(r.nextInt(1, 40), r.nextInt(1, 120))
            assertEquals(WatchState.mergeAll(batch + saved), WatchState.addTo(saved, batch))
            val a = now - r.nextLong(90 * day); val b = a + r.nextLong(5 * day)
            assertEquals(saved.filter { it.timeMillis in a until b }, WatchState.between(saved, a, b))
        }
    }

    @Test fun readsFilesFromVersion24() {
        File(tmp.root, "history.json").writeText("""[{"t":$now,"h":70},{"t":5,"s":12,"o":97,"b":"190\/110","c":1}]""")
        val (list, note) = load(SafeFile(tmp.root, "history.json"))
        assertNull(note)
        assertEquals(listOf(Sample(now, null, 70), Sample(5, 12, null, 97, "190/110", true)), list)
    }

    @Test fun damagedFileFallsBackToOlderCopy() {
        val f = SafeFile(tmp.root, "history.json")
        val old = List(50) { Sample(now - it * 1000L, it, 70) }
        save(f, old)
        save(f, listOf(Sample(now + 1, null, 99)) + old)
        val file = File(tmp.root, "history.json")
        val half = file.readText().let { it.take(it.length / 2) }
        file.writeText(half)
        val (list, note) = load(f)
        assertNotNull(note)
        assertEquals(51, WatchState.mergeAll(list).size)
        // The damaged file is put aside, so the next save can't wipe it.
        assertEquals(half, tmp.root.listFiles()!!.single { "damaged" in it.name }.readText())
        f.deleteCopies()
        assertTrue(tmp.root.listFiles()!!.none { "damaged" in it.name || it.name.endsWith(".bak") })
    }

    @Test fun missingFileFallsBackToOlderCopyAndFirstStartIsQuiet() {
        val f = SafeFile(tmp.root, "history.json")
        assertEquals(emptyList<Sample>() to null, load(f))
        save(f, listOf(Sample(1, 1, null))); save(f, listOf(Sample(1, 1, null)))
        assertTrue(File(tmp.root, "history.json").delete())
        assertEquals(1, load(f).first.size)
    }

    @Test fun failedSaveKeepsTheOldFile() {
        val f = SafeFile(tmp.root, "history.json")
        save(f, listOf(Sample(1, 1, null)))
        try { f.write { it.write("[{"); throw IllegalStateException("disk full") } } catch (_: IllegalStateException) {}
        assertEquals(listOf(Sample(1, 1, null)) to null, load(f))
    }

    @Test fun lastNightIsTheLongOneNotTheNap() {
        val today = WatchState.startOfDay()
        fun seg(startH: Double, min: Int) = SleepSeg(today + (startH * 3600_000).toLong(), 1, min)
        assertNull(WatchState.lastNight(listOf(seg(-26.0, 400))))
        // Only sleep that already ended counts, so build it from the start of the day.
        if (now - today > 3 * 3600_000L) {
            val n = WatchState.lastNight(listOf(seg(-1.0, 100), seg(2.6, 20)))!!
            assertEquals(100, n.asleep)
        }
    }

    @Test fun steadyPulseWhileAsleepIsNotCalledNotWorn() {
        val t0 = now - 10 * 3600_000L
        val hr = List(20) { Sample(t0 + it * 10 * 60_000L, null, 55) }.reversed()
        assertEquals(20, WatchState.notWornTimes(hr, emptyList()).size)
        val other = List(5) { SleepSeg(t0 - (it + 1) * day, 1, 300) }
        assertEquals(20, WatchState.notWornTimes(hr, other).size)
        assertEquals(0, WatchState.notWornTimes(hr, other + SleepSeg(t0 - 60_000, 1, 300)).size)
        assertFalse(WatchState.notWornNow(emptyList()))
    }
}
