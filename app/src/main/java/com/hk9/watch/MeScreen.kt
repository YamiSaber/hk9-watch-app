package com.hk9.watch

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** App settings: look, battery, units, data, permissions, about. */
@Composable
fun MeScreen(prefs: Prefs) {
    val st by WatchState.ui.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? MainActivity
    var powerSave by remember { mutableStateOf(prefs.powerSave) }
    var syncMin by remember { mutableIntStateOf(prefs.syncMinutes) }
    var metric by remember { mutableStateOf(prefs.metric) }
    var celsius by remember { mutableStateOf(prefs.celsius) }
    var boot by remember { mutableStateOf(prefs.startOnBoot) }
    var confirmClear by remember { mutableStateOf(false) }
    var askKind by remember { mutableStateOf<String?>(null) }
    var askText by remember { mutableStateOf("") }
    var hideOdd by remember { mutableStateOf(prefs.hideSuspicious) }
    var sleepStyle by remember { mutableIntStateOf(prefs.sleepCardStyle) }
    val upd by Updater.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val canShare = remember { HealthShare.available(ctx) }
    var share by remember { mutableStateOf(prefs.healthConnect) }
    val shareStatus by HealthShare.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val askHealth = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        share = granted.isNotEmpty(); prefs.healthConnect = share
        if (share) scope.launch { HealthShare.push(ctx.applicationContext) }
        else HealthShare.status.value = null
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        ScreenTitle("Settings", sub = "App")

        Section("App updates") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Version ${BuildConfigInfo.version(ctx)}", fontWeight = FontWeight.SemiBold)
                    Hint(when {
                        upd.available != null -> "New: ${upd.available!!.name}"
                        upd.checking -> "Checking…"
                        else -> upd.message ?: "Updates arrive automatically from the cloud."
                    }, if (upd.available != null) Good else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (upd.available != null) {
                    Button(onClick = { Updater.downloadAndInstall(ctx) }, enabled = upd.progress == null) {
                        Text(if (upd.progress != null) "${((upd.progress ?: 0f) * 100).toInt()}%" else "Install")
                    }
                } else {
                    OutlinedButton(onClick = { Updater.check(ctx, manual = true) }, enabled = !upd.checking) { Text("Check") }
                }
            }
            upd.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            if (upd.available != null && upd.message != null) Hint(upd.message!!, Warn)
            upd.available?.notes?.takeIf { it.isNotBlank() }?.let { Hint(it.take(400)) }
        }

        Section("Theme") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                THEMES.forEachIndexed { i, name ->
                    ThemeCard(i, name, ThemeState.mode == i, Modifier.weight(1f)) {
                        ThemeState.mode = i; prefs.themeMode = i
                    }
                }
            }
            if (ThemeState.mode != 0) {
                Text("Accent colour", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ACCENTS.forEachIndexed { i, a ->
                        val sel = ThemeState.accent == i
                        Box(Modifier.size(38.dp).clip(CircleShape).background(a.color)
                            .border(if (sel) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable { ThemeState.accent = i; prefs.accent = i })
                    }
                }
            } else Hint("Follow phone uses your phone's light/dark mode and wallpaper colours.")
        }

        Section("Today page") {
            Text("Sleep card", fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Summary", "Full").forEachIndexed { i, label ->
                    FilterChip(selected = sleepStyle == i, onClick = { sleepStyle = i; prefs.sleepCardStyle = i },
                        label = { Text(label) })
                }
            }
            Hint("Summary shows one tile on Today; all sleep details are in Health → Sleep. To move or hide cards, tap Edit Today at the bottom of the Today page.")
        }

        Section("Battery") {
            SwitchRow("Battery saver", powerSave,
                sub = "Saves battery by refreshing less often. The Bluetooth link stays at normal speed so the watch never goes silent.") {
                powerSave = it; prefs.powerSave = it; svc()?.lowPower(it)
            }
            Text("Refresh steps & health every", fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(15, 30, 60, 120).forEach { m ->
                    FilterChip(selected = syncMin == m, onClick = { syncMin = m; prefs.syncMinutes = m; svc()?.rescheduleSync() },
                        label = { Text(if (m < 60) "${m}m" else "${m / 60}h") })
                }
            }
            Hint("Longer = less battery on both phone and watch. You can still tap Refresh in Health any time.")
        }

        Section("Units") {
            SwitchRow("Metric (km, kg, cm)", metric) { metric = it; prefs.metric = it; svc()?.syncProfile() }
            SwitchRow("Celsius", celsius) { celsius = it; prefs.celsius = it; st.weather?.let { w -> svc()?.sendWeather(w) } }
        }

        Section("Background & permissions") {
            SwitchRow("Reconnect after phone restart", boot) { boot = it; prefs.startOnBoot = it }
            val unrestricted = activity?.batteryUnrestricted() ?: true
            val notifAccess = activity?.notificationAccessGranted() ?: true
            PermRow("Run in background", unrestricted) { activity?.askBatteryUnrestricted() }
            PermRow("Notification access", notifAccess) { activity?.openNotificationAccess() }
            PermRow("Bluetooth, phone & contacts", activity?.hasBluetoothPermission() ?: true) { activity?.requestPermissionsAgain() }
        }

        Section("Data") {
            SwitchRow("Hide charger, not-worn & sensor-error readings", hideOdd,
                sub = "Leaves out readings from the charger and the table test, sensor errors like 0 bpm, and heart readings that stay exactly the same for 90 minutes or more with no steps. Never during recorded sleep, and never unusual values. Nothing is deleted.") {
                hideOdd = it; prefs.hideSuspicious = it; WatchState.hideSuspicious = it
                WatchState.set { st -> st.copy(history = st.history.toList()) } // refresh charts
            }
            val since = remember(st.history) { WatchState.since(st.history) }
            Text("%,d readings saved on this phone".format(st.history.size) +
                (since?.let { " since ${java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(it))}" } ?: ""), fontSize = 14.sp)
            Hint("Readings are kept however old they get. Your health data stays on this phone and is left out of Google's phone backup.")
            BackupControls(prefs, hasData = st.history.isNotEmpty() || st.sleep.isNotEmpty())
            SwitchRow("Share with Health Connect", share, enabled = share || canShare,
                sub = if (canShare) "Copies steps, heart rate, oxygen, pressure and sleep to Android's Health Connect, so other health apps you allow can use them."
                    else "Health Connect isn't available on this phone.") { on ->
                if (on) askHealth.launch(HealthShare.PERMISSIONS) else { share = false; prefs.healthConnect = false; HealthShare.status.value = null }
            }
            if (share) shareStatus?.let { Hint(it) }
            OutlinedButton(onClick = { confirmClear = true }, enabled = st.history.isNotEmpty()) {
                Text("Delete saved history", color = Bad)
            }
        }

        Section("Help & feedback") {
            Hint("These open the app's GitHub page with everything filled in, where Claude reads it. Tap \"Create\" there to send. The page is public, so personal details are removed from the log.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { askKind = "log"; askText = "" }, Modifier.weight(1f)) { Text("Send log") }
                OutlinedButton(onClick = { askKind = "problem"; askText = "" }, Modifier.weight(1f)) { Text("Report problem") }
            }
            OutlinedButton(onClick = { askKind = "idea"; askText = "" }, Modifier.fillMaxWidth()) { Text("Ask for a feature") }
        }

        Section("Tips") {
            Hint("• If the watch keeps disconnecting, allow \"Run in background\" above and keep Battery saver on.")
            Hint("• First connection: tap Connect / ✓ on the watch when it asks.")
            Hint("• Samsung phones: Settings → Battery → Background usage limits → Never sleeping apps → add HK9 Watch. Samsung otherwise puts the app to sleep and the watch disconnects.")
            Hint("• Pair the \"Call\" entry in phone Bluetooth only if you want to talk through the watch (Device → Calls & audio).")
            Hint("• Turn on Hourly health check (Device → Display & health) to fill Health, Trends and the morning report.")
        }

        Section("About") {
            Text("HK9 Watch ${BuildConfigInfo.version(LocalContext.current)}", fontWeight = FontWeight.SemiBold)
            Hint("Watch: ${st.deviceName ?: "none"}${st.firmware?.let { " · firmware $it" } ?: ""}")
            Hint("Built for the HK9 Ultra 2 (WearFit Pro protocol). Weather by Open-Meteo.")
        }
        Spacer(Modifier.height(28.dp))
    }

    askKind?.let { kind ->
        AlertDialog(
            onDismissRequest = { askKind = null },
            title = { Text(when (kind) { "log" -> "Send log"; "idea" -> "Ask for a feature"; else -> "Report a problem" }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when (kind) {
                        "log" -> "What were you doing just now? (for example: tapped Measure, nothing happened)"
                        "idea" -> "What would you like the app to do?"
                        else -> "What went wrong?"
                    }, fontSize = 14.sp)
                    OutlinedTextField(askText, { askText = it }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = { Feedback.open(ctx, kind, askText.trim()); askKind = null }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { askKind = null }) { Text("Cancel") } }
        )
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Delete saved history?") },
        text = { Text("All steps and health readings saved on this phone will be erased. Sleep and backup files are kept. Without a backup, older readings can't come back; the watch only keeps its own recent data.") },
        confirmButton = { TextButton(onClick = { WatchState.clearHistory(); confirmClear = false }) { Text("Delete", color = Bad) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
    )
}

@Composable
private fun ThemeCard(mode: Int, name: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (bg, card, fg) = when (mode) {
        2 -> Triple(Color(0xFFF3F4F7), Color.White, Color(0xFF14171C))
        3 -> Triple(Color.Black, Color(0xFF111214), Color.White)
        1 -> Triple(Color(0xFF0E1014), Color(0xFF191C22), Color.White)
        else -> Triple(Color(0xFF0E1014), Color(0xFFF3F4F7), Color(0xFF9AA3AF))
    }
    val accent = Accent
    Column(modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.62f).clip(RoundedCornerShape(14.dp)).background(bg)
                .border(if (selected) 3.dp else 1.dp, if (selected) accent else MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                .padding(7.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.fillMaxWidth(0.6f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(fg.copy(alpha = 0.8f)))
                Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(6.dp)).background(card)) {
                    Box(Modifier.padding(5.dp).size(16.dp).clip(CircleShape).border(3.dp, RingMove, CircleShape))
                }
                Box(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(6.dp)).background(card))
                Box(Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(6.dp)).background(card))
            }
        }
        VGap(4)
        Text(name, fontSize = 11.sp, maxLines = 1, color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PermRow(label: String, ok: Boolean, fix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        if (ok) Pill("Allowed", Good) else TextButton(onClick = fix) { Text("Allow") }
    }
}
