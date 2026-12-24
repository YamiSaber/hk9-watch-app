package com.hk9.watch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Palette
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {

    companion object {
        /** Intent extra: the Device page a notification opens. */
        const val PAGE = "page"
        val wantedPage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(PAGE)?.let { wantedPage.value = it }
    }

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filterValues { !it }.keys
        if (denied.isNotEmpty()) WatchState.log("Permissions not granted: ${denied.joinToString { it.substringAfterLast('.') }}")
        if (hasBluetoothPermission()) WatchService.start(this, WatchService.ACTION_AUTO)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not again when the screen is only turned.
        if (savedInstanceState == null) intent?.getStringExtra(PAGE)?.let { wantedPage.value = it }
        val prefs = Prefs(this)
        WatchState.attach(this)
        WatchState.hideSuspicious = prefs.hideSuspicious
        ThemeState.mode = prefs.themeMode
        ThemeState.accent = prefs.accent
        WatchState.set { it.copy(deviceName = prefs.deviceName) }

        val missing = neededPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) WatchService.start(this, WatchService.ACTION_AUTO) else permLauncher.launch(missing.toTypedArray())

        setContent { AppTheme { AppRoot(prefs) } }
    }

    override fun onResume() {
        super.onResume()
        WatchService.instance?.refreshBattery()   // fresh battery % every time the app is opened
        Updater.check(this)                        // looks for a new version (at most every 6 hours)
    }

    fun hasBluetoothPermission(): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_CONNECT
        else Manifest.permission.ACCESS_FINE_LOCATION
        return ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    }

    private fun neededPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        add(Manifest.permission.READ_PHONE_STATE)
        add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.READ_CONTACTS)
    }

    fun requestPermissionsAgain() = permLauncher.launch(neededPermissions().toTypedArray())

    fun notificationAccessGranted(): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)

    fun batteryUnrestricted(): Boolean =
        getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    @android.annotation.SuppressLint("BatteryLife")
    fun askBatteryUnrestricted() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(android.net.Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    fun openNotificationAccess() {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("Today", Icons.Filled.Home),
    Tab("Health", Icons.Filled.Favorite),
    Tab("Faces", Icons.Filled.Palette),
    Tab("Device", Icons.Filled.Watch),
    Tab("Settings", Icons.Filled.Settings),
)

@Composable
private fun AppRoot(prefs: Prefs) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var healthMetric by rememberSaveable { mutableIntStateOf(0) }
    var devicePage by rememberSaveable { mutableStateOf<String?>(null) }
    val wanted by MainActivity.wantedPage.collectAsStateWithLifecycle()
    LaunchedEffect(wanted) { wanted?.let { devicePage = it; tab = 3; MainActivity.wantedPage.value = null } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            FloatingTabBar(tab) { i -> if (tab == i && i == 3) devicePage = null; tab = i }
        }
    ) { pad ->
        // Soft accent glow at the top instead of a flat black page.
        val glow = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
        val base = MaterialTheme.colorScheme.background
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(glow, base), endY = 900f)).padding(pad)) {
            when (tab) {
                0 -> TodayScreen(prefs,
                    openHealth = { healthMetric = it; tab = 1 },
                    openDevice = { devicePage = it; tab = 3 },
                    openFaces = { tab = 2 })
                1 -> HealthScreen(prefs, healthMetric)
                2 -> FacesScreen(prefs)
                3 -> DeviceScreen(prefs, devicePage, { devicePage = it }, openFaces = { tab = 2 })
                else -> MeScreen(prefs)
            }
        }
    }
}

/** Compact floating tab bar (rounded, like the newest Samsung and Apple apps). */
@Composable
private fun FloatingTabBar(selected: Int, onSelect: (Int) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(30.dp))
                .clip(RoundedCornerShape(30.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            tabs.forEachIndexed { i, t ->
                val on = i == selected
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(24.dp))
                        .background(if (on) accent.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { onSelect(i) }.padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(t.icon, contentDescription = t.label,
                        tint = if (on) accent else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    Text(t.label, fontSize = 11.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) accent else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
