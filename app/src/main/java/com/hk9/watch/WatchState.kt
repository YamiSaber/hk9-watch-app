package com.hk9.watch

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.JsonReader
import android.util.JsonWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

enum class Conn { DISCONNECTED, SCANNING, CONNECTING, CONNECTED }

/** [charger] = taken while the watch was on the charger. Kept and saved, only hidden from charts. */
data class Sample(val timeMillis: Long, val steps: Int?, val bpm: Int?,
                  val spo2: Int? = null, val bp: String? = null, val charger: Boolean = false)

/** One sleep stage from the watch. type 1 = light, 2 = deep, anything else = awake. */
data class SleepSeg(val start: Long, val type: Int, val minutes: Int) {
    val end: Long get() = start + minutes * 60_000L
    val kind: Int get() = when (type) { 1 -> 1; 2 -> 2; else -> 3 }   // 1 light, 2 deep, 3 awake
}

/** One night: stages grouped together (a gap of more than 90 minutes starts a new night). */
data class Night(val start: Long, val end: Long, val deep: Int, val light: Int, val awake: Int, val segs: List<SleepSeg>) {
    val asleep: Int get() = deep + light
}

data class FoundDevice(val name: String, val address: String, val rssi: Int) {
    /** "... Call" entries are the watch's audio (phone call) side, not the data side. */
    val isAudioSide: Boolean get() = name.contains("call", ignoreCase = true)
}

data class WeatherNow(
    val city: String, val tempC: Int, val code: Int, val days: List<Triple<Int, Int, Int>>, // code, max, min
    val updated: Long,
    val humidity: Int = 0, val windDir: Int = 0, val uv: Int = 0, val pressure: Int = 0,
)

data class UiState(
    val conn: Conn = Conn.DISCONNECTED,
    val deviceName: String? = null,
    val battery: Int? = null,
    val charging: Boolean = false,
    val batteryFull: Boolean = false,
    val steps: Int? = null,
    val heartRate: Int? = null,
    val spo2: Int? = null,
    val bloodPressure: String? = null,
    val cameraTriggers: Int = 0,
    val cameraFlips: Int = 0,
    val features: String? = null,
    val screen: String? = null,
    /** Watch chip family, worked out from its Bluetooth services (decides if own faces are possible later). */
    val family: String? = null,
    /** What this watch can be sent: "face" (one .bin), "pack" (.zip) or null when neither channel exists. */
    val fileKind: String? = null,
    /** File transfer to the watch: 0..1 while sending, null otherwise. */
    val sendProgress: Float? = null,
    val sendNote: String? = null,
    val lastHealthTime: Long = 0L,
    val spo2Supported: Boolean? = null,
    val weatherSupported: Boolean? = null,
    val firmware: String? = null,
    val measuringHr: Boolean = false,
    val hrNote: String? = null,
    val hrSecondsLeft: Int = 0,
    val measuringSpo2: Boolean = false,
    val spo2SecondsLeft: Int = 0,
    val spo2Note: String? = null,
    val measuringBp: Boolean = false,
    val bpSecondsLeft: Int = 0,
    val bpNote: String? = null,
    val findingPhone: Boolean = false,
    val protocolFound: Boolean? = null,       // null = not checked yet
    val awaitingWatchConfirm: Boolean = false,
    val lastSync: Long = 0L,
    val syncing: Boolean = false,
    val syncNote: String? = null,
    val weather: WeatherNow? = null,
    val services: List<String> = emptyList(),
    val found: List<FoundDevice> = emptyList(),
    val history: List<Sample> = emptyList(),
    val sleep: List<SleepSeg> = emptyList(),
    /** The app is trying to stay connected (also while it waits to reconnect). */
    val wanted: Boolean = false,
)

/** Shared live state between the service and the screens, with history saved to a file. */
object WatchState {
    val ui = MutableStateFlow(UiState())
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val main = Handler(Looper.getMainLooper())
    private var file: SafeFile? = null
    /** One background thread for saving, so two saves never write the same file at once. */
    private val disk = Executors.newSingleThreadExecutor()
    /** Before this the watch's clock wasn't set yet; such readings are kept but don't count as the start of the history. */
    private const val FIRST_REAL_TIME = 1_640_995_200_000L   // 1 Jan 2022

    fun set(block: (UiState) -> UiState) = ui.update(block)

