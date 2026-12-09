package com.hk9.watch

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ======================= DEVICE HUB =======================

@Composable
fun DeviceScreen(prefs: Prefs, page: String?, setPage: (String?) -> Unit, openFaces: () -> Unit) {
    BackHandler(enabled = page != null) { setPage(null) }
    val back = { setPage(null) }
    when (page) {
        "weather" -> WeatherPage(prefs, back)
        "display" -> DisplayPage(prefs, back)
        "notifications" -> NotificationsPage(prefs, back)
        "calls" -> CallsPage(prefs, back)
        "alarms" -> AlarmsPage(prefs, back)
        "reminders" -> RemindersPage(prefs, back)
        "profile" -> ProfilePage(prefs, back)
        "camera" -> CameraPage(back)
        "advanced" -> AdvancedPage(prefs, back)
        else -> DeviceHub(prefs, setPage, openFaces)
    }
}

@Composable
private fun DeviceHub(prefs: Prefs, open: (String) -> Unit, openFaces: () -> Unit) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? MainActivity
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle("Device", sub = "Your watch")
        ConnBanner(st)

        // ----- watch card: a big live preview, like Galaxy Wearable -----
        Section {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                WatchHero(st, prefs, Modifier.width(150.dp).clickable(onClick = openFaces))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(st.deviceName ?: "My watch", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    val (label, color) = when (st.conn) {
                        Conn.CONNECTED -> "Connected" to Good
                        Conn.CONNECTING -> "Connecting…" to Warn
                        Conn.SCANNING -> "Scanning…" to Warn
                        Conn.DISCONNECTED -> "Disconnected" to Bad
                    }
                    Pill(label, color)
                    if (st.firmware != null) Hint("Firmware ${st.firmware}")
                }
                if (st.battery != null) Column(horizontalAlignment = Alignment.End) {
                    Text("${st.battery}%", fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        color = when { st.battery!! <= 15 -> Bad; st.battery!! <= 35 -> Warn; else -> Good })
                    val left = WatchState.batteryHoursLeft(prefs, st.battery)
                    Hint(when {
                        st.batteryFull -> "fully charged"
                        st.charging -> "charging"
                        left != null -> WatchState.formatHoursLeft(left)
                        else -> "estimating time left…"
                    })
                }
            }
            if (st.protocolFound == false) Hint("This watch didn't show the expected WearFit service. Open Tools & log → Services and share it.", Warn)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (st.conn == Conn.CONNECTED || st.conn == Conn.CONNECTING) {
                    OutlinedButton(onClick = { svc()?.disconnect() }, Modifier.weight(1f)) { Text("Disconnect") }
                } else {
                    Button(onClick = { activity?.let { WatchService.start(it) } }, Modifier.weight(1f)) { Text("Connect") }
                }
                OutlinedButton(onClick = { svc()?.findWatch() }, Modifier.weight(1f)) { Text("Find watch") }
            }
        }

        // ----- the four things people change most (Galaxy Wearable style) -----
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Shortcut(Icons.Filled.Notifications, "Alerts", Bad, Modifier.weight(1f)) { open("notifications") }
            Shortcut(Icons.Filled.Palette, "Faces", RingMove, Modifier.weight(1f)) { openFaces() }
            Shortcut(Icons.Filled.Alarm, "Alarms", Warn, Modifier.weight(1f)) { open("alarms") }
            Shortcut(Icons.Filled.WbSunny, "Weather", OxygenColor, Modifier.weight(1f)) { open("weather") }
        }

        // ----- quick toggles -----
        var headsUp by remember { mutableStateOf(prefs.headsUp) }
        var quiet by remember { mutableStateOf(prefs.quietOn) }
        var lost by remember { mutableStateOf(prefs.lostReminder) }
        var hourly by remember { mutableStateOf(prefs.hourlyMeasure) }
        Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ToggleTile(Icons.Filled.PanTool, "Raise to wake", headsUp, Modifier.weight(1f)) {
                headsUp = it; prefs.headsUp = it; svc()?.syncSettings()
            }
            ToggleTile(Icons.Filled.DoNotDisturbOn, "Do not disturb", quiet, Modifier.weight(1f)) {
                quiet = it; prefs.quietOn = it; svc()?.syncSettings()
            }
        }
        Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ToggleTile(Icons.Filled.PhonelinkErase, "Lost-phone alert", lost, Modifier.weight(1f)) {
                lost = it; prefs.lostReminder = it; svc()?.syncSettings()
            }
            ToggleTile(Icons.Filled.Favorite, "Hourly health check", hourly, Modifier.weight(1f)) {
                hourly = it; prefs.hourlyMeasure = it; svc()?.syncSettings()
            }
        }

        Section("On the watch") {
            NavRow(Icons.Filled.Palette, RingMove, "Watch faces", "Switch faces · face studio with your photo") { openFaces() }
            NavRow(Icons.Filled.WbSunny, Warn, "Weather", if (prefs.weatherOn) (prefs.weatherCity ?: "Set your city") else "Off") { open("weather") }
            NavRow(Icons.Filled.Brightness6, OxygenColor, "Display & health", "Clock, wake, sleep, hourly checks") { open("display") }
            NavRow(Icons.Filled.PhotoCamera, PressureColor, "Camera remote", "Experimental") { open("camera") }
        }
        Section("Phone link") {
            NavRow(Icons.Filled.Notifications, Bad, "Notifications", if (prefs.notificationsOn) "On" else "Off") { open("notifications") }
            NavRow(Icons.Filled.Call, Good, "Calls & audio", if (prefs.callAudioWatch) "Talk on the watch" else "Talk on the phone") { open("calls") }
            NavRow(Icons.Filled.Alarm, Warn, "Alarms", "${(0 until ALARM_COUNT).count { prefs.alarm(it).on }} on") { open("alarms") }
            NavRow(Icons.Filled.Timer, RingDistance, "Reminders & quiet hours", "Move, lost phone, do not disturb") { open("reminders") }
        }
        Section("You") {
            NavRow(Icons.Filled.Person, Accent, "Profile & goals", "${prefs.stepGoal} steps a day") { open("profile") }
            NavRow(Icons.Filled.Build, MaterialTheme.colorScheme.onSurfaceVariant, "Tools & log", "Reboot, reset, pairing, raw commands") { open("advanced") }
        }
        TextButton(onClick = { svc()?.forget() }, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text("Change watch / unpair", color = Bad)
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** The HK9 drawn with its side buttons, showing your face-studio design and battery. */
@Composable
private fun WatchHero(st: UiState, prefs: Prefs, modifier: Modifier) {
    val ctx = LocalContext.current
    var bg by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(prefs.faceBg) {
        bg = withContext(Dispatchers.IO) { prefs.faceBg?.let { p -> if (File(p).exists()) BitmapFactory.decodeFile(p) else null } }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).aspectRatio(410f / 494f).clip(RoundedCornerShape(42.dp))
            .background(Color(0xFF3A3F47)).padding(7.dp)) {
            FacePreview(bg, prefs.faceStyle, FACE_COLORS[prefs.faceColor.coerceIn(0, FACE_COLORS.lastIndex)], st, Modifier.fillMaxSize())
        }
        // crown and button on the right side of the case
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(7.dp, 26.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF555B64)))
            Box(Modifier.size(6.dp, 18.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF555B64)))
        }
    }
}

