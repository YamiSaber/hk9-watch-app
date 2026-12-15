package com.hk9.watch

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A 30-minute test with the watch lying on a table. It records what the watch sends when nobody
 * wears it, as a short text, so the "not worn" check can be tuned. Readings from the test are kept
 * but left out of the charts, because the user told us nobody was wearing the watch.
 */
object TableTest {
    const val MINUTES = 30
    data class State(val running: Boolean = false, val minutesLeft: Int = 0, val result: String = "", val note: String? = null)
    val state = MutableStateFlow(State())

    private enum class Step { FETCH, HEART, OXYGEN }
    /** Minute of the test -> what to do then. */
    private val plan = listOf(1 to Step.FETCH, 5 to Step.HEART, 10 to Step.FETCH, 12 to Step.OXYGEN,
        15 to Step.HEART, 20 to Step.FETCH, 25 to Step.HEART, 28 to Step.FETCH)

    private val main = Handler(Looper.getMainLooper())
    private var prefs: Prefs? = null
    private var start = 0L
    private var nextStep = 0
    private val notes = ArrayList<String>()          // "minute|kind|value"
    private val seenSaved = HashSet<String>()         // saved readings are sent again on every sync
    private var before: Triple<Int?, Int?, String?>? = null

    fun start(ctx: Context) {
        val st = WatchState.ui.value
        val problem = when {
            state.value.running -> return
            st.conn != Conn.CONNECTED || WatchService.instance == null -> "Connect the watch first."
            st.charging -> "Take the watch off the charger first."
            else -> null
        }
        if (problem != null) { state.value = state.value.copy(note = problem); return }
        val p = Prefs(ctx); prefs = p
        start = System.currentTimeMillis()
        nextStep = 0; notes.clear(); seenSaved.clear()
        before = Triple(st.heartRate, st.spo2, st.bloodPressure)
        p.tableStart = start; p.tableNotes = ""
        WatchState.tableWindows = WatchState.parseWindows(p.tableWindows) + listOf(start..start + MINUTES * 60_000L)
        WatchState.log("Table test started")
        state.value = State(running = true, minutesLeft = MINUTES, result = p.tableResult)
        main.removeCallbacks(tick); main.postDelayed(tick, 60_000)
    }

    /** Carries on after the app or service was restarted. */
    fun resume(ctx: Context) {
        val p = Prefs(ctx); prefs = p
        if (state.value.running) return
        if (p.tableStart == 0L) { state.value = State(result = p.tableResult); return }
        start = p.tableStart
        notes.clear(); notes.addAll(p.tableNotes.split('\n').filter { it.isNotBlank() })
        val minute = minute()
        nextStep = plan.count { it.first < minute }
        WatchState.tableWindows = WatchState.parseWindows(p.tableWindows) + listOf(start..start + MINUTES * 60_000L)
        state.value = State(running = true, minutesLeft = (MINUTES - minute).coerceAtLeast(0), result = p.tableResult)
        note("info", "app restarted")
        main.removeCallbacks(tick); main.postDelayed(tick, 5_000)
    }

    private fun minute() = ((System.currentTimeMillis() - start) / 60_000L).toInt()

    private val tick = object : Runnable {
        override fun run() {
            if (!state.value.running) return
            val m = minute()
            if (m >= MINUTES) { finish("finished"); return }
            state.value = state.value.copy(minutesLeft = MINUTES - m)
            val svc = WatchService.instance
            if (svc == null || WatchState.ui.value.conn != Conn.CONNECTED) note("info", "not connected")
            else if (nextStep < plan.size && plan[nextStep].first <= m) when (plan[nextStep++].second) {
                Step.FETCH -> svc.fetchActivity()
                Step.HEART -> svc.measureHeartRate(true)
                Step.OXYGEN -> svc.measureSpo2(true)
            }
            main.postDelayed(this, 60_000)
        }
    }

    fun stop() = finish("stopped early")

    private fun finish(why: String) {
        if (!state.value.running) return
        main.removeCallbacks(tick)
        val p = prefs ?: return
        val svc = WatchService.instance
        if (WatchState.ui.value.measuringHr) svc?.measureHeartRate(false)
        if (WatchState.ui.value.measuringSpo2) svc?.measureSpo2(false)
        val now = System.currentTimeMillis()
        val end = minOf(now, start + MINUTES * 60_000L)
        val windows = (WatchState.parseWindows(p.tableWindows) + listOf(start..end)).takeLast(10)
        p.tableWindows = windows.joinToString(";") { "${it.first}-${it.last}" }
        WatchState.tableWindows = windows
        // Put back the last readings from your wrist (after an app restart they are simply empty until the next one).
        val b = before
        WatchState.set { it.copy(heartRate = b?.first, spo2 = b?.second, bloodPressure = b?.third) }
        before = null
        val result = "Table test $why after ${((end - start) / 60_000L)} min\n" + summary(notes)
        p.tableResult = result; p.tableNotes = ""; p.tableStart = 0L
        WatchState.log("Table test $why")
        state.value = State(result = result)
        svc?.alert(3, "Table test finished", "You can wear the watch again. Open Device → Table test to send the result.")
    }