    /**
     * The log lives in its own flow, so the many log lines during a sync don't make every
     * screen redraw (that was the main cause of stutter). Only the Tools & log page watches it.
     */
    val logs = MutableStateFlow<List<String>>(emptyList())
    private val logBuf = ArrayDeque<String>()

    fun log(msg: String) {
        android.util.Log.d("HK9", msg)
        synchronized(logBuf) {
            logBuf.addFirst("${fmt.format(Date())}  $msg")
            while (logBuf.size > 300) logBuf.removeLast()
        }
        main.removeCallbacks(logFlush); main.postDelayed(logFlush, 250)
    }
    private val logFlush = Runnable { logs.value = synchronized(logBuf) { logBuf.toList() } }

    /** Load saved history once (called from the activity and the service). */
    fun attach(ctx: Context) {
        if (file != null) return
        tableWindows = parseWindows(Prefs(ctx).tableWindows)
        val f = SafeFile(ctx.applicationContext.filesDir, "history.json")
        file = f
        loadSleep(ctx)
        val list = ArrayList<Sample>()
        f.read { text -> JsonReader(text).let { HealthJson.readSamples(it, list); HealthJson.end(it) } }
            ?.let { log("Saved history: $it. ${list.size} readings recovered.") }
        if (list.isNotEmpty()) ui.update { it.copy(history = mergeAll(it.history + list)) }
    }

    // ---------- sleep ----------
    private var sleepFile: SafeFile? = null
    private val pendingSleep = ArrayList<SleepSeg>()
    private val sleepFlush = Runnable {
        val batch = synchronized(pendingSleep) { pendingSleep.toList().also { pendingSleep.clear() } }
        if (batch.isNotEmpty()) { ui.update { st -> st.copy(sleep = mergeSleep(st.sleep + batch)) }; main.removeCallbacks(sleepSaver); main.postDelayed(sleepSaver, 3000) }
    }

    fun addSleep(s: SleepSeg) {
        if (s.minutes <= 0 || s.minutes > 16 * 60) return
        synchronized(pendingSleep) { pendingSleep.add(s) }
        main.removeCallbacks(sleepFlush); main.postDelayed(sleepFlush, 300)
    }

    /** Every sleep stage once, oldest first. Nothing is dropped for its age. */
    internal fun mergeSleep(all: List<SleepSeg>): List<SleepSeg> {
        val seen = HashSet<Long>()
        return all.sortedBy { it.start }.filter { seen.add(it.start * 8 + it.type) }
    }

    private fun loadSleep(ctx: Context) {
        val f = SafeFile(ctx.applicationContext.filesDir, "sleep.json")
        sleepFile = f
        val list = ArrayList<SleepSeg>()
        f.read { text -> JsonReader(text).let { HealthJson.readSleep(it, list); HealthJson.end(it) } }
            ?.let { log("Saved sleep: $it. ${list.size} sleep stages recovered.") }
        if (list.isNotEmpty()) ui.update { it.copy(sleep = mergeSleep(it.sleep + list)) }
    }

    private val sleepSaver = Runnable {
        val f = sleepFile ?: return@Runnable
        val list = ui.value.sleep
        disk.execute {
            try { f.write { out -> JsonWriter(out).let { HealthJson.writeSleep(it, list); it.flush() } } }
            catch (e: Exception) { log("Saving sleep failed: ${e.message}") }
        }
    }

    /** The night that ended today: the longest one, so a short nap after it doesn't replace it. */
    fun lastNight(segs: List<SleepSeg>): Night? =
        nights(segs.filter { it.end >= startOfDay(1) }).filter { it.end >= startOfDay(0) && it.end <= System.currentTimeMillis() }.maxByOrNull { it.asleep }

    /** Group sleep stages into nights, newest first. Gaps inside a night count as awake. */
    fun nights(segs: List<SleepSeg>): List<Night> {
        if (segs.isEmpty()) return emptyList()
        val out = ArrayList<Night>()
        var cur = ArrayList<SleepSeg>()
        fun close() {
            if (cur.isEmpty()) return
            var deep = 0; var light = 0; var awake = 0
            var lastEnd = cur.first().start
            for (s in cur) {
                val gap = ((s.start - lastEnd) / 60_000L).toInt()
                if (gap in 1..90) awake += gap
                when (s.kind) { 1 -> light += s.minutes; 2 -> deep += s.minutes; else -> awake += s.minutes }
                lastEnd = maxOf(lastEnd, s.end)
            }
            if (deep + light >= 20) out.add(Night(cur.first().start, lastEnd, deep, light, awake, cur.toList()))
            cur = ArrayList()
        }
        var groupEnd = 0L
        for (s in segs.sortedBy { it.start }) {
            if (cur.isNotEmpty() && s.start - groupEnd > 90 * 60_000L) close()
            cur.add(s)
            groupEnd = maxOf(groupEnd, s.end)
        }
        close()
        return out.sortedByDescending { it.end }
    }