@Composable
private fun Shortcut(icon: ImageVector, label: String, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconBadge(icon, tint, 34)
        VGap(5)
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ToggleTile(icon: ImageVector, label: String, on: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val accent = Accent
    Column(
        modifier.clip(RoundedCornerShape(20.dp))
            .background(if (on) accent.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onChange(!on) }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = if (on) accent else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, fontWeight = FontWeight.Medium, fontSize = 14.sp)
        Text(if (on) "On" else "Off", fontSize = 12.sp, color = if (on) accent else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Page(title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (onBack != null) PageTitle(title, onBack) else ScreenTitle(title, sub = "Make it yours")
        content()
        Spacer(Modifier.height(28.dp))
    }
}

// ======================= WATCH FACES =======================

private val FACE_STYLES = listOf("Classic", "Bold", "Minimal")
private val FACE_COLORS = listOf(Color.White, Color(0xFFFFD54F), Color(0xFF4FC3F7), Color(0xFFFF5C8A), Color(0xFF0B0D10))

@Composable
fun FacesScreen(prefs: Prefs, onBack: (() -> Unit)? = null) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var face by remember { mutableIntStateOf(prefs.builtInFace) }
    var style by remember { mutableIntStateOf(prefs.faceStyle) }
    var color by remember { mutableIntStateOf(prefs.faceColor) }
    var bg by remember { mutableStateOf<Bitmap?>(null) }
    val bgFile = remember { File(ctx.filesDir, "face_bg.jpg") }

    LaunchedEffect(Unit) {
        bg = withContext(Dispatchers.IO) { if (bgFile.exists()) BitmapFactory.decodeFile(bgFile.path) else null }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            bg = withContext(Dispatchers.IO) { cropForWatch(ctx, uri, bgFile) }
            prefs.faceBg = bgFile.path
        }
    }

    Page("Watch faces", onBack) {
        Section("Your design") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                FacePreview(bg, style, FACE_COLORS[color], st, Modifier.width(220.dp).aspectRatio(410f / 494f))
            }
        }
        Section("Built-in faces (experimental)") {
            Hint("Your HK9 firmware ignores the older switch command these numbers use, so they may do nothing. To help add real switching: keep the app connected, change the face on the watch (long-press the face), then share the log from Device → Tools & log.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..5).forEach { n -> FaceChip(n, face == n, Modifier.weight(1f)) { face = n; svc()?.setBuiltInFace(n) } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (6..10).forEach { n -> FaceChip(n, face == n, Modifier.weight(1f)) { face = n; svc()?.setBuiltInFace(n) } }
            }
        }

        Section("Face studio") {
            Hint("Design your own face: your photo, a layout and a colour. The preview above uses the watch's real screen shape (410 × 494).")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    Modifier.weight(1f)) { Text(if (bg == null) "Choose photo" else "Change photo") }
                if (bg != null) OutlinedButton(onClick = { bg = null; bgFile.delete(); prefs.faceBg = null }) { Text("Remove") }
            }
            Text("Style", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FACE_STYLES.forEachIndexed { i, s ->
                    FilterChip(selected = style == i, onClick = { style = i; prefs.faceStyle = i }, label = { Text(s) })
                }
            }
            Text("Time colour", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FACE_COLORS.forEachIndexed { i, c ->
                    Box(Modifier.size(34.dp).clip(CircleShape).background(c)
                        .border(if (color == i) 3.dp else 1.dp, if (color == i) Accent else MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable { color = i; prefs.faceColor = i })
                }
            }
            Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) { Text("Send to watch – coming in a later update") }
            Hint("Your HK9 uses a custom face file format that isn't public yet. The design is saved, and sending will be added once the format is worked out for your firmware.")
        }
    }
}

