package com.hk9.watch

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class Conn { DISCONNECTED, SCANNING, CONNECTING, CONNECTED }

data class Sample(val timeMillis: Long, val steps: Int?, val bpm: Int?,
                  val spo2: Int? = null, val bp: String? = null)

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
    val features: String? = null,
    val screen: String? = null,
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
    private var file: File? = null
    private const val KEEP_DAYS = 60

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
        val f = File(ctx.applicationContext.filesDir, "history.json")
        file = f
        loadSleep(ctx)
        if (!f.exists()) return
        try {
            val arr = JSONArray(f.readText())
            val list = ArrayList<Sample>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(Sample(
                    o.getLong("t"),
                    if (o.has("s")) o.getInt("s") else null,
                    if (o.has("h")) o.getInt("h") else null,
                    if (o.has("o")) o.getInt("o") else null,
                    if (o.has("b")) o.getString("b") else null,
                ))
            }
            ui.update { it.copy(history = mergeAll(it.history + list)) }
        } catch (e: Exception) {
            android.util.Log.w("HK9", "History load failed: ${e.message}")
        }
    }

    // ---------- sleep ----------
    private var sleepFile: File? = null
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

    private fun mergeSleep(all: List<SleepSeg>): List<SleepSeg> {
        val cutoff = System.currentTimeMillis() - KEEP_DAYS * 24L * 3600_000L
        val seen = HashSet<Long>()
        return all.sortedBy { it.start }.filter { it.start >= cutoff && seen.add(it.start * 8 + it.type) }
    }

    private fun loadSleep(ctx: Context) {
        val f = File(ctx.applicationContext.filesDir, "sleep.json")
        sleepFile = f
        if (!f.exists()) return
        try {
            val arr = JSONArray(f.readText())
            val list = ArrayList<SleepSeg>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(SleepSeg(o.getLong("t"), o.getInt("k"), o.getInt("m")))
            }
            ui.update { it.copy(sleep = mergeSleep(it.sleep + list)) }
        } catch (e: Exception) {
            android.util.Log.w("HK9", "Sleep load failed: ${e.message}")
        }
    }

    private val sleepSaver = Runnable {
        val f = sleepFile ?: return@Runnable
        val list = ui.value.sleep
        Thread {
            try {
                val arr = JSONArray()
                for (s in list) arr.put(JSONObject().put("t", s.start).put("k", s.type).put("m", s.minutes))
                val tmp = File(f.parentFile, "sleep.tmp")
                tmp.writeText(arr.toString())
                tmp.renameTo(f)
            } catch (e: Exception) {
                android.util.Log.w("HK9", "Sleep save failed: ${e.message}")
            }
        }.start()
    }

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
        if (batch.isNotEmpty()) { ui.update { st -> st.copy(history = mergeAll(st.history + batch)) }; scheduleSave() }
    }

    fun addSample(s: Sample) {
        synchronized(pendingSamples) { pendingSamples.add(s) }
        main.removeCallbacks(sampleFlush); main.postDelayed(sampleFlush, 300)
    }

    fun clearHistory() {
        ui.update { it.copy(history = emptyList()) }
        scheduleSave()
    }

    private fun kindKey(s: Sample): Int = (if (s.steps != null) 1 else 0) or (if (s.bpm != null) 2 else 0) or
        (if (s.spo2 != null) 4 else 0) or (if (s.bp != null) 8 else 0)

    /** Newest first, duplicates removed (same time and same kind), 60 days max. Linear time. */
    private fun mergeAll(all: List<Sample>): List<Sample> {
        val cutoff = System.currentTimeMillis() - KEEP_DAYS * 24L * 3600_000L
        val seen = HashSet<Long>(all.size * 2)
        val out = ArrayList<Sample>(minOf(all.size, 5000))
        for (s in all.sortedByDescending { it.timeMillis }) {
            if (s.timeMillis < cutoff) continue
            if (!seen.add(s.timeMillis * 16 + kindKey(s))) continue
            out.add(s)
            if (out.size >= 5000) break
        }
        return out
    }

    private val saver = Runnable {
        val f = file ?: return@Runnable
        val list = ui.value.history
        Thread {
            try {
                val arr = JSONArray()
                for (s in list) {
                    val o = JSONObject().put("t", s.timeMillis)
                    s.steps?.let { o.put("s", it) }
                    s.bpm?.let { o.put("h", it) }
                    s.spo2?.let { o.put("o", it) }
                    s.bp?.let { o.put("b", it) }
                    arr.put(o)
                }
                val tmp = File(f.parentFile, "history.tmp")
                tmp.writeText(arr.toString())
                tmp.renameTo(f)
            } catch (e: Exception) {
                android.util.Log.w("HK9", "History save failed: ${e.message}")
            }
        }.start()
    }

    private fun scheduleSave() {
        main.removeCallbacks(saver)
        main.postDelayed(saver, 3000)
    }

    // ---------- hiding unlikely readings (watch off the wrist, charging, glitches) ----------

    /** Off = show everything exactly as the watch sent it. Raw data is never deleted. */
    @Volatile var hideSuspicious = true
    private var cacheIn: List<Sample>? = null
    private var cacheOut: List<Sample> = emptyList()

    /** History for charts: sensor-error values removed (never real readings, however unusual). */
    fun display(history: List<Sample>): List<Sample> {
        if (!hideSuspicious) return history
        if (history === cacheIn) return cacheOut
        val out = cleanVitals(history)
        cacheIn = history; cacheOut = out
        return out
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
        history.filter { it.steps != null && it.timeMillis in start until end }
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
        return history.filter { it.timeMillis in start until end }
            .mapNotNull { s -> pick(s)?.let { ((s.timeMillis - start) / 3600_000f) to it } }
            .sortedBy { it.first }
    }
}