    // A sync can deliver hundreds of readings; collect them and merge in one go.
    private val pendingSamples = ArrayList<Sample>()
    private val sampleFlush = Runnable {
        val batch = synchronized(pendingSamples) { pendingSamples.toList().also { pendingSamples.clear() } }
        if (batch.isNotEmpty()) { ui.update { st -> st.copy(history = addTo(st.history, batch.reversed())) }; scheduleSave() }
    }

    fun addSample(s: Sample) {
        synchronized(pendingSamples) { pendingSamples.add(s) }
        main.removeCallbacks(sampleFlush); main.postDelayed(sampleFlush, 300)
    }

    fun clearHistory() {
        ui.update { it.copy(history = emptyList()) }
        main.removeCallbacks(saver)
        saveHistory(deleteCopies = true)
    }

    /**
     * Puts readings from a backup next to what is already saved. Nothing saved is removed or changed,
     * and readings that are in both are kept once. Returns how many readings and sleep stages were new.
     */
    fun restore(samples: List<Sample>, sleep: List<SleepSeg>): Pair<Int, Int> {
        var added = 0 to 0
        ui.update { st ->
            val h = mergeAll(st.history + samples); val z = mergeSleep(st.sleep + sleep)
            added = (h.size - st.history.size) to (z.size - st.sleep.size)
            st.copy(history = h, sleep = z)
        }
        main.post { saver.run(); sleepSaver.run() }
        return added
    }

    /** True when this reading is already saved at time [t]. */
    fun hasReading(t: Long, same: (Sample) -> Boolean) = between(ui.value.history, t, t + 1).any(same)
    fun hasSleep(t: Long, type: Int, minutes: Int) = ui.value.sleep.any { it.start == t && it.type == type && it.minutes == minutes }

    /** Part of a newest-first list with times in [from] until [until]. Fast, also with years of readings. */
    internal fun between(history: List<Sample>, from: Long, until: Long): List<Sample> {
        // First place in the list where the time is before t.
        fun before(t: Long): Int {
            var lo = 0; var hi = history.size
            while (lo < hi) { val mid = (lo + hi) ushr 1; if (history[mid].timeMillis >= t) lo = mid + 1 else hi = mid }
            return lo
        }
        return if (until <= from) emptyList() else history.subList(before(until), before(from))
    }

    /** Time of the oldest saved reading, or null. */
    fun since(history: List<Sample>): Long? = history.lastOrNull { it.timeMillis >= FIRST_REAL_TIME }?.timeMillis

    /** How many days ago the oldest saved reading was taken (at least 59, so the last two months can always be browsed). */
    fun oldestDay(history: List<Sample>): Int {
        val first = since(history) ?: return 59
        return maxOf(59, Math.ceil((startOfDay(0) - first) / 86_400_000.0).toInt())
    }

    /** Two readings are the same only when the time and every health value match. */
    private data class ReadingKey(val t: Long, val bpm: Int?, val spo2: Int?, val bp: String?)

    /**
     * Newest first, everything kept however old. Only exact repeats are dropped: the watch stamps some readings with
     * the hour only, so a later, different value with the same time is a new reading and is kept.
     * For repeats the highest step count wins (it grows during the hour) and a charger mark stays.
     */
    internal fun mergeAll(all: List<Sample>): List<Sample> {
        val at = HashMap<ReadingKey, Int>(all.size * 2)
        val out = ArrayList<Sample>(all.size)
        for (s in all.sortedByDescending { it.timeMillis }) {
            val key = ReadingKey(s.timeMillis, s.bpm, s.spo2, s.bp)
            val i = at[key]
            if (i != null) {
                val o = out[i]
                val steps = listOfNotNull(o.steps, s.steps).maxOrNull()
                if (steps != o.steps || (s.charger && !o.charger)) out[i] = o.copy(steps = steps, charger = o.charger || s.charger)
                continue
            }
            at[key] = out.size
            out.add(s)
        }
        return out
    }