@Composable
private fun FaceChip(n: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val accent = Accent
    Box(
        modifier.aspectRatio(0.83f).clip(RoundedCornerShape(14.dp))
            .background(if (selected) accent.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(if (selected) 2.dp else 0.dp, if (selected) accent else Color.Transparent, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text("$n", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (selected) accent else MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun FacePreview(bg: Bitmap?, style: Int, color: Color, st: UiState, modifier: Modifier) {
    val now = Date()
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
    val date = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now)
    Box(modifier.clip(RoundedCornerShape(38.dp)).background(Color.Black)
        .border(BorderStroke(5.dp, Color(0xFF2E3238)), RoundedCornerShape(38.dp))) {
        if (bg != null) Image(bg.asImageBitmap(), contentDescription = "Face background",
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1B2A3A), Color(0xFF07090C)))))
        when (style) {
            1 -> Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                Text(date.uppercase(), color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(time, color = color, fontSize = 52.sp, fontWeight = FontWeight.Black, lineHeight = 52.sp)
                Text("♥ ${st.heartRate ?: "--"}   👣 ${st.steps ?: "--"}", color = color, fontSize = 11.sp)
            }
            2 -> Column(Modifier.align(Alignment.TopCenter).padding(top = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(time, color = color, fontSize = 34.sp, fontWeight = FontWeight.Light)
                Text(date, color = color.copy(alpha = 0.8f), fontSize = 11.sp)
            }
            else -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(date, color = color, fontSize = 13.sp)
                Text(time, color = color, fontSize = 48.sp, fontWeight = FontWeight.Bold)
                Text("${st.steps ?: "--"} steps · ${st.battery ?: "--"}%", color = color, fontSize = 11.sp)
            }
        }
    }
}