    private fun note(kind: String, value: String) {
        if (notes.size >= 400) return
        notes.add("${minute()}|$kind|$value")
        prefs?.tableNotes = notes.joinToString("\n")
    }

    /** Called for every message from the watch; only health values from during the test are written down. */
    fun onReport(r: Protocol.Report, raw: ByteArray) {
        if (!state.value.running) return
        fun saved(t: Long, kind: String, value: String) {
            if (t >= start && seenSaved.add("$kind$t$value")) note(kind, value)
        }
        when (r) {
            is Protocol.Report.HeartRate -> note("live heart", r.bpm?.toString() ?: "none(${raw.lastOrNull()?.let { "%02X".format(it) }})")
            is Protocol.Report.HrSample -> saved(r.time.timeInMillis, "saved heart", "${r.bpm}")
            is Protocol.Report.Spo2 -> note("live oxygen", "${r.value}")
            is Protocol.Report.Spo2Sample -> saved(r.time.timeInMillis, "saved oxygen", "${r.value}")
            is Protocol.Report.BloodPressure -> note("live pressure", "${r.sys}/${r.dia}")
            is Protocol.Report.BpSample -> saved(r.time.timeInMillis, "saved pressure", "${r.sys}/${r.dia}")
            is Protocol.Report.OtherSample -> saved(r.time.timeInMillis, "saved 510B", "${r.a},${r.b}")
            is Protocol.Report.HealthSample -> saved(r.time.timeInMillis, "hour frame", "steps ${r.steps} hr ${r.bpm} ox ${r.spo2} bp ${r.sys}/${r.dia}")
            is Protocol.Report.Battery -> if (r.charging) { note("info", "on charger"); main.post { finish("stopped: watch was put on the charger") } }
            is Protocol.Report.Unknown -> note("unknown", "%04X".format(r.code))
            else -> {}
        }
    }

    /** "live heart @5: 72 x20, 71 x3" – short enough to send. */
    internal fun summary(notes: List<String>): String {
        if (notes.isEmpty()) return "The watch sent no readings."
        val groups = LinkedHashMap<String, ArrayList<Pair<String, Int>>>()
        for (n in notes) {
            val (m, kind, value) = n.split('|', limit = 3).takeIf { it.size == 3 } ?: continue
            val list = groups.getOrPut("$kind @$m") { ArrayList() }
            val last = list.lastOrNull()
            if (last != null && last.first == value) list[list.size - 1] = value to last.second + 1 else list.add(value to 1)
        }
        return groups.entries.joinToString("\n") { (k, v) ->
            "$k: " + v.joinToString(", ") { (x, c) -> if (c > 1) "$x x$c" else x }
        }.take(3000)
    }
}

/** Device → Table test. */
@Composable
fun TableTestPage(onBack: () -> Unit) {
    val t by TableTest.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTitle("Table test", onBack)
        Section {
            Text("Helps the app learn when nobody is wearing the watch.", fontWeight = FontWeight.SemiBold)
            Text("1. Take the watch off. Don't put it on the charger.\n2. Lay it on a table, near the phone.\n3. Tap Start and leave it for ${TableTest.MINUTES} minutes.",
                fontSize = 14.sp, lineHeight = 21.sp)
            if (t.running) {
                LinearProgressIndicator(progress = { 1f - t.minutesLeft / TableTest.MINUTES.toFloat() }, modifier = Modifier.fillMaxWidth())
                Text("Running – ${t.minutesLeft} min left", fontWeight = FontWeight.SemiBold)
                Hint("Want to wear the watch now? Tap Stop first. Readings during the test are left out of your charts.", Warn)
                OutlinedButton(onClick = { TableTest.stop() }, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
            } else {
                Button(onClick = { TableTest.start(ctx) }, modifier = Modifier.fillMaxWidth()) { Text("Start") }
                t.note?.let { Hint(it, Warn) }
            }
        }
        if (!t.running && t.result.isNotBlank()) Section("Last result") {
            Text(t.result, fontSize = 12.sp, lineHeight = 17.sp)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = { Feedback.open(ctx, "log", "Watch-on-table test", t.result) }, modifier = Modifier.fillMaxWidth()) { Text("Send result") }
                Hint("Opens GitHub with the result filled in. Tap \"Create\" there to send. That page is public.")
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