    /** Same as [mergeAll], but only sorts the part a sync can touch, so it stays quick with years of readings. */
    internal fun addTo(saved: List<Sample>, batch: List<Sample>): List<Sample> {
        val oldest = batch.minOfOrNull { it.timeMillis } ?: return saved
        val recent = between(saved, oldest, Long.MAX_VALUE)
        return mergeAll(batch + recent) + saved.subList(recent.size, saved.size)
    }

    private val saver = Runnable { saveHistory() }

    private fun saveHistory(deleteCopies: Boolean = false) {
        val f = file ?: return
        val list = ui.value.history
        disk.execute {
            try {
                f.write { out -> JsonWriter(out).let { HealthJson.writeSamples(it, list); it.flush() } }
                if (deleteCopies) f.deleteCopies()
            } catch (e: Exception) { log("Saving history failed: ${e.message}") }
        }
    }

    private fun scheduleSave() {
        main.removeCallbacks(saver)
        main.postDelayed(saver, 3000)
    }

    // ---------- hiding unlikely readings (watch off the wrist, charging, glitches) ----------

    /** Off = show everything exactly as the watch sent it. Raw data is never deleted. */
    @Volatile var hideSuspicious = true
    private var cacheIn: List<Sample>? = null
    private var cacheSleep: List<SleepSeg>? = null
    private var cacheWindows: List<LongRange>? = null
    private var cacheOut: List<Sample> = emptyList()

    /**
     * History for charts: charger readings, sensor errors, table-test readings and heart readings
     * that are very likely "not worn" left out. Nothing is deleted – switch "Hide…" off in Settings
     * to see every raw value.
     */
    fun display(history: List<Sample>): List<Sample> {
        if (!hideSuspicious) return history
        val sleep = ui.value.sleep
        if (history === cacheIn && sleep === cacheSleep && tableWindows === cacheWindows) return cacheOut
        val out = wornOnly(history, sleep)
        cacheIn = history; cacheSleep = sleep; cacheWindows = tableWindows; cacheOut = out
        return out
    }

    /** Readings taken on the wrist. Oxygen and pressure are never left out because of a "not worn" guess. */
    internal fun wornOnly(history: List<Sample>, sleep: List<SleepSeg>): List<Sample> {
        val off = notWornTimes(history, sleep)
        return cleanVitals(history.mapNotNull { s ->
            when {
                s.charger || inTableTest(s.timeMillis) ->
                    if (s.steps != null) s.copy(bpm = null, spo2 = null, bp = null, charger = false) else null
                s.bpm != null && s.timeMillis in off ->
                    if (s.steps == null && s.spo2 == null && s.bp == null) null else s.copy(bpm = null)
                else -> s
            }
        })
    }

    // ---------- watch not worn ----------

    /** Times the user told us the watch was on a table (Device → Table test). */
    @Volatile var tableWindows: List<LongRange> = emptyList()
    fun parseWindows(s: String): List<LongRange> = s.split(';').mapNotNull {
        val a = it.substringBefore('-').toLongOrNull(); val b = it.substringAfter('-').toLongOrNull()
        if (a != null && b != null && b >= a) a..b else null
    }
    fun inTableTest(t: Long) = tableWindows.any { t in it }

    /**
     * Times of heart readings taken while the watch was very likely lying on a table.
     * Strict on purpose, because a calm or sleeping pulse can really stay the same for a while:
     * at least 8 identical readings in a row over 90 minutes or more, in hours without any steps,
     * not during recorded sleep, and never for unusual values. Only heart readings are left out,
     * and the readings list still shows them with a "Not worn?" mark.
     */
    fun notWornTimes(history: List<Sample>, sleep: List<SleepSeg> = ui.value.sleep): Set<Long> {
        val hr = history.filter { it.bpm != null && !it.charger && !inTableTest(it.timeMillis) }.sortedBy { it.timeMillis }
        if (hr.size < 8) return emptySet()
        // The watch stamps steps with the start of the hour, so compare whole hours.
        val tz = java.util.TimeZone.getDefault()
        fun hourOf(t: Long) = Math.floorDiv(t + tz.getOffset(t), 3600_000L)
        val stepHours = HashSet<Long>()
        for (s in history) if ((s.steps ?: 0) > 0) stepHours.add(hourOf(s.timeMillis))
        val nights = nights(sleep).sortedBy { it.start }
        fun asleep(t: Long): Boolean {
            val i = nights.binarySearch { it.start.compareTo(t) }
            return i >= 0 || (i < -1 && t <= nights[-i - 2].end)   // the night that started last before t
        }
        fun worn(s: Sample) = s.bpm!! !in 45..110 || hourOf(s.timeMillis) in stepHours || asleep(s.timeMillis)
        val out = HashSet<Long>()
        var i = 0
        while (i < hr.size) {
            if (worn(hr[i])) { i++; continue }
            var j = i
            while (j + 1 < hr.size && hr[j + 1].bpm == hr[i].bpm && !worn(hr[j + 1]) &&
                hr[j + 1].timeMillis - hr[j].timeMillis < 3 * 3600_000L) j++
            if (j - i + 1 >= 8 && hr[j].timeMillis - hr[i].timeMillis >= 90 * 60_000L)
                for (k in i..j) out.add(hr[k].timeMillis)
            i = j + 1
        }
        return out
    }