/** Load a photo, centre-crop it to the watch screen (410 × 494) and save it. */
private fun cropForWatch(ctx: Context, uri: Uri, out: File): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 410 && bounds.outHeight / (sample * 2) >= 494) sample *= 2
    val src = ctx.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }
    if (src == null) null else {
        val target = 410f / 494f
        val w: Int; val h: Int
        if (src.width.toFloat() / src.height > target) { h = src.height; w = (h * target).toInt() }
        else { w = src.width; h = (w / target).toInt() }
        val cropped = Bitmap.createBitmap(src, (src.width - w) / 2, (src.height - h) / 2, w, h)
        val scaled = Bitmap.createScaledBitmap(cropped, 410, 494, true)
        out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        scaled
    }
} catch (e: Exception) {
    WatchState.log("Photo failed: ${e.message}"); null
}

// ======================= WEATHER =======================

@Composable
private fun WeatherPage(prefs: Prefs, onBack: () -> Unit) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(prefs.weatherOn) }
    var celsius by remember { mutableStateOf(prefs.celsius) }
    var cityText by remember { mutableStateOf(prefs.weatherCity ?: "") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun update() {
        busy = true; msg = null
        val s = svc()
        if (s == null) { busy = false; msg = "Open the app with the watch connected first."; return }
        s.refreshWeather { err -> busy = false; msg = err ?: "Updated and sent to the watch." }
    }

    Page("Weather", onBack) {
        Section {
            SwitchRow("Show weather on the watch", on, sub = "Experimental · refreshes every 3 hours with a tiny download") {
                on = it; prefs.weatherOn = it; if (it) update()
            }
            OutlinedTextField(cityText, { cityText = it }, label = { Text("City") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    busy = true; msg = null
                    scope.launch {
                        val place = withContext(Dispatchers.IO) { try { Weather.findCity(cityText) } catch (_: Exception) { null } }
                        if (place == null) { busy = false; msg = "City not found (or no internet)." }
                        else {
                            prefs.weatherCity = place.name; prefs.weatherLat = place.lat.toFloat(); prefs.weatherLon = place.lon.toFloat()
                            cityText = place.name
                            update()
                        }
                    }
                }, enabled = !busy) { Text("Set city") }
                OutlinedButton(onClick = { update() }, enabled = !busy) { Text("Update now") }
                if (busy) CircularProgressIndicator(Modifier.size(22.dp))
            }
            msg?.let { Hint(it, if (it.startsWith("Updated")) Good else Warn) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = celsius, onClick = { celsius = true; prefs.celsius = true; st.weather?.let { svc()?.sendWeather(it) } }, label = { Text("°C") })
                FilterChip(selected = !celsius, onClick = { celsius = false; prefs.celsius = false; st.weather?.let { svc()?.sendWeather(it) } }, label = { Text("°F") })
            }
        }
        st.weather?.let { w ->
            Section(w.city) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(weatherEmoji(w.code), fontSize = 40.sp); Gap(12)
                    Column(Modifier.weight(1f)) {
                        Text(Weather.describe(w.code), fontWeight = FontWeight.SemiBold)
                        Hint("Updated ${ago(w.updated)}")
                    }
                    Text(temp(w.tempC, prefs), fontSize = 40.sp, fontWeight = FontWeight.Bold)
                }
                ForecastRow(w, prefs)
            }
        }
        if (st.weatherSupported == false) Hint("Your watch says it doesn't support weather, so it may ignore it.", Warn,
            Modifier.padding(horizontal = 22.dp))
        Hint("Weather data: Open-Meteo (free, no account). Only the city's coordinates are sent – no location permission needed.",
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
    }
}

// ======================= DISPLAY & HEALTH =======================

