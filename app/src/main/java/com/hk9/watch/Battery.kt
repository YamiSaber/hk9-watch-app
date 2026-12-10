package com.hk9.watch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Device → Battery: level, time left, last full charge, 48-hour chart and alerts. */
@Composable
fun BatteryPage(prefs: Prefs, onBack: () -> Unit) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    var alerts by remember { mutableStateOf(prefs.batteryAlerts) }
    // re-read the saved history whenever a new reading arrives
    val history = remember(st.battery, st.charging) { WatchState.batteryHistory(prefs) }
    val pct = st.battery
    val color = when { (pct ?: 100) <= 15 -> Bad; (pct ?: 100) <= 35 -> Warn; else -> Good }
    val left = WatchState.batteryHoursLeft(prefs, pct)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTitle("Battery", onBack)
        Section {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(pct?.let { "$it" } ?: "–", fontSize = 44.sp, fontWeight = FontWeight.Bold, color = color)
                Text("%", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                Spacer(Modifier.weight(1f))
                Pill(when {
                    st.batteryFull -> "Fully charged"
                    st.charging -> "Charging"
                    st.conn != Conn.CONNECTED -> "Not connected"
                    else -> "On battery"
                }, if (st.charging) Good else color)
            }
            LinearProgressIndicator(progress = { (pct ?: 0) / 100f }, color = color,
                modifier = Modifier.fillMaxWidth().height(8.dp))
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(when {
                        st.charging -> "–"
                        left != null -> WatchState.formatHoursLeft(left).removePrefix("about ")
                        else -> "Learning…"
                    }, fontWeight = FontWeight.SemiBold)
                    Text("time left", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(if (prefs.lastFullCharge > 0) WatchState.formatAgo(prefs.lastFullCharge) else "–", fontWeight = FontWeight.SemiBold)
                    Text("last full charge", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            history.lastOrNull()?.let { Hint("Last reading ${WatchState.formatAgo(it.time)} · checked every 10 min (every minute while charging)") }
            OutlinedButton(onClick = { svc()?.refreshBattery() }, Modifier.fillMaxWidth()) { Text("Check now") }
        }

        val now = System.currentTimeMillis()
        val span = 48 * 3600_000L
        val pts = history.filter { now - it.time <= span }
            .map { ((it.time - (now - span)) / 3_600_000f) to it.percent }
        Section("Last 48 hours") {
            if (pts.size < 2) Hint("The chart fills in as the app reads the battery (every 10 minutes while connected).")
            else LineChart(pts, color, xMax = 48f, xLabels = listOf("48 h ago", "36 h", "24 h", "12 h", "now"))
        }

        Section("Alerts") {
            SwitchRow("Battery full and low alerts", alerts,
                sub = "A notification when the watch is fully charged, and at 15% and 5%.") {
                alerts = it; prefs.batteryAlerts = it
            }
        }
        Hint("Time left is worked out from how fast the battery dropped since you unplugged the watch. It gets more accurate after a few hours.",
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
        Spacer(Modifier.height(24.dp))
    }
}