    /** True when the newest heart reading (last 2 hours) looks like the watch is off the wrist. */
    fun notWornNow(history: List<Sample>): Boolean {
        val latest = history.filter { it.bpm != null && !it.charger }.maxByOrNull { it.timeMillis } ?: return false
        if (System.currentTimeMillis() - latest.timeMillis > 2 * 3600_000L) return false
        // Three days is plenty to see the newest run of identical readings.
        return latest.timeMillis in notWornTimes(between(history, latest.timeMillis - 3 * 86_400_000L, Long.MAX_VALUE))
    }

    /** The middle 80% of the last 30 days (today not counted), or null until there are 7 days of readings. */
    fun usualRange(history: List<Sample>, pick: (Sample) -> Int?): IntRange? {
        val from = startOfDay(30); val to = startOfDay(0)
        val days = HashSet<Long>(); val vals = ArrayList<Int>()
        for (s in history) {
            if (s.timeMillis < from || s.timeMillis >= to) continue
            val v = pick(s) ?: continue
            vals.add(v); days.add((s.timeMillis - from) / 86_400_000L)
        }
        if (days.size < 7 || vals.size < 20) return null
        vals.sort()
        return vals[vals.size / 10]..vals[vals.size - 1 - vals.size / 10]
    }

    /**
     * Only removes values no human body can produce (sensor errors such as 0 bpm or 120% oxygen).
     * Unusual but possible values – very high or low heart rate, low oxygen, high pressure – are
     * always kept, because they may be real and important.
     */
    fun cleanVitals(history: List<Sample>): List<Sample> = history.mapNotNull { s ->
        val bpm = s.bpm?.takeIf { it in 20..250 }
        val spo2 = s.spo2?.takeIf { it in 50..100 }
        val bp = s.bp?.takeIf { v ->
            val sys = v.substringBefore('/').toIntOrNull(); val dia = v.substringAfter('/').toIntOrNull()
            sys != null && dia != null && sys in 40..300 && dia in 20..200 && sys > dia
        }
        if (s.steps == null && bpm == null && spo2 == null && bp == null) null
        else if (bpm == s.bpm && spo2 == s.spo2 && bp == s.bp) s
        else s.copy(bpm = bpm, spo2 = spo2, bp = bp)
    }

    // ---------- watch battery estimate ----------

    /** Add a reading; charging clears the log so the estimate restarts after each charge. */
    fun logBattery(prefs: Prefs, percent: Int, charging: Boolean) {
        if (charging) { if (prefs.batteryLog.isNotEmpty()) prefs.batteryLog = ""; return }
        val entries = parseBattery(prefs.batteryLog)
        if (entries.isNotEmpty() && percent > entries.last().second + 3) {
            prefs.batteryLog = "${System.currentTimeMillis()}:$percent"   // charged while away
            return
        }
        if (entries.lastOrNull()?.second == percent) return
        prefs.batteryLog = (entries.takeLast(60) + (System.currentTimeMillis() to percent))
            .joinToString(";") { "${it.first}:${it.second}" }
    }

    private fun parseBattery(s: String): List<Pair<Long, Int>> = s.split(';').mapNotNull {
        val p = it.split(':'); if (p.size == 2) p[0].toLongOrNull()?.let { t -> p[1].toIntOrNull()?.let { v -> t to v } } else null
    }

    data class BattPoint(val time: Long, val percent: Int, val charging: Boolean)