@Composable
private fun DisplayPage(prefs: Prefs, onBack: () -> Unit) {
    var is24h by remember { mutableStateOf(prefs.is24h) }
    var headsUp by remember { mutableStateOf(prefs.headsUp) }
    var hourly by remember { mutableStateOf(prefs.hourlyMeasure) }
    var sleepStart by remember { mutableIntStateOf(prefs.sleepStart) }
    var sleepEnd by remember { mutableIntStateOf(prefs.sleepEnd) }
    fun push() = svc()?.syncSettings()
    Page("Display & health", onBack) {
        Section("Display") {
            SwitchRow("24-hour clock", is24h) { is24h = it; prefs.is24h = it; svc()?.syncTime() }
            SwitchRow("Raise wrist to wake", headsUp) { headsUp = it; prefs.headsUp = it; push() }
            OutlinedButton(onClick = { svc()?.syncTime() }) { Text("Set watch time now") }
        }
        Section("Health monitoring") {
            SwitchRow("Hourly health check", hourly, sub = "Watch measures heart rate, oxygen and pressure by itself – fills your charts") {
                hourly = it; prefs.hourlyMeasure = it; push()
            }
            Hint("Turning this off saves some watch battery but leaves gaps in Health.")
        }
        Section("Sleep schedule") {
            TimeRow("Bedtime", sleepStart) { sleepStart = it; prefs.sleepStart = it; push() }
            TimeRow("Wake up", sleepEnd) { sleepEnd = it; prefs.sleepEnd = it; push() }
        }
    }
}

// ======================= REMINDERS =======================

@Composable
private fun RemindersPage(prefs: Prefs, onBack: () -> Unit) {
    var lost by remember { mutableStateOf(prefs.lostReminder) }
    var quietOn by remember { mutableStateOf(prefs.quietOn) }
    var quietStart by remember { mutableIntStateOf(prefs.quietStart) }
    var quietEnd by remember { mutableIntStateOf(prefs.quietEnd) }
    var sedOn by remember { mutableStateOf(prefs.sedentaryOn) }
    var sedStart by remember { mutableIntStateOf(prefs.sedentaryStart) }
    var sedEnd by remember { mutableIntStateOf(prefs.sedentaryEnd) }
    var sedInterval by remember { mutableIntStateOf(prefs.sedentaryInterval) }
    fun push() = svc()?.syncSettings()
    Page("Reminders & quiet hours", onBack) {
        Section("Move reminder") {
            SwitchRow("Remind me to move", sedOn, sub = "Buzz when you sit too long") { sedOn = it; prefs.sedentaryOn = it; push() }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Every", fontSize = 14.sp)
                listOf(30, 45, 60, 90).forEach { m ->
                    FilterChip(selected = sedInterval == m, enabled = sedOn,
                        onClick = { sedInterval = m; prefs.sedentaryInterval = m; push() }, label = { Text("${m}m") })
                }
            }
            TimeRow("From", sedStart, sedOn) { sedStart = it; prefs.sedentaryStart = it; push() }
            TimeRow("Until", sedEnd, sedOn) { sedEnd = it; prefs.sedentaryEnd = it; push() }
        }
        Section("Lost phone") {
            SwitchRow("Buzz when the phone is out of range", lost) { lost = it; prefs.lostReminder = it; push() }
        }
        Section("Do not disturb") {
            SwitchRow("Quiet hours", quietOn, sub = "No buzzing for notifications") { quietOn = it; prefs.quietOn = it; push() }
            TimeRow("Start", quietStart, quietOn) { quietStart = it; prefs.quietStart = it; push() }
            TimeRow("End", quietEnd, quietOn) { quietEnd = it; prefs.quietEnd = it; push() }
        }
    }
}

// ======================= ALARMS =======================

private val DAYS = listOf("M", "T", "W", "T", "F", "S", "S")

@Composable
private fun AlarmsPage(prefs: Prefs, onBack: () -> Unit) {
    val alarms = remember { mutableStateListOf<Alarm>().apply { for (i in 0 until ALARM_COUNT) add(prefs.alarm(i)) } }
    fun save(a: Alarm) {
        alarms[a.id] = a
        prefs.saveAlarm(a)
        svc()?.send(Protocol.alarm(a.id, a.on, a.minutes / 60, a.minutes % 60, a.repeat), "Alarm ${a.id + 1}")
    }
    Page("Alarms", onBack) {
        Hint("Alarms ring and vibrate on the watch, even when the phone is away.", modifier = Modifier.padding(horizontal = 22.dp))
        alarms.forEach { a ->
            Section {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        TimeRow("Alarm ${a.id + 1}", a.minutes, onChange = { save(a.copy(minutes = it, on = true)) })
                    }
                    Gap(8)
                    Switch(checked = a.on, onCheckedChange = { save(a.copy(on = it)) })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    DAYS.forEachIndexed { i, d ->
                        val bit = 1 shl i
                        val sel = a.repeat and 0x7f and bit != 0
                        DayDot(d, sel) {
                            var r = (a.repeat and 0x7f) xor bit
                            if (r == 0) r = 0x80 // no days = ring once
                            save(a.copy(repeat = r))
                        }
                    }
                }
                if (a.repeat == 0x80) Hint("Rings once")
            }
        }
    }
}

