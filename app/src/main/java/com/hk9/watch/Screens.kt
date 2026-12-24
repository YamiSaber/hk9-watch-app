package com.hk9.watch

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Checkbox
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bloodtype
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun svc(): WatchService? = WatchService.instance

/** Steps → km and kcal using the profile (rough, like other watch apps). */
fun kmFor(steps: Int, prefs: Prefs) = steps * prefs.heightCm * 0.415 / 100_000.0
fun kcalFor(steps: Int, prefs: Prefs) = steps * 0.04 * prefs.weightKg / 70.0

fun ago(t: Long): String {
    if (t <= 0) return "never"
    val m = (System.currentTimeMillis() - t) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 24 * 60 -> "${m / 60} h ago"
        else -> "${m / 1440} d ago"
    }
}

@Composable
fun ConnBanner(st: UiState) {
    if (st.awaitingWatchConfirm && st.conn != Conn.DISCONNECTED) {
        Section {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Filled.TouchApp, Warn, 40); Gap(12)
                Column(Modifier.weight(1f)) {
                    Text("Check your watch", fontWeight = FontWeight.SemiBold)
                    Hint("Tap Connect / ✓ on the watch screen to allow this phone.")
                }
            }
        }
    } else if (st.conn != Conn.CONNECTED) {
        Text(
            if (st.conn == Conn.CONNECTING) "Connecting to the watch…" else "Watch not connected – changes are saved and sent when it connects.",
            color = Warn, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp)
        )
    }
}

// ======================= TODAY =======================

val TODAY_CARDS = listOf(
    "morning" to "Morning report (5–12 h)",
    "weather" to "Weather",
    "rings" to "Activity rings",
    "sleep" to "Sleep",
    "health" to "Health readings",
    "trends" to "Trends",
    "awards" to "Streaks & awards",
    "actions" to "Quick actions",
)