    /** Every battery reading for the chart (kept 7 days). Only stores changes, plus one point per 30 min. */
    fun recordBattery(prefs: Prefs, percent: Int, charging: Boolean) {
        val now = System.currentTimeMillis()
        val list = batteryHistory(prefs).filter { now - it.time < 7 * 24 * 3600_000L }.toMutableList()
        val last = list.lastOrNull()
        if (last != null && last.percent == percent && last.charging == charging && now - last.time < 30 * 60_000L) return
        list.add(BattPoint(now, percent, charging))
        prefs.batteryHistory = list.takeLast(1500).joinToString(";") { "${it.time}:${it.percent}:${if (it.charging) 1 else 0}" }
    }

    fun batteryHistory(prefs: Prefs): List<BattPoint> = prefs.batteryHistory.split(';').mapNotNull {
        val p = it.split(':')
        if (p.size == 3) { val t = p[0].toLongOrNull(); val v = p[1].toIntOrNull(); if (t != null && v != null) BattPoint(t, v, p[2] == "1") else null } else null
    }

    /**
     * Hours of watch battery left, or null until there is enough data. Uses the drain rate
     * since the watch came off the charger (at least 1 h and 2 % used), so it settles quickly
     * and follows how you use the watch now.
     */
    fun batteryHoursLeft(prefs: Prefs, current: Int?): Double? {
        val e = parseBattery(prefs.batteryLog)
        if (e.size < 2 || current == null) return null
        val hours = (e.last().first - e.first().first) / 3_600_000.0
        val used = e.first().second - e.last().second
        if (hours < 1 || used < 2) return null
        val rate = used / hours                      // % per hour
        // Don't jump around: anything faster than 25 %/h or slower than 0.3 %/h is a glitch.
        if (rate > 25 || rate < 0.3) return null
        return current / rate
    }

    fun formatAgo(ms: Long): String {
        val m = ((System.currentTimeMillis() - ms) / 60_000L).coerceAtLeast(0)
        return when { m < 2 -> "just now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / 1440} days ago" }
    }

    fun formatHoursLeft(h: Double): String = when {
        h >= 48 -> "about ${(h / 24).toInt()} days left"
        h >= 24 -> "about 1 day ${((h - 24)).toInt()} h left"
        else -> "about ${h.toInt()} h left"
    }

    // ---------- helpers for charts ----------

    fun startOfDay(daysAgo: Int = 0): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, -daysAgo)
    }.timeInMillis

    /** Steps per hour (24 values) for a day. */
    fun hourlySteps(history: List<Sample>, daysAgo: Int = 0): IntArray {
        val start = startOfDay(daysAgo); val end = start + 24 * 3600_000L
        val out = IntArray(24)
        between(history, start, end).filter { it.steps != null }
            .forEach { val h = ((it.timeMillis - start) / 3600_000L).toInt().coerceIn(0, 23); out[h] = maxOf(out[h], it.steps!!) }
        return out
    }

    /** Total steps per day for the last [days] days, oldest first (one pass over history). */
    fun dailySteps(history: List<Sample>, days: Int): IntArray {
        val today = startOfDay(0)
        val maxPerHour = HashMap<Int, Int>()
        for (s in history) {
            val st = s.steps ?: continue
            val offset = s.timeMillis - today
            // day index: 0 = today, 1 = yesterday... (floor division for past days)
            val dayIdx = if (offset >= 0) 0 else ((-offset - 1) / 86_400_000L + 1).toInt()
            if (dayIdx >= days) continue
            val dayStart = today - dayIdx * 86_400_000L
            val hour = ((s.timeMillis - dayStart) / 3600_000L).toInt().coerceIn(0, 23)
            val key = dayIdx * 24 + hour
            maxPerHour[key] = maxOf(maxPerHour[key] ?: 0, st)
        }
        val out = IntArray(days)
        for ((k, v) in maxPerHour) out[days - 1 - k / 24] += v
        return out
    }

    /** Total steps per day for the last 7 days (oldest first). */
    fun weeklySteps(history: List<Sample>): IntArray = IntArray(7) { i -> hourlySteps(history, 6 - i).sum() }

    fun dayPoints(history: List<Sample>, pick: (Sample) -> Int?, daysAgo: Int = 0): List<Pair<Float, Int>> {
        val start = startOfDay(daysAgo); val end = start + 24 * 3600_000L
        return between(history, start, end)
            .mapNotNull { s -> pick(s)?.let { ((s.timeMillis - start) / 3600_000f) to it } }
            .sortedBy { it.first }
    }
}