@Composable
private fun DayDot(label: String, selected: Boolean, onClick: () -> Unit) {
    val accent = Accent
    Box(
        Modifier.size(36.dp).clip(CircleShape)
            .background(if (selected) accent else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ======================= PROFILE =======================

@Composable
private fun ProfilePage(prefs: Prefs, onBack: () -> Unit) {
    var height by remember { mutableStateOf(prefs.heightCm.toString()) }
    var weight by remember { mutableStateOf(prefs.weightKg.toString()) }
    var age by remember { mutableStateOf(prefs.age.toString()) }
    var goal by remember { mutableIntStateOf(prefs.stepGoal) }
    var saved by remember { mutableStateOf(false) }
    Page("Profile & goals", onBack) {
        Section("Daily step goal") {
            Text("%,d steps".format(goal), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = RingMove)
            Slider(value = goal.toFloat(), onValueChange = { goal = (it / 500).toInt() * 500; saved = false },
                valueRange = 2000f..25000f)
            Hint("≈ %.1f km · %.0f kcal".format(kmFor(goal, prefs), kcalFor(goal, prefs)))
        }
        Section("Body") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Height cm", height, Modifier.weight(1f)) { height = it; saved = false }
                NumberField("Weight kg", weight, Modifier.weight(1f)) { weight = it; saved = false }
                NumberField("Age", age, Modifier.weight(1f)) { age = it; saved = false }
            }
            Hint("Used for distance and calories, on the phone and on the watch.")
        }
        Button(onClick = {
            prefs.heightCm = height.toIntOrNull()?.coerceIn(100, 250) ?: prefs.heightCm
            prefs.weightKg = weight.toIntOrNull()?.coerceIn(30, 250) ?: prefs.weightKg
            prefs.age = age.toIntOrNull()?.coerceIn(5, 120) ?: prefs.age
            prefs.stepGoal = goal
            svc()?.syncProfile()
            saved = true
        }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(if (saved) "Saved ✓" else "Save to watch")
        }
    }
}

@Composable
fun NumberField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(5)) },
        label = { Text(label) }, singleLine = true, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}

// ======================= NOTIFICATIONS =======================

private data class AppEntry(val pkg: String, val label: String)