@Composable
fun TodayScreen(prefs: Prefs, openHealth: (Int) -> Unit, openDevice: (String?) -> Unit, openFaces: () -> Unit) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? MainActivity

    if (prefs.deviceAddress == null || st.conn == Conn.SCANNING) {
        PairScreen(st, activity)
        return
    }

    var editing by remember { mutableStateOf(false) }
    var order by remember {
        mutableStateOf(prefs.todayOrder.split(',').filter { id -> TODAY_CARDS.any { it.first == id } }
            .let { saved ->
                // Sleep goes right under the health readings (also moved there once for older layouts).
                var withSleep = saved
                if ("sleep" in withSleep && !prefs.sleepMoved) withSleep = withSleep.filter { it != "sleep" }
                if ("sleep" !in withSleep && withSleep.isNotEmpty()) {
                    withSleep = withSleep.toMutableList().apply {
                        val at = indexOf("health").takeIf { it >= 0 }?.plus(1) ?: (indexOf("rings") + 1)
                        add(at.coerceIn(0, size), "sleep")
                    }
                    if (!prefs.sleepMoved) prefs.todayOrder = withSleep.joinToString(",")
                }
                prefs.sleepMoved = true
                withSleep + TODAY_CARDS.map { it.first }.filter { it !in withSleep }
            })
    }
    var hidden by remember { mutableStateOf(prefs.todayHidden) }

    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greet = when (hour) { in 5..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }
    val dateText = remember { SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(Date()) }
    val daily = remember(st.history) { WatchState.dailySteps(st.history, 60) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle(greet, sub = dateText) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                WatchChip(st) { openDevice(null) }
                // Weather at a glance in the header, like the top of Apple's and Samsung's home screens.
                val w = st.weather
                if (prefs.weatherOn && w != null) {
                    Row(Modifier.padding(end = 8.dp).clickable { openDevice("weather") }) {
                        Pill("${weatherEmoji(w.code)} ${temp(w.tempC, prefs)}", MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        ConnBanner(st)

        // New version banner (from the cloud build).
        val upd by Updater.state.collectAsStateWithLifecycle()
        upd.available?.let { rel ->
            Section {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Filled.Sync, Good, 38); Gap(12)
                    Column(Modifier.weight(1f)) {
                        Text("Update available", fontWeight = FontWeight.SemiBold)
                        Hint(rel.name)
                    }
                    Button(onClick = { activity?.let { Updater.downloadAndInstall(it) } }, enabled = upd.progress == null) {
                        Text(if (upd.progress != null) "${((upd.progress ?: 0f) * 100).toInt()}%" else "Install")
                    }
                }
                upd.message?.let { Hint(it, Warn) }
            }
        }

        var batteryOk by remember { mutableStateOf(activity?.batteryUnrestricted() ?: true) }
        if (!batteryOk) {
            Section {
                Text("Keep the watch connected", fontWeight = FontWeight.SemiBold)
                Hint("Android may pause this app in the background, which disconnects the watch. Allow it to run unrestricted – the app already uses a low-power link.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { activity?.askBatteryUnrestricted() }) { Text("Allow") }
                    TextButton(onClick = { batteryOk = activity?.batteryUnrestricted() ?: true }) { Text("Check again") }
                }
            }
        }

        if (st.findingPhone) {
            Button(
                onClick = { svc()?.stopFindPhone() },
                colors = ButtonDefaults.buttonColors(containerColor = Bad),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            ) { Text("Stop ringing – your watch is finding the phone") }
        }

        if (editing) {
            Section("Edit Today – show, hide and reorder") {
                order.forEachIndexed { i, id ->
                    val name = TODAY_CARDS.first { it.first == id }.second
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = id !in hidden, onCheckedChange = { show ->
                            hidden = if (show) hidden - id else hidden + id
                            prefs.todayHidden = hidden
                        })
                        Text(name, Modifier.weight(1f))
                        IconButton(onClick = {
                            if (i > 0) { order = order.toMutableList().apply { add(i - 1, removeAt(i)) }; prefs.todayOrder = order.joinToString(",") }
                        }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move up") }
                        IconButton(onClick = {
                            if (i < order.lastIndex) { order = order.toMutableList().apply { add(i + 1, removeAt(i)) }; prefs.todayOrder = order.joinToString(",") }
                        }, enabled = i < order.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, "Move down") }
                    }
                }
                Button(onClick = { editing = false }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
            }
        }

        for (id in order) {
            if (id in hidden) continue
            when (id) {
                "morning" -> if (hour in 5..11) MorningReport(st, daily, prefs)
                "rings" -> RingsCard(st, prefs) { openHealth(0) }
                "sleep" -> SleepCard(st, compact = prefs.sleepCardStyle == 0) { openHealth(4) }
                "health" -> HealthTiles(st, openHealth) { openDevice("battery") }
                "trends" -> TrendsCard(st, daily, prefs) { openHealth(it) }
                "awards" -> AwardsCard(daily, prefs)
                "weather" -> if (prefs.weatherOn) st.weather?.let { w -> WeatherCard(w, prefs) { openDevice("weather") } }
                "actions" -> Section("Quick actions") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        QuickAction(Icons.Filled.Watch, "Find watch") { svc()?.findWatch() }
                        QuickAction(Icons.Filled.Sync, if (st.syncing) "Syncing…" else "Sync", active = st.syncing) {
                            svc()?.syncAll() ?: WatchState.set { it.copy(syncNote = "App is starting – try again in a moment") }
                        }
                        QuickAction(Icons.Filled.Favorite, if (st.measuringHr) "Stop HR" else "Measure",
                            active = st.measuringHr) { svc()?.measureHeartRate(!st.measuringHr) }
                        QuickAction(Icons.Filled.Palette, "Faces") { openFaces() }
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Hint(st.syncNote?.let { "$it · last synced ${ago(st.lastSync)}" } ?: "Last synced ${ago(st.lastSync)}",
                if (st.syncNote?.startsWith("Synced") == false) Warn else MaterialTheme.colorScheme.onSurfaceVariant,
                Modifier.weight(1f).padding(start = 10.dp))
            TextButton(onClick = { editing = !editing }) { Text(if (editing) "Done" else "Edit Today") }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RingsCard(st: UiState, prefs: Prefs, onClick: () -> Unit) {
    val hourly = remember(st.history) { WatchState.hourlySteps(st.history) }
    val steps = st.steps ?: hourly.sum().takeIf { it > 0 } ?: 0
    val goal = prefs.stepGoal.coerceAtLeast(1)
    val km = kmFor(steps, prefs); val kmGoal = kmFor(goal, prefs)
    val kcal = kcalFor(steps, prefs); val kcalGoal = kcalFor(goal, prefs)
    Section(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Rings(
                listOf(steps / goal.toFloat(), (km / kmGoal).toFloat(), (kcal / kcalGoal).toFloat()),
                listOf(RingMove, RingDistance, RingEnergy),
                Modifier.size(118.dp), strokeDp = 13
            )
            Gap(18)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                RingLegend("Steps", "%,d".format(steps), "/ %,d".format(goal), RingMove)
                RingLegend("Distance", "%.2f".format(km), "km", RingDistance)
                RingLegend("Energy", "%.0f".format(kcal), "kcal", RingEnergy)
            }
        }
        if (hourly.any { it > 0 }) {
            BarChart(hourly.map { it.toFloat() }, RingMove,
                labels = listOf("00", "", "", "", "", "", "06", "", "", "", "", "", "12", "", "", "", "", "", "18", "", "", "", "", ""),
                highlight = Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        }
    }
}

@Composable
private fun HealthTiles(st: UiState, openHealth: (Int) -> Unit, openDevice: () -> Unit) {
    // Watch lying on a table: don't show its pulse as yours. Oxygen and pressure always stay visible.
    val notWorn = remember(st.history, st.sleep) { WatchState.hideSuspicious && WatchState.notWornNow(st.history) }
    val test by TableTest.state.collectAsStateWithLifecycle()
    val paused = test.running || st.charging
    if (paused || notWorn) Hint(when {
        st.charging -> "Watch is charging – health readings resume when you wear it again."
        test.running -> "Table test running – health readings resume when it ends."
        else -> "Waiting for you – the watch doesn't seem to be on your wrist, so heart rate is paused."
    },
        Warn, Modifier.padding(horizontal = 22.dp, vertical = 4.dp))
    val hr = st.heartRate.takeIf { !paused && !notWorn }
    val ox = st.spo2.takeIf { !paused }
    val bp = st.bloodPressure.takeIf { !paused }
    Row(Modifier.padding(horizontal = 14.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HealthTile(Icons.Filled.Favorite, HeartColor, "Heart rate", hr?.toString() ?: "–", "bpm",
            Modifier.weight(1f), Ranges.heart(hr)) { openHealth(1) }
        HealthTile(Icons.Filled.WaterDrop, OxygenColor, "Blood oxygen", ox?.toString() ?: "–", "%",
            Modifier.weight(1f), Ranges.oxygen(ox)) { openHealth(2) }
    }
    Row(Modifier.padding(horizontal = 14.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HealthTile(Icons.Filled.Bloodtype, PressureColor, "Blood pressure", bp ?: "–", "mmHg",
            Modifier.weight(1f), Ranges.pressure(bp)) { openHealth(3) }
        HealthTile(if (st.charging) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryStd,
            when { (st.battery ?: 100) <= 15 -> Bad; (st.battery ?: 100) <= 35 -> Warn; else -> Good },
            "Watch battery", st.battery?.toString() ?: "–", "%", Modifier.weight(1f), onClick = openDevice)
    }
}

/** A short start-of-day summary, like Honor's morning report. */
@Composable
private fun MorningReport(st: UiState, daily: IntArray, prefs: Prefs) {
    val yesterday = daily.getOrNull(daily.size - 2) ?: 0
    val night = remember(st.history) {
        WatchState.dayPoints(WatchState.display(st.history), { it.bpm?.takeIf { b -> b in 20..250 } }, 0).filter { it.first < 8f }.minOfOrNull { it.second }
    }
    val slept = remember(st.sleep) { WatchState.lastNight(st.sleep) }
    val w = st.weather
    val left = WatchState.batteryHoursLeft(prefs, st.battery)
    Section("Morning report") {
        ReportLine("😴", slept?.let {
            val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
            "Slept ${fmtMinutes(it.asleep)}, ${tf.format(Date(it.start))} – ${tf.format(Date(it.end))} (deep ${fmtMinutes(it.deep)})"
        } ?: "No sleep from last night yet")
        ReportLine("👣", if (yesterday == 0) "No steps saved for yesterday"
            else "Yesterday: %,d steps%s".format(yesterday, if (yesterday >= prefs.stepGoal) " – goal reached ✓" else " (goal %,d)".format(prefs.stepGoal)))
        if (night != null) ReportLine("❤️", "Lowest heart rate overnight: $night bpm")
        if (prefs.weatherOn && w != null && w.days.isNotEmpty()) {
            val (code, max, min) = w.days[0]
            ReportLine(weatherEmoji(code), "Today ${Weather.describe(code).lowercase()}, ${temp(min, prefs)} – ${temp(max, prefs)}")
        }
        if (st.battery != null) ReportLine("🔋", "Watch ${st.battery}%" + (left?.let { " · " + WatchState.formatHoursLeft(it) } ?: ""))
    }
}

@Composable
private fun ReportLine(emoji: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(emoji, fontSize = 18.sp); Gap(10); Text(text, fontSize = 14.sp)
    }
}

/** Compares the last 7 days with the 4 weeks before (like Apple's Trends). */
@Composable
private fun TrendsCard(st: UiState, daily: IntArray, prefs: Prefs, open: (Int) -> Unit) {
    val recent = daily.takeLast(7).filter { it > 0 }
    val before = daily.toList().dropLast(7).takeLast(28).filter { it > 0 }
    val restHr = remember(st.history) {
        (0 until 28).mapNotNull { d -> WatchState.dayPoints(WatchState.display(st.history), { it.bpm?.takeIf { b -> b in 20..250 } }, d).minOfOrNull { it.second } }
    }
    val spo2 = remember(st.history) {
        (0 until 28).mapNotNull { d ->
            WatchState.dayPoints(WatchState.display(st.history), { it.spo2?.takeIf { v -> v in 50..100 } }, d).map { it.second }.takeIf { it.isNotEmpty() }?.average()
        }
    }
    Section("Trends") {
        if (recent.isEmpty() && restHr.isEmpty()) {
            Hint("Trends appear after a few days of wearing the watch. They compare this week with the weeks before.")
        }
        if (recent.isNotEmpty()) TrendRow(Icons.Filled.DirectionsWalk, RingMove, "Daily steps",
            "%,d".format(recent.average().toInt()), before.takeIf { it.size >= 3 }?.average(), recent.average(), higherIsGood = true) { open(0) }
        if (restHr.size >= 2) TrendRow(Icons.Filled.Favorite, HeartColor, "Resting heart rate",
            "${restHr.take(7).average().toInt()} bpm", restHr.drop(7).takeIf { it.size >= 3 }?.average(), restHr.take(7).average(), higherIsGood = false) { open(1) }
        if (spo2.size >= 2) TrendRow(Icons.Filled.WaterDrop, OxygenColor, "Blood oxygen",
            "${spo2.take(7).average().toInt()}%", spo2.drop(7).takeIf { it.size >= 3 }?.average(), spo2.take(7).average(), higherIsGood = true) { open(2) }
    }
}

@Composable
private fun TrendRow(icon: ImageVector, color: Color, label: String, value: String, before: Double?, now: Double,
                     higherIsGood: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, color); Gap(12)
        Column(Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.Medium)
            Hint(if (before == null) "7-day average · building your baseline" else "7-day average vs the 4 weeks before")
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(value, fontWeight = FontWeight.Bold)
            if (before != null && before > 0) {
                val pct = ((now - before) / before * 100).toInt()
                val up = pct > 0
                val good = if (pct == 0) true else (up == higherIsGood)
                Text(if (pct == 0) "steady" else "${if (up) "▲" else "▼"} ${kotlin.math.abs(pct)}%",
                    fontSize = 12.sp, color = if (good) Good else Warn, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Goal streaks and personal records, worked out from saved history (like Apple's Awards). */
@Composable
private fun AwardsCard(daily: IntArray, prefs: Prefs) {
    val goal = prefs.stepGoal
    // Current streak counts today only if the goal is already reached.
    var streak = 0
    var i = daily.lastIndex
    if (i >= 0 && daily[i] < goal) i--
    while (i >= 0 && daily[i] >= goal) { streak++; i-- }
    var longest = 0; var run = 0
    for (v in daily) { run = if (v >= goal) run + 1 else 0; longest = maxOf(longest, run) }
    val best = daily.maxOrNull() ?: 0
    val goalDays = daily.count { it >= goal }
    val badges = buildList {
        if (best >= 10_000) add("🏅 10K day")
        if (best >= 20_000) add("🏆 20K day")
        if (longest >= 7) add("🔥 7-day streak")
        if (goalDays >= 30) add("⭐ 30 goal days")
        if (daily.takeLast(7).all { it >= goal } && daily.size >= 7) add("💯 Perfect week")
    }
    Section("Streaks & awards") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Stat("Current streak", "$streak d", RingMove)
            Stat("Longest", "$longest d")
            Stat("Best day", if (best >= 1000) "%.1fk".format(best / 1000f) else "$best")
        }
        if (badges.isEmpty()) Hint("Reach your step goal on more days to earn badges. Records come from the last 60 days on this phone.")
        else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { badges.take(3).forEach { Pill(it, Warn) } }
    }
}

@Composable
private fun WeatherCard(w: WeatherNow, prefs: Prefs, onClick: () -> Unit) {
    Section(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Filled.WbSunny, Warn, 44); Gap(14)
            Column(Modifier.weight(1f)) {
                Text(w.city, fontWeight = FontWeight.SemiBold)
                Hint("${Weather.describe(w.code)} · updated ${ago(w.updated)}")
            }
            Text(temp(w.tempC, prefs), fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
        ForecastRow(w, prefs)
    }
}

fun temp(c: Int, prefs: Prefs) = if (prefs.celsius) "$c°" else "${c * 9 / 5 + 32}°"

@Composable
fun ForecastRow(w: WeatherNow, prefs: Prefs) {
    val days = remember(w) {
        val f = SimpleDateFormat("EEE", Locale.getDefault())
        w.days.indices.map { i ->
            if (i == 0) "Today" else f.format(Date(System.currentTimeMillis() + i * 86_400_000L))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        w.days.take(7).forEachIndexed { i, (code, max, min) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(days[i].take(3), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(weatherEmoji(code), fontSize = 18.sp)
                Text(temp(max, prefs), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(temp(min, prefs), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

fun weatherEmoji(code: Int) = when (code) {
    0 -> "☀️"; 1, 2 -> "⛅"; 3 -> "☁️"; 45, 48 -> "🌫️"
    in 51..67, in 80..82 -> "🌧️"; in 71..77, 85, 86 -> "❄️"; in 95..99 -> "⛈️"; else -> "🌡️"
}

@Composable
private fun WatchChip(st: UiState, onClick: () -> Unit) {
    val color = when (st.conn) { Conn.CONNECTED -> Good; Conn.DISCONNECTED -> Bad; else -> Warn }
    Row(Modifier.padding(end = 8.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Pill(
            when (st.conn) {
                Conn.CONNECTED -> "● ${st.battery?.let { "$it%" } ?: "On"}"
                Conn.CONNECTING -> "● Connecting"
                Conn.SCANNING -> "● Scanning"
                Conn.DISCONNECTED -> "● Offline"
            }, color
        )
    }
}

@Composable
private fun RingLegend(label: String, value: String, unit: String, color: Color) {
    Column {
        Text(label, fontSize = 12.sp, color = color, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Gap(4)
            Text(unit, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

@Composable
private fun HealthTile(icon: ImageVector, color: Color, label: String, value: String, unit: String,
                       modifier: Modifier, range: Ranges.Label? = null, onClick: () -> Unit) {
    Tile(modifier, onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
            Gap(6)
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Gap(4)
            Text(unit, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 5.dp))
        }
        range?.let { Pill(it.text, it.color) }
    }
}

@Composable
fun QuickAction(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center) {
            IconBadge(icon, if (active) HeartColor else Accent, 46)
        }
        VGap(6)
        Text(label, fontSize = 12.sp)
    }
}

// ======================= PAIRING =======================

@Composable
private fun PairScreen(st: UiState, activity: MainActivity?) {
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Add your watch", sub = "Welcome")
        Section {
            Text("1. Unbind the watch in WearFit Pro and close that app.\n" +
                "2. Keep the watch next to the phone.\n" +
                "3. Tap Scan and pick the entry WITHOUT \"Call\" in its name.\n" +
                "4. When the watch asks, tap Connect / ✓ on the watch.", fontSize = 14.sp, lineHeight = 21.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    val act = activity
                    when {
                        act != null && !act.hasBluetoothPermission() -> act.requestPermissionsAgain()
                        svc() != null -> svc()?.startScan()
                        act != null -> WatchService.start(act, WatchService.ACTION_SCAN)
                    }
                }) { Text(if (st.conn == Conn.SCANNING) "Scanning…" else "Scan") }
                if (st.conn == Conn.SCANNING) {
                    Gap(12); CircularProgressIndicator(Modifier.size(22.dp))
                    Gap(12); TextButton(onClick = { svc()?.stopScan() }) { Text("Stop") }
                }
            }
        }
        val list = st.found.sortedWith(compareBy<FoundDevice> { it.isAudioSide }.thenByDescending { it.rssi })
        LazyColumn {
            items(list, key = { it.address }) { d ->
                val likely = d.name.startsWith("HK", true) || d.name.contains("ultra", true)
                Row(
                    Modifier.fillMaxWidth().clickable { svc()?.pick(d) }.padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconBadge(if (d.isAudioSide) Icons.Filled.PhoneAndroid else Icons.Filled.Watch,
                        if (likely && !d.isAudioSide) Good else MaterialTheme.colorScheme.onSurfaceVariant)
                    Gap(12)
                    Column {
                        Text(d.name, fontWeight = if (likely && !d.isAudioSide) FontWeight.Bold else FontWeight.Normal)
                        Hint(
                            when {
                                d.isAudioSide -> "Audio/call side – not this one · ${d.rssi} dBm"
                                likely -> "Looks like your watch · ${d.rssi} dBm"
                                else -> "${d.address} · ${d.rssi} dBm"
                            },
                            if (likely && !d.isAudioSide) Good else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 20.dp))
            }
        }
    }
}

// ======================= HEALTH =======================

private val METRICS = listOf("Activity", "Heart", "Oxygen", "Pressure", "Sleep")

@Composable
fun HealthScreen(prefs: Prefs, startMetric: Int = 0) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var metric by remember(startMetric) { mutableIntStateOf(startMetric) }
    var range by remember { mutableIntStateOf(0) } // 0 day, 1 week, 2 month
    var daysAgo by remember { mutableIntStateOf(0) }
    var showList by remember { mutableStateOf(false) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) try {
            val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { out ->
                out.write("time,steps,heart_bpm,spo2_percent,blood_pressure,on_charger\n")
                st.history.sortedBy { it.timeMillis }.forEach { s ->
                    out.write("${f.format(Date(s.timeMillis))},${s.steps ?: ""},${s.bpm ?: ""},${s.spo2 ?: ""},${s.bp ?: ""},${if (s.charger) "yes" else ""}\n")
                }
            }
            WatchState.log("Exported ${st.history.size} readings")
        } catch (e: Exception) { WatchState.log("Export failed: ${e.message}") }
    }

    val color = listOf(RingMove, HeartColor, OxygenColor, PressureColor, SleepColor)[metric.coerceIn(0, 4)]
    // Heart readings left out of the chart as "not worn" stay visible in the list, with a mark.
    val maybeOff = remember(st.history, st.sleep) {
        if (WatchState.hideSuspicious) WatchState.notWornTimes(st.history, st.sleep) else emptySet()
    }
    val dayLabel = when (daysAgo) {
        0 -> "Today"; 1 -> "Yesterday"
        else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(WatchState.startOfDay(daysAgo)))
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ScreenTitle("Health", sub = "${st.history.size} readings saved") {
                TextButton(onClick = { svc()?.fetchActivity() }) { Text("Refresh") }
            }
        }
        item { ConnBanner(st) }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                METRICS.forEachIndexed { i, m ->
                    FilterChip(selected = metric == i, onClick = { metric = i }, label = { Text(m, fontSize = 13.sp) })
                }
            }
        }
        if (metric == 4) {
            item { SleepDetail(st) }
        } else {
        item {
            Section {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    listOf("Day", "Week", "Month").forEachIndexed { i, r ->
                        FilterChip(selected = range == i, onClick = { range = i }, label = { Text(r) }); Gap(4)
                    }
                    Spacer(Modifier.weight(1f))
                    if (range == 0) {
                        IconButton(onClick = { daysAgo = (daysAgo + 1).coerceAtMost(WatchState.oldestDay(st.history)) }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day")
                        }
                        Text(dayLabel, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        IconButton(onClick = { daysAgo = (daysAgo - 1).coerceAtLeast(0) }, enabled = daysAgo > 0) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day")
                        }
                    } else Text(if (range == 1) "7 days" else "30 days", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                MetricChart(WatchState.display(st.history), metric, if (range == 0) 0 else if (range == 1) 7 else 30, daysAgo, color, prefs)
            }
        }
        item { MeasureCard(st, metric) }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Readings · $dayLabel", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { showList = !showList }) { Text(if (showList) "Hide" else "Show") }
                TextButton(onClick = { exporter.launch("hk9-health.csv") }, enabled = st.history.isNotEmpty()) { Text("Export CSV") }
            }
        }
        if (showList) {
            val start = WatchState.startOfDay(daysAgo); val end = start + 86_400_000L
            val pick: (Sample) -> Boolean = when (metric) {
                0 -> { s -> s.steps != null }; 1 -> { s -> s.bpm != null }
                2 -> { s -> s.spo2 != null }; else -> { s -> s.bp != null }
            }
            val shown = WatchState.display(st.history).filter { it.timeMillis in start until end && pick(it) }
            val marked = if (metric != 1) emptyList() else st.history.filter {
                it.timeMillis in start until end && it.bpm != null && !it.charger && it.timeMillis in maybeOff }
            val rows = (shown + marked).sortedByDescending { it.timeMillis }
            val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
            if (rows.isEmpty()) item { Hint("Nothing saved for this day yet.", modifier = Modifier.padding(horizontal = 24.dp)) }
            items(rows) { s ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tf.format(Date(s.timeMillis)), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (metric == 1 && s.timeMillis in maybeOff) { Pill("Not worn?", Warn); Gap(8) }
                    else Ranges.forMetric(metric, s)?.let { Pill(it.text, it.color); Gap(8) }
                    Text(when (metric) {
                        0 -> "${s.steps} steps"; 1 -> "${s.bpm} bpm"; 2 -> "${s.spo2}%"; else -> "${s.bp} mmHg"
                    }, fontWeight = FontWeight.SemiBold, color = color)
                }
            }
        }
        }
        item {
            Hint("Readings from the watch are estimates and not medical measurements.", modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun MetricChart(history: List<Sample>, metric: Int, spanDays: Int, daysAgo: Int, color: Color, prefs: Prefs) {
    val week = spanDays > 0
    val n = spanDays.coerceAtLeast(1)
    val pick: (Sample) -> Int? = when (metric) {
        1 -> { s -> s.bpm?.takeIf { it in 20..250 } }
        2 -> { s -> s.spo2?.takeIf { it in 50..100 } }
        3 -> { s -> s.bp?.substringBefore('/')?.toIntOrNull() }
        else -> { s -> s.steps }
    }
    val weekLabels = remember(n) {
        val f = SimpleDateFormat(if (n <= 7) "EEEEE" else "d", Locale.getDefault())
        (n - 1 downTo 0).map { d -> if (n <= 7 || d % 7 == 0) f.format(Date(WatchState.startOfDay(d))) else "" }
    }
    val dayFmt = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }
    fun dayName(i: Int) = dayFmt.format(Date(WatchState.startOfDay(n - 1 - i)))
    if (metric == 0) {
        if (week) {
            val v = remember(history, n) { WatchState.dailySteps(history, n) }
            Summary(listOf("Average" to "%,d".format(v.average().toInt()), "Best" to "%,d".format(v.maxOrNull() ?: 0),
                "Goal days" to "${v.count { it >= prefs.stepGoal }}/$n"), color)
            BarChart(v.map { it.toFloat() }, color, labels = weekLabels, highlight = n - 1, goal = prefs.stepGoal.toFloat(),
                valueText = { "${dayName(it)}: %,d steps".format(v[it]) })
        } else {
            val v = remember(history, daysAgo) { WatchState.hourlySteps(history, daysAgo) }
            val total = v.sum()
            Summary(listOf("Steps" to "%,d".format(total), "km" to "%.2f".format(kmFor(total, prefs)),
                "kcal" to "%.0f".format(kcalFor(total, prefs))), color)
            BarChart(v.map { it.toFloat() }, color, valueText = { "%02d:00 – %02d:00: %,d steps".format(it, it + 1, v[it]) },
                labels = listOf("00", "", "", "", "", "", "06", "", "", "", "", "", "12", "", "", "", "", "", "18", "", "", "", "", ""))
        }
        return
    }
    val unit = when (metric) { 1 -> "bpm"; 2 -> "%"; else -> "mmHg" }
    val lowPick: (Sample) -> Int? = { s -> if (metric == 3) s.bp?.substringAfter('/')?.toIntOrNull() else null }
    /** Average; for pressure both numbers, like 124/79. */
    fun avg(list: List<Sample>): String {
        val up = list.mapNotNull(pick); if (up.isEmpty()) return "–"
        val low = list.mapNotNull(lowPick)
        return "${up.average().toInt()}" + if (low.isEmpty()) "" else "/${low.average().toInt()}"
    }
    // For pressure, lowest and highest show the whole reading (by its upper number).
    fun text(s: Sample?): String = if (s == null) "–" else if (metric == 3) s.bp ?: "–" else pick(s).toString()
    if (week) {
        val days = remember(history, n, metric) {
            (n - 1 downTo 0).map { d ->
                val a = WatchState.startOfDay(d); val b = WatchState.startOfDay(d - 1)
                history.filter { it.timeMillis in a until b && pick(it) != null }
            }
        }
        val all = days.flatten()
        Summary(listOf("Average" to avg(all), "Lowest" to text(all.minByOrNull { pick(it)!! }), "Highest" to text(all.maxByOrNull { pick(it)!! })), color)
        BarChart(days.map { d -> if (d.isEmpty()) 0f else d.mapNotNull(pick).average().toFloat() }, color, labels = weekLabels, highlight = n - 1,
            valueText = { i ->
                val d = days[i]
                if (d.isEmpty()) "${dayName(i)}: no readings"
                else "${dayName(i)}: average ${avg(d)} $unit · ${text(d.minByOrNull { pick(it)!! })} to ${text(d.maxByOrNull { pick(it)!! })}"
            })
    } else {
        val day = remember(history, daysAgo, metric) {
            val a = WatchState.startOfDay(daysAgo); val b = WatchState.startOfDay(daysAgo - 1)
            history.filter { it.timeMillis in a until b && pick(it) != null }.sortedBy { it.timeMillis }
        }
        val usual = remember(history, metric) { WatchState.usualRange(history, pick) }
        Summary(listOf("Average" to avg(day), "Lowest" to text(day.minByOrNull { pick(it)!! }), "Highest" to text(day.maxByOrNull { pick(it)!! })), color)
        if (day.isEmpty()) Hint("No readings for this day. Turn on Hourly health check (Device → Display & health) so the watch measures by itself.")
        else {
            val start = WatchState.startOfDay(daysAgo)
            val pts = remember(day) { day.map { ((it.timeMillis - start) / 3600_000f) to pick(it)!! } }
            val tf = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
            LineChart(pts, color, second = if (metric == 3) day.map(lowPick) else null, band = usual,
                valueText = { i -> "${tf.format(Date(day[i].timeMillis))} · ${text(day[i])} $unit" })
        }
        if (metric == 3) Hint("Top line: upper number (systolic). Bottom line: lower number (diastolic).")
        if (usual != null) Hint("Shaded: your usual range in the last 30 days, ${usual.first}–${usual.last} $unit${if (metric == 3) " (upper number)" else ""}. It is not a medical range.")
    }
}

@Composable
private fun Summary(items: List<Pair<String, String>>, color: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        items.forEachIndexed { i, (label, value) ->
            Stat(label, value, if (i == 0) color else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun MeasureCard(st: UiState, metric: Int) {
    if (metric == 0) return
    Section("Measure now") {
        when (metric) {
            1 -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (st.measuringHr) PulseDot(HeartColor)
                    Column(Modifier.weight(1f)) {
                        Text(when {
                            st.measuringHr && st.heartRate == null -> "Measuring…"
                            st.heartRate != null -> "${st.heartRate} bpm"
                            else -> "–"
                        }, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = HeartColor)
                        if (st.measuringHr) Hint("${st.hrSecondsLeft} s left · stay still")
                    }
                    Button(onClick = { svc()?.measureHeartRate(!st.measuringHr) }) {
                        Text(if (st.measuringHr) "Stop" else "Start")
                    }
                }
            }
            2 -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (st.measuringSpo2) PulseDot(OxygenColor)
                    Column(Modifier.weight(1f)) {
                        Text(when {
                            st.measuringSpo2 && st.spo2 == null -> "Measuring…"
                            st.spo2 != null -> "${st.spo2}%"
                            else -> "–"
                        }, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = OxygenColor)
                        if (st.measuringSpo2) Hint("${st.spo2SecondsLeft} s left · keep your arm still")
                    }
                    Button(onClick = { svc()?.measureSpo2(!st.measuringSpo2) }, enabled = st.spo2Supported != false) {
                        Text(if (st.measuringSpo2) "Stop" else "Start")
                    }
                }
                if (st.measuringSpo2) LinearProgressIndicator(progress = { 1f - st.spo2SecondsLeft / 40f },
                    modifier = Modifier.fillMaxWidth(), color = OxygenColor)
                st.spo2Note?.let { Hint(it, if (it.startsWith("Result")) Good else Warn) }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (st.measuringBp) PulseDot(PressureColor)
                    Column(Modifier.weight(1f)) {
                        Text(if (st.measuringBp) "Measuring…" else st.bloodPressure?.let { "$it mmHg" } ?: "–",
                            fontSize = 22.sp, fontWeight = FontWeight.Bold, color = PressureColor)
                        if (st.measuringBp) Hint("up to ${st.bpSecondsLeft} s · sit still, arm at heart height")
                    }
                    Button(onClick = { svc()?.measureBp(!st.measuringBp) }) { Text(if (st.measuringBp) "Stop" else "Start") }
                }
                st.bpNote?.let { Hint(it, if (it.startsWith("Result")) Good else Warn) }
                Hint("You can also start it on the watch; the result appears here.")
            }
        }
        if (metric == 1 && st.measuringHr) LinearProgressIndicator(
            progress = { 1f - st.hrSecondsLeft / 30f }, modifier = Modifier.fillMaxWidth(), color = HeartColor)
        st.hrNote?.let { if (metric == 1) Hint(it, Warn) }
        Hint("Keep the watch snug on your wrist and stay still while measuring.")
    }
}

/** A softly pulsing dot so you can see a measurement is running before the first number arrives. */
@Composable
fun PulseDot(color: Color) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse")
    val scale by t.animateFloat(0.6f, 1.15f, androidx.compose.animation.core.infiniteRepeatable(
        androidx.compose.animation.core.tween(600), androidx.compose.animation.core.RepeatMode.Reverse), label = "s")
    Box(Modifier.padding(end = 12.dp).size(28.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size((22f * scale).dp).background(color.copy(alpha = 0.25f), androidx.compose.foundation.shape.CircleShape))
        Box(Modifier.size(10.dp).background(color, androidx.compose.foundation.shape.CircleShape))
    }
}