@Composable
private fun NotificationsPage(prefs: Prefs, onBack: () -> Unit) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? MainActivity
    val ctx = LocalContext.current
    var notifOn by remember { mutableStateOf(prefs.notificationsOn) }
    var onlySelected by remember { mutableStateOf(prefs.onlySelectedApps) }
    var utf8 by remember { mutableStateOf(prefs.utf8Text) }
    var findSecs by remember { mutableIntStateOf(prefs.findPhoneSeconds) }
    val selected = remember { mutableStateListOf<String>().apply { addAll(prefs.allowedApps) } }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var accessOk by remember { mutableStateOf(activity?.notificationAccessGranted() ?: false) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                .distinctBy { it.pkg }
                .filter { it.pkg != ctx.packageName }
                .sortedBy { it.label.lowercase() }
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item { PageTitle("Notifications", onBack) }
        item {
            Section {
                if (!accessOk) {
                    Text("Allow notification access so the app can send them to your watch.", color = Warn, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { activity?.openNotificationAccess() }) { Text("Allow access") }
                        TextButton(onClick = { accessOk = activity?.notificationAccessGranted() ?: false }) { Text("Check again") }
                    }
                }
                SwitchRow("Send notifications to the watch", notifOn) { notifOn = it; prefs.notificationsOn = it }
                SwitchRow("Only apps I choose", onlySelected, sub = if (onlySelected) "Pick apps below" else "All apps except system ones") {
                    onlySelected = it; prefs.onlySelectedApps = it
                }
                SwitchRow("Arabic & emoji (experimental)", utf8, sub = "Off = English letters only, which every watch shows correctly") {
                    utf8 = it; prefs.utf8Text = it
                }
                OutlinedButton(onClick = { svc()?.notifyWatch(Protocol.SRC_MESSAGE, "Test: hello from HK9 Watch") },
                    enabled = st.conn == Conn.CONNECTED) { Text("Send a test") }
            }
        }
        item {
            Section("Find my phone") {
                Hint("When you use Find Phone on the watch, the phone rings at full volume for:")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60).forEach { s ->
                        FilterChip(selected = findSecs == s, onClick = { findSecs = s; prefs.findPhoneSeconds = s }, label = { Text("${s}s") })
                    }
                }
            }
        }
        if (onlySelected) {
            item {
                OutlinedTextField(search, { search = it }, label = { Text("Search apps") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            }
            val shown = apps.filter { search.isBlank() || it.label.contains(search, true) }
                .sortedByDescending { it.pkg in selected }
            items(shown, key = { it.pkg }) { a ->
                val checked = a.pkg in selected
                Row(
                    Modifier.fillMaxWidth().clickable {
                        if (checked) selected.remove(a.pkg) else selected.add(a.pkg)
                        prefs.allowedApps = selected.toSet()
                    }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = checked, onCheckedChange = {
                        if (it) selected.add(a.pkg) else selected.remove(a.pkg)
                        prefs.allowedApps = selected.toSet()
                    })
                    Text(a.label)
                }
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
}

// ======================= CALLS & AUDIO =======================

@SuppressLint("MissingPermission")
private fun callSidePaired(ctx: Context): Boolean? = try {
    val a = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
    a?.bondedDevices?.any { (it.name ?: "").contains("call", true) }
} catch (_: Exception) { null }

@Composable
private fun CallsPage(prefs: Prefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var callsOn by remember { mutableStateOf(prefs.callsOn) }
    var onWatch by remember { mutableStateOf(prefs.callAudioWatch) }
    var paired by remember { mutableStateOf(callSidePaired(ctx)) }
    Page("Calls & audio", onBack) {
        Section {
            SwitchRow("Show incoming calls on the watch", callsOn, sub = "Caller name from your contacts") {
                callsOn = it; prefs.callsOn = it
            }
        }
        Section("Where do you want to talk?") {
            AudioChoice("On the watch", "Speaker and mic on your wrist", Icons.Filled.Watch, onWatch) {
                onWatch = true; prefs.callAudioWatch = true
            }
            AudioChoice("On the phone", "Watch still shows and rejects calls, audio stays on the phone", Icons.Filled.PhoneAndroid, !onWatch) {
                onWatch = false; prefs.callAudioWatch = false
            }
            HorizontalDivider()
            Text("How to set it", fontWeight = FontWeight.SemiBold)
            if (onWatch) {
                Hint("1. Open Bluetooth settings.\n2. Pair \"HK9 ULTRA 2 Call\" (the watch's audio side) if it isn't paired.\n3. Tap the ⚙ next to it and make sure \"Calls\" is on.")
            } else {
                Hint("1. Open Bluetooth settings.\n2. Tap the ⚙ next to \"HK9 ULTRA 2 Call\".\n3. Turn \"Calls\" off (or unpair it). Notifications and everything else keep working.")
            }
            Hint("Android doesn't let apps switch call audio by themselves, so it's one tap in settings. During any call you can also switch with the Bluetooth/Speaker button on the call screen.")
            Text(when (paired) {
                true -> "Watch audio side: paired"
                false -> "Watch audio side: not paired"
                null -> "Watch audio side: unknown"
            }, fontSize = 13.sp, color = if (paired == true) Good else MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    try { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {}
                }) { Text("Open Bluetooth settings") }
                TextButton(onClick = { paired = callSidePaired(ctx) }) { Text("Check") }
            }
        }
    }
}

@Composable
private fun AudioChoice(title: String, sub: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val accent = Accent
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) accent else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(icon, if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant)
        Gap(12)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Hint(sub)
        }
        RadioButton(selected = selected, onClick = onClick)
    }
}

// ======================= CAMERA =======================

@Composable
private fun CameraPage(onBack: () -> Unit) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    Page("Camera remote", onBack) {
        Section {
            Hint("Puts the watch in camera mode so its shutter button works as a remote. Each press is counted below. Taking photos straight from the watch with your camera app is planned for a later update.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { svc()?.cameraMode(true) }, Modifier.weight(1f)) { Text("Camera mode on") }
                OutlinedButton(onClick = { svc()?.cameraMode(false) }, Modifier.weight(1f)) { Text("Off") }
            }
            Stat("Shutter presses", "${st.cameraTriggers}", Accent)
        }
    }
}

// ======================= TOOLS & LOG =======================

@Composable
private fun AdvancedPage(prefs: Prefs, onBack: () -> Unit) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val log by WatchState.logs.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var hex by remember { mutableStateOf("AB 00 03 FF 71 80") }
    var confirm by remember { mutableStateOf<String?>(null) }
    var fullYear by remember { mutableStateOf(prefs.fullYear) }
    var handshake by remember { mutableStateOf(prefs.handshakeOn) }
    var hsType by remember { mutableIntStateOf(prefs.handshakeType) }
    var showServices by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize()) {
        item { PageTitle("Tools & log", onBack) }
        item {
            Section("Watch") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { confirm = "reboot" }, Modifier.weight(1f)) { Text("Reboot watch") }
                    Button(onClick = { confirm = "reset" }, Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Bad)) { Text("Factory reset") }
                }
                SwitchRow("Send full year (2026)", fullYear, sub = "If the watch shows a wrong year, turn this off and set the time again") {
                    fullYear = it; prefs.fullYear = it
                }
            }
        }
        item {
            Section("Pairing") {
                SwitchRow("WearFit Pro handshake", handshake, sub = "Needed for the watch's Connect prompt. Turn off only if connecting fails") {
                    handshake = it; prefs.handshakeOn = it
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Pair as", fontSize = 14.sp)
                    FilterChip(selected = hsType == 0, onClick = { hsType = 0; prefs.handshakeType = 0 }, label = { Text("New device") })
                    FilterChip(selected = hsType == 1, onClick = { hsType = 1; prefs.handshakeType = 1 }, label = { Text("Already bound") })
                }
                Hint("After changing these, Disconnect and Connect again on the Device page.")
            }
        }
        if (st.features != null) item {
            Section("What your watch supports") {
                Text(st.features ?: "", fontSize = 13.sp)
                if (st.screen != null) Text("Screen: ${st.screen}", fontSize = 13.sp)
            }
        }
        item {
            Section("Raw command (testing)") {
                OutlinedTextField(hex, { hex = it }, label = { Text("Hex bytes") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val b = Protocol.parseHex(hex)
                        if (b == null) WatchState.log("Invalid hex") else svc()?.sendRaw(b)
                    }) { Text("Send") }
                    OutlinedButton(onClick = {
                        val info = listOf(
                            "Watch: ${st.deviceName ?: "?"}", "Firmware: ${st.firmware ?: "?"}",
                            "Features: ${st.features ?: "?"}", "Screen: ${st.screen ?: "?"}",
                            "Phone: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}",
                            "App: HK9 Watch ${BuildConfigInfo.version(ctx)}", ""
                        )
                        val text = (info + listOf("Services:") + st.services + listOf("", "Log:") + log.take(200)).joinToString("\n")
                        ctx.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share log"))
                    }) { Text("Share log") }
                    TextButton(onClick = { showServices = !showServices }) { Text(if (showServices) "Hide" else "Services") }
                }
            }
        }
        if (showServices) items(st.services) { line ->
            Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 20.dp))
        }
        item { Text("Log", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        items(log) { line ->
            Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 1.dp))
        }
    }

    confirm?.let { what ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (what == "reset") "Factory reset the watch?" else "Reboot the watch?") },
            text = { Text(if (what == "reset") "This erases all data and settings on the watch. It cannot be undone." else "The watch will restart and reconnect.") },
            confirmButton = {
                TextButton(onClick = {
                    if (what == "reset") svc()?.factoryReset() else svc()?.reboot()
                    confirm = null
                }) { Text(if (what == "reset") "Erase watch" else "Reboot") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } }
        )
    }
}

/** App version without needing the BuildConfig feature switched on. */
object BuildConfigInfo {
    fun version(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }
}
