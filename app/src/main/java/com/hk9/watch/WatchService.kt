package com.hk9.watch

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.Calendar
import java.util.UUID

/**
 * Keeps the Bluetooth connection to the watch alive in the background,
 * sends commands in order, and turns incoming packets into app state.
 */
@SuppressLint("MissingPermission") // permissions are requested in MainActivity before the service starts
class WatchService : Service() {

    companion object {
        @Volatile var instance: WatchService? = null
            private set

        const val ACTION_CONNECT = "connect"
        const val ACTION_STOP = "stop"
        const val ACTION_SCAN = "scan"
        private const val CHANNEL = "hk9_status"      // silent, minimised status notification
        private const val ALERTS = "hk9_alerts"       // battery full / low
        const val ACTION_SYNC = "sync"
        const val ACTION_FIND = "find"
        const val ACTION_DISCONNECT = "disconnect"
        /** Started by the app opening, boot or Bluetooth coming on: connects only if the user hasn't disconnected. */
        const val ACTION_AUTO = "auto"
        private const val NOTIF_ID = 1

        fun start(ctx: Context, action: String = ACTION_CONNECT) {
            val i = Intent(ctx, WatchService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: Prefs
    private lateinit var findPhone: FindPhone
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var wantConnected = false
    private var reconnectDelay = 2000L

    // ---------- lifecycle ----------

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        WatchState.attach(this)
        WatchState.hideSuspicious = prefs.hideSuspicious
        findPhone = FindPhone(this)
        clock = WatchClock(prefs.watchClock)
        loadCharges()
        createChannel()
        TableTest.resume(this)
        HomeWidget.follow(this, scope)
        ContextCompat.registerReceiver(
            this, btStateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            this, timeReceiver, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED).apply { addAction(Intent.ACTION_TIME_CHANGED) },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    // ---------- time zone and clock changes ----------
    private var clock = WatchClock()

    /** The phone's time zone or clock changed (landed somewhere else, or set by hand): set the watch too. */
    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = followPhoneClock()
    }

    private fun followPhoneClock() {
        // Not ready yet: the first sync after connecting sets the time anyway.
        if (WatchState.ui.value.conn != Conn.CONNECTED || writeChar == null || (prefs.handshakeOn && !handshakeDone)) return
        val moved = clock.outdated(System.currentTimeMillis())
        WatchState.log(if (moved) "Time zone changed – setting the watch's clock" else "Phone clock changed – setting the watch's clock")
        syncTime()
        // Get what the watch took on its old clock now, while the two can still be told apart.
        if (moved) fetchActivity()
    }

    /** When a reading was really taken. [same] recognises it among the saved ones (see [WatchClock]). */
    private fun momentOf(stamp: Calendar, same: (Sample) -> Boolean) =
        clock.moment(stamp, System.currentTimeMillis()) { t -> WatchState.hasReading(t, same) }

    /** Bluetooth turned off -> stop cleanly; turned back on -> reconnect by itself. */
    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_OFF -> {
                    WatchState.log("Bluetooth turned off")
                    main.removeCallbacksAndMessages(null)
                    closeGatt()
                    WatchState.set { it.copy(conn = Conn.DISCONNECTED, measuringHr = false, measuringBp = false) }
                    updateNotif("Bluetooth is off")
                }
                BluetoothAdapter.STATE_ON -> {
                    WatchState.log("Bluetooth turned on – reconnecting")
                    reconnectDelay = 2000L
                    if (prefs.deviceAddress != null && !prefs.userDisconnected) main.postDelayed({
                        if (WatchState.ui.value.conn == Conn.DISCONNECTED) connectSaved()
                    }, 1500)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground("Starting…")
        when (intent?.action) {
            ACTION_STOP -> { disconnect(); stopSelf(); return START_NOT_STICKY }
            ACTION_SCAN -> startScan()
            ACTION_SYNC -> syncAll()
            ACTION_FIND -> findWatch()
            ACTION_DISCONNECT -> disconnect()
            ACTION_AUTO -> if (!prefs.userDisconnected && WatchState.ui.value.conn != Conn.CONNECTED) {
                reconnectDelay = 2000L; failures = 0; connectSaved()
            } else if (prefs.userDisconnected) updateNotif("Disconnected – open the app and tap Connect")
            // The Connect button always starts a fresh connection unless we're properly connected.
            else -> {
                prefs.userDisconnected = false
                if (WatchState.ui.value.conn != Conn.CONNECTED) { reconnectDelay = 2000L; failures = 0; connectSaved() }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try { unregisterReceiver(btStateReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(timeReceiver) } catch (_: Exception) {}
        wantConnected = false
        scope.cancel()
        closeGatt()
        findPhone.stop()
        instance = null
        WatchState.set { it.copy(conn = Conn.DISCONNECTED) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------- foreground notification ----------

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        try { nm.deleteNotificationChannel("hk9_conn") } catch (_: Exception) {}   // old, louder channel
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Watch status", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Keeps the watch connected. Shown small and silent at the bottom of your notifications."
                setShowBadge(false)
            }
        )
    }

    private fun buildNotif(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        fun action(a: String, req: Int) = PendingIntent.getService(this, req,
            Intent(this, WatchService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val st = WatchState.ui.value
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_watch)
            .setContentTitle(prefs.deviceName ?: "HK9 Watch")
            .setContentText(text)
            .setSubText(st.battery?.let { "$it%" })
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setColor(0xFF4FC3F7.toInt())
            .setContentIntent(open)
            .apply {
                if (prefs.userDisconnected) addAction(0, "Connect", action(ACTION_CONNECT, 3))
                else {
                    addAction(0, "Sync", action(ACTION_SYNC, 1))
                    addAction(0, "Find watch", action(ACTION_FIND, 2))
                    addAction(0, "Disconnect", action(ACTION_DISCONNECT, 4))
                }
            }
            .build()
    }

    private fun goForeground(text: String) {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotif(text), type)
        } catch (e: Exception) {
            WatchState.log("Could not start background mode: ${e.message}")
        }
    }

    private fun updateNotif(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotif(text))
    }

    // ---------- scanning ----------

    private val adapter get() = getSystemService(BluetoothManager::class.java).adapter
    private var scanning = false

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name ?: return
            val d = FoundDevice(name, result.device.address, result.rssi)
            WatchState.set { st ->
                st.copy(found = (st.found.filterNot { it.address == d.address } + d).sortedByDescending { it.rssi })
            }
        }

        override fun onScanFailed(errorCode: Int) {
            WatchState.log("Scan failed, code $errorCode")
            scanning = false
            WatchState.set { it.copy(conn = Conn.DISCONNECTED) }
        }
    }

    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: run { WatchState.log("Bluetooth is off"); return }
        if (scanning) return
        WatchState.set { it.copy(found = emptyList(), conn = Conn.SCANNING) }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, scanCb)
        scanning = true
        WatchState.log("Scanning…")
        main.postDelayed({ stopScan() }, 15000)
    }

    fun stopScan() {
        if (!scanning) return
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {}
        scanning = false
        if (WatchState.ui.value.conn == Conn.SCANNING) WatchState.set { it.copy(conn = Conn.DISCONNECTED) }
        WatchState.log("Scan stopped")
    }

    // ---------- connection ----------

    fun pick(device: FoundDevice) {
        stopScan()
        prefs.deviceAddress = device.address
        prefs.deviceName = device.name
        connectSaved()
    }

    private fun connectSaved() {
        val addr = prefs.deviceAddress ?: run { updateNotif("No watch chosen yet"); return }
        wantConnected = true
        WatchState.set { it.copy(wanted = true) }
        closeGatt()
        val dev: BluetoothDevice = adapter?.getRemoteDevice(addr) ?: return
        WatchState.set { it.copy(conn = Conn.CONNECTING, deviceName = prefs.deviceName) }
        updateNotif("Connecting…")
        // First tries connect directly (fast). After two failures, hand the job to Android's
        // background auto-connect: it waits as long as needed and connects the moment the watch
        // is back in range, without draining battery on repeated attempts.
        val background = failures >= 2
        WatchState.log("Connecting to ${prefs.deviceName} ($addr)${if (background) " – waiting for the watch (auto-connect)" else ""}")
        val g = dev.connectGatt(this, background, gattCb, BluetoothDevice.TRANSPORT_LE)
        gatt = g
        if (!background) {
            // If Android never reports back, don't stay stuck on "Connecting…".
            main.postDelayed({
                if (gatt === g && WatchState.ui.value.conn == Conn.CONNECTING) {
                    WatchState.log("Connect timed out – retrying")
                    failures++
                    closeGatt()
                    WatchState.set { it.copy(conn = Conn.DISCONNECTED) }
                    scheduleReconnect()
                }
            }, 20_000)
        }
    }

    /** Failed connection attempts in a row (reset when connected). */
    private var failures = 0

    /** Clears Android's cached copy of the watch's services, a common fix for error 133. */
    private fun refreshCache(g: BluetoothGatt) {
        try {
            g.javaClass.getMethod("refresh").invoke(g)
        } catch (_: Exception) {}
    }

    /** Disconnect and stay disconnected (so WearFit Pro or another phone can use the watch) until Connect is pressed. */
    fun disconnect() {
        prefs.userDisconnected = true
        wantConnected = false
        WatchState.set { it.copy(wanted = false) }
        WatchState.log("Disconnected by you – the app won't reconnect until you tap Connect")
        main.removeCallbacksAndMessages(null)
        closeGatt()
        WatchState.set { it.copy(conn = Conn.DISCONNECTED, measuringHr = false, measuringBp = false) }
        updateNotif("Disconnected")
    }

    fun forget() {
        disconnect()
        prefs.deviceAddress = null
        prefs.deviceName = null
        WatchState.set { it.copy(deviceName = null, battery = null, steps = null, firmware = null) }
    }

    private fun closeGatt() {
        sending?.cancel(kotlinx.coroutines.CancellationException("The connection to the watch was lost. The face or app wasn't finished."))
        queue.clear()
        busy = false
        writeChar = null
        maxWrite = 20
        pending = null
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null
    }

    private fun scheduleReconnect() {
        if (!wantConnected) return
        WatchState.log("Reconnecting in ${reconnectDelay / 1000}s")
        main.postDelayed({ if (wantConnected && WatchState.ui.value.conn == Conn.DISCONNECTED) connectSaved() }, reconnectDelay)
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(30_000)
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                // Ignore late messages from an old connection we already closed.
                if (g !== gatt) { try { g.close() } catch (_: Exception) {}; return@post }
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    failures = 0
                    WatchState.log("Connected, reading services…")
                    discovered = false
                    if (!g.requestMtu(247)) discover(g)
                    // Some watches never answer the MTU request.
                    main.postDelayed({ if (!discovered && gatt === g) discover(g) }, 1500)
                } else {
                    WatchState.log("Disconnected (status $status)")
                    WatchState.set { it.copy(conn = Conn.DISCONNECTED, measuringHr = false, measuringBp = false) }
                    updateNotif("Disconnected – reconnecting…")
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        failures++
                        if (status == 133) refreshCache(g)   // stale Android Bluetooth cache
                    }
                    closeGatt()
                    // Give Android's Bluetooth stack a moment to clean up before trying again.
                    if (reconnectDelay < 1500) reconnectDelay = 1500
                    scheduleReconnect()
                }
            }
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            main.post {
                if (g === gatt && status == BluetoothGatt.GATT_SUCCESS) {
                    lastRx = System.currentTimeMillis()
                    linkRssi = rssi
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            main.post {
                WatchState.log("MTU $mtu")
                if (status == BluetoothGatt.GATT_SUCCESS) maxWrite = (mtu - 3).coerceAtLeast(20)
                if (!discovered) discover(g)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post { setupServices(g) }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.post {
                if (status != BluetoothGatt.GATT_SUCCESS) WatchState.log("Write failed ($status)")
                if (filePause) {
                    // Give the watch a moment to store each piece.
                    filePause = false
                    val seq = opSeq
                    main.postDelayed({ if (seq == opSeq) { busy = false; next() } }, 12)
                } else { busy = false; next() }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post {
                WatchState.log("Notifications on ${short(d.characteristic.uuid)} (status $status)")
                busy = false
                next()
            }
        }

        // Android 13+
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            main.post { onPacket(c.uuid, value) }
        }

        // Android 12 and older
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION") val v = c.value ?: return
            val copy = v.copyOf()
            main.post { onPacket(c.uuid, copy) }
        }
    }

    private var discovered = false

    private fun discover(g: BluetoothGatt) {
        discovered = true
        g.discoverServices()
    }

    private fun short(u: UUID) = u.toString().substring(0, 8)

    private fun setupServices(g: BluetoothGatt) {
        val lines = ArrayList<String>()
        for (s in g.services) {
            lines.add("Service ${s.uuid}")
            for (c in s.characteristics) {
                val p = c.properties
                val flags = buildList {
                    if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("read")
                    if (p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("write")
                    if (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("write-nr")
                    if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
                    if (p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
                }.joinToString(",")
                lines.add("   └ ${c.uuid}  [$flags]")
            }
        }
        val svc = g.getService(Protocol.SERVICE)
        writeChar = svc?.getCharacteristic(Protocol.CHAR_WRITE)
        val found = writeChar != null
        WatchState.set { it.copy(services = lines, protocolFound = found) }
        // Which watch family this is decides how faces/backgrounds could be uploaded later. Read-only check.
        val all = g.services.joinToString(" ") { s -> s.uuid.toString() + " " + s.characteristics.joinToString(" ") { it.uuid.toString() } }.lowercase()
        val family = when {
            "6473-5f696c666973" in all -> "SiFli (file push service found)"
            "0000ff12" in all || "0000fe59" in all -> "Bluetrum (OTA service found)"
            "6e400011" in all -> "WearFit Pro with file channel (6e400011)"
            else -> "unknown"
        }
        WatchState.log("Watch family: $family")
        val kind = when {
            fileChannel(g, "pack") != null -> "pack"
            fileChannel(g, "face") != null -> "face"
            else -> null
        }
        WatchState.set { it.copy(family = family, fileKind = kind) }

        if (!found) {
            WatchState.log("Wearfit service NOT found. See Tools → Services and send that list for support.")
            updateNotif("Connected, but this watch uses an unknown protocol")
            WatchState.set { it.copy(conn = Conn.CONNECTED) }
            // Still listen to every notifiable characteristic so we can learn the protocol.
            for (s in g.services) for (c in s.characteristics) {
                if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) queue.add(Op.Enable(c))
            }
            next()
            return
        }

        // Listen to the report characteristic, plus any other notify chars for debugging.
        svc!!.getCharacteristic(Protocol.CHAR_NOTIFY)?.let { queue.add(Op.Enable(it)) }
        for (s in g.services) for (c in s.characteristics) {
            if (c.uuid != Protocol.CHAR_NOTIFY && s.uuid.toString().startsWith("6e4000") &&
                c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
            ) queue.add(Op.Enable(c))
        }
        next()

        reconnectDelay = 2000L
        lastRx = System.currentTimeMillis(); pinged = 0
        main.removeCallbacks(watchdog); main.postDelayed(watchdog, 30_000)
        WatchState.set { it.copy(conn = Conn.CONNECTED, deviceName = prefs.deviceName) }
        updateNotif("Connected")

        if (prefs.handshakeOn) {
            // WearFit Pro: say hello ~200 ms after notifications, then sync once the watch answers
            // (or after 2 s, in case this firmware doesn't answer).
            handshakeDone = false
            askedAsNew = false
            // Only a brand-new pairing makes the watch ask; a remembered one connects silently.
            WatchState.set { it.copy(awaitingWatchConfirm = prefs.handshakeType == 0) }
            main.postDelayed({
                send(Protocol.connectRequest(prefs.handshakeType, Build.MODEL ?: "android", prefs.userId), "Handshake")
            }, 250)
            main.postDelayed({ if (!handshakeDone) finishHandshake("no reply, continuing") }, 2250)
        } else {
            WatchState.log("Ready. Syncing settings…")
            syncAll()
        }
    }

    private var handshakeDone = false
    /** Already fell back to "new device" pairing on this connection (only once). */
    private var askedAsNew = false

    private fun finishHandshake(why: String) {
        if (handshakeDone) return
        handshakeDone = true
        if (why.startsWith("watch accepted")) WatchState.set { it.copy(awaitingWatchConfirm = false) }
        WatchState.log("Handshake: $why")
        sendRaw(Protocol.DUAL_LINK)
        send(Protocol.deviceInfoRequest(), "Device info")
        send(Protocol.batteryRequest(), "Battery")
        sendRaw(Protocol.SCREEN_QUERY)
        WatchState.log("Ready. Syncing settings…")
        syncAll()
        schedulePeriodic()
        if (prefs.weatherOn) main.postDelayed({ refreshWeather() }, 4000)
        if (prefs.powerSave) main.postDelayed({ lowPower(true) }, 15000)
    }

    /** After the first sync, ask Android for a slower, battery-friendly link. Notifications still arrive. */
    fun lowPower(on: Boolean) {
        val g = gatt ?: return
        try {
            // LOW_POWER made the HK9 link go silent ("connected" but not answering), so the
            // battery saver now only uses longer refresh intervals and keeps the normal link speed.
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
        } catch (_: Exception) {}
    }

    /** Short bursts of work (big syncs) run at normal speed, then drop back to low power. */
    private fun burst() {
        if (!prefs.powerSave) return
        lowPower(false)
        main.removeCallbacks(backToLow)
        main.postDelayed(backToLow, 15000)
    }
    private val backToLow = Runnable { if (prefs.powerSave) lowPower(true) }

    private val periodMs get() = prefs.syncMinutes.coerceIn(5, 240) * 60 * 1000L

    /** Keep steps and time fresh while connected. */
    private fun schedulePeriodic() {
        main.removeCallbacks(periodic)
        main.postDelayed(periodic, periodMs)
    }

    fun rescheduleSync() { if (handshakeDone) schedulePeriodic() }

    private val periodic = object : Runnable {
        override fun run() {
            if (WatchState.ui.value.conn == Conn.CONNECTED && sending == null) {
                fetchActivity()
                if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) == 3) syncTime()
                if (prefs.weatherOn && System.currentTimeMillis() - (WatchState.ui.value.weather?.updated ?: 0) > 3 * 3600_000L)
                    refreshWeather()
            }
            main.postDelayed(this, periodMs)
        }
    }

    // ---------- ordered write queue ----------

    private sealed class Op {
        /** [file]: part of a file. Sent without waiting for the watch each time, with a short pause after it. */
        class Write(val c: BluetoothGattCharacteristic, val data: ByteArray, val file: Boolean = false) : Op()
        class Enable(val c: BluetoothGattCharacteristic) : Op()
    }

    private val queue = ArrayDeque<Op>()
    private var busy = false

    @Suppress("DEPRECATION")
    private fun next() {
        if (busy) return
        val g = gatt ?: return
        val op = queue.poll() ?: return
        busy = true
        val ok: Boolean = when (op) {
            is Op.Write -> {
                val quick = op.file && op.c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
                filePause = op.file
                val type = if (!quick && op.c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                if (Build.VERSION.SDK_INT >= 33) {
                    g.writeCharacteristic(op.c, op.data, type) == BluetoothGatt.GATT_SUCCESS
                } else {
                    op.c.writeType = type
                    op.c.value = op.data
                    g.writeCharacteristic(op.c)
                }
            }
            is Op.Enable -> {
                g.setCharacteristicNotification(op.c, true)
                val d = op.c.getDescriptor(Protocol.CCCD)
                if (d == null) false
                else if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothGatt.GATT_SUCCESS
                } else {
                    d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    g.writeDescriptor(d)
                }
            }
        }
        val seq = ++opSeq
        if (!ok) {
            busy = false
            retries++
            if (retries < 5) {
                queue.addFirst(op)
                main.postDelayed({ next() }, 100)
            } else {
                retries = 0
                WatchState.log("Gave up on one write")
                main.postDelayed({ next() }, 50)
            }
        } else {
            retries = 0
            // Safety net: if the phone never reports this write as finished, move on anyway.
            main.postDelayed({ if (busy && opSeq == seq) { busy = false; next() } }, 1500)
        }
    }

    private var opSeq = 0
    private var filePause = false
    private var retries = 0

    /** Send one protocol frame (chunked to 20-byte writes). */
    fun send(frame: ByteArray, label: String? = null): Boolean {
        val c = writeChar ?: run { WatchState.log("Not connected – can't send ${label ?: ""}"); return false }
        if (label != null) WatchState.log("→ $label")
        // Names and phone numbers of contacts stay out of the log altogether.
        if (frame.size > 4 && (frame[4] == 0xA2.toByte() || frame[4] == 0xA3.toByte())) WatchState.log("TX one contact line")
        else WatchState.log("TX ${Protocol.hex(frame)}")
        for (part in Protocol.chunk(frame, maxWrite)) queue.add(Op.Write(c, part))
        next()
        return true
    }

    /** Send bytes exactly as typed (Tools screen). */
    fun sendRaw(bytes: ByteArray) {
        val c = writeChar ?: run { WatchState.log("Not connected"); return }
        WatchState.log("TX(raw) ${Protocol.hex(bytes)}")
        for (part in Protocol.chunk(bytes, maxWrite)) queue.add(Op.Write(c, part))
        next()
    }

    // ---------- incoming packets ----------

    private var pending: ByteArray? = null
    private var contIndex = 0
    private var maxWrite = 20

    // ---------- link watchdog ----------
    private var lastRx = 0L
    private var linkRssi = 0
    private var pinged = 0L

    /** Missed link checks in a row. */
    private var probeMisses = 0

    /**
     * Every 30 s. If the watch has been quiet for 3 minutes, check the Bluetooth link itself
     * (signal-strength read, answered by the radio, not the watch app). A quiet watch is normal,
     * so we only reconnect when two link checks in a row get no answer at all. Reconnecting
     * for nothing made the watch show its pairing question again and again.
     */
    private val watchdog = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            // Summer time starts or ends without any message from Android, so check here as well.
            if (clock.outdated(now)) followPhoneClock()
            if (WatchState.ui.value.conn == Conn.CONNECTED && wantConnected) {
                if (pinged > 0 && lastRx < pinged && now - pinged > 20_000) {
                    probeMisses++
                    if (probeMisses >= 2) {
                        WatchState.log("Bluetooth link is gone – reconnecting")
                        pinged = 0; probeMisses = 0
                        closeGatt()
                        WatchState.set { it.copy(conn = Conn.DISCONNECTED, measuringHr = false, measuringBp = false) }
                        updateNotif("Reconnecting…")
                        reconnectDelay = 2000L
                        scheduleReconnect()
                    } else {
                        pinged = now
                        probeLink()
                    }
                } else if (now - lastRx > 3 * 60_000L && pinged == 0L) {
                    pinged = now
                    probeLink()
                } else if (lastRx >= pinged) { pinged = 0; probeMisses = 0 }
            }
            main.postDelayed(this, 30_000)
        }
    }

    /** Ask the radio for signal strength; any answer proves the link is alive. */
    private fun probeLink() {
        val g = gatt ?: return
        val ok = try { g.readRemoteRssi() } catch (_: SecurityException) { false }
        // Busy with another Bluetooth job: that also means the link is working, try later.
        if (!ok) { pinged = 0 }
    }

    private fun onPacket(uuid: UUID, value: ByteArray) {
        lastRx = System.currentTimeMillis()
        if (sending != null && (uuid == Protocol.FILE_NOTIFY || uuid == Protocol.SIFLI_DATA)) { answers.trySend(value); return }
        WatchState.log("RX ${short(uuid)} ${Protocol.hex(value)}")
        if (uuid != Protocol.CHAR_NOTIFY || value.isEmpty()) return

        // Re-assemble frames longer than one notification.
        val data: ByteArray = if (value.isNotEmpty() && Protocol.isFrameStart(value[0]) && pending == null) {
            value
        } else {
            val prev = pending
            if (prev == null) {
                if (value.isNotEmpty() && Protocol.isFrameStart(value[0])) value else return
            } else {
                // The official app prefixes continuation chunks with an index byte (0, 1, 2...).
                // Raw large-MTU links don't. Strip it only when it matches the expected index.
                val idx = value[0].toInt() and 0xff
                if (idx == contIndex) { contIndex++; prev + value.copyOfRange(1, value.size) } else prev + value
            }
        }
        if (data.size < Protocol.frameLength(data)) {
            if (pending == null) contIndex = 0
            pending = data
            // Give up on a half frame after 2 s so one lost packet can't block everything.
            main.postDelayed({ if (pending === data) pending = null }, 2000)
            return
        }
        pending = null

        val report = Protocol.parse(data)
        if (report != null) TableTest.onReport(report, data)
        when (val r = report) {
            is Protocol.Report.Heartbeat -> sendRaw(Protocol.HEARTBEAT_REPLY)
            is Protocol.Report.Screen -> {
                WatchState.log("Watch screen: ${r.width} x ${r.height}")
                WatchState.set { it.copy(screen = "${r.width} × ${r.height}") }
            }
            is Protocol.Report.ConnectAccepted ->
                if (r.code == 2) {
                    if (prefs.handshakeType == 1 && !askedAsNew) {
                        // The watch forgot us (e.g. after a reset): pair as new once, it will ask on screen.
                        askedAsNew = true
                        prefs.handshakeType = 0
                        WatchState.log("Watch doesn't remember this phone – asking it to pair again")
                        send(Protocol.connectRequest(0, Build.MODEL ?: "android", prefs.userId), "Handshake")
                    } else {
                        WatchState.set { it.copy(awaitingWatchConfirm = true) }
                        WatchState.log("⚠ Watch refused the connection (E0 02). Tap Connect / ✓ on the watch screen when it asks.")
                    }
                } else {
                    if (prefs.handshakeType == 0) {
                        // Remember the pairing: next time we reconnect as "already bound" = no prompt on the watch.
                        prefs.handshakeType = 1
                        WatchState.log("Watch paired – it won't ask again on reconnect")
                    }
                    finishHandshake("watch accepted (code ${r.code})")
                }
            is Protocol.Report.HealthSample -> {
                // Save every value in this frame, oxygen and pressure included (they used to be shown only).
                val bp = if (r.sys != null && r.dia != null) "${r.sys}/${r.dia}" else null
                val steps = r.steps.takeIf { it > 0 }
                val t = momentOf(r.time) { it.steps == steps && it.bpm == r.bpm && it.spo2 == r.spo2 && it.bp == bp }
                // This frame is stamped with the hour only, so it counts as "on charger" only if the whole hour was.
                val charger = onChargerHour(t)
                WatchState.addSample(Sample(t, steps, r.bpm, r.spo2, bp, charger = charger))
                if (!charger) WatchState.set { st ->
                    st.copy(
                        spo2 = r.spo2 ?: st.spo2,
                        bloodPressure = if (r.sys != null && r.dia != null) "${r.sys}/${r.dia}" else st.bloodPressure
                    )
                }
                if (t > prefs.lastStepSample) prefs.lastStepSample = t
            }
            is Protocol.Report.Battery -> {
                WatchState.log("Battery ${r.percent}% (state ${r.state})")
                val before = WatchState.ui.value
                batteryAlerts(before, r.percent, r.charging, r.full)
                WatchState.recordBattery(prefs, if (r.full) 100 else r.percent, r.charging)
                if (r.full || (r.charging && r.percent >= 100)) prefs.lastFullCharge = System.currentTimeMillis()
                WatchState.set { it.copy(battery = if (r.full) 100 else r.percent, charging = r.charging,
                    batteryFull = r.full, awaitingWatchConfirm = false) }
                // While charging the number changes fast, so ask every minute; otherwise every 10 minutes.
                main.removeCallbacks(chargePoll)
                main.postDelayed(chargePoll, if (r.charging && !r.full) 60_000L else 10 * 60_000L)
                WatchState.logBattery(prefs, r.percent, r.charging)
                noteCharging(r.charging)
                updateNotif(if (r.charging) (if (r.full) "Connected · fully charged" else "Connected · charging") else "Connected")
            }
            is Protocol.Report.HeartRate -> {
                if (r.bpm != null) {
                    if (WatchState.ui.value.measuringHr) {
                        // Live value during a measurement: just update the one number on screen.
                        hrGotLive = true
                        if (r.bpm in 20..250) hrValues.add(r.bpm)
                        WatchState.set { it.copy(heartRate = r.bpm, hrNote = null) }
                    }
                    // Outside a measurement, stray live values are ignored (they made the screen jump).
                } else if (WatchState.ui.value.measuringHr) {
                    WatchState.set { it.copy(hrNote = "No pulse found – is the watch snug on your wrist?") }
                }
            }
            is Protocol.Report.StepsTotal -> WatchState.set { it.copy(steps = r.steps) }
            is Protocol.Report.Spo2 -> {
                WatchState.set { it.copy(spo2 = r.value) }
                if (!WatchState.ui.value.measuringSpo2) saveLive(spo2 = r.value)
                if (WatchState.ui.value.measuringSpo2 && r.value in 70..100) {
                    // A result arrived: finish right away and save it.
                    main.removeCallbacks(spo2Tick); send(Protocol.spo2Single(false))
                    WatchState.addSample(Sample(System.currentTimeMillis(), null, null, spo2 = r.value))
                    WatchState.set { it.copy(measuringSpo2 = false, spo2SecondsLeft = 0, spo2Note = "Result: ${r.value}% – saved.") }
                }
            }
            is Protocol.Report.Firmware -> WatchState.set { it.copy(firmware = r.version) }
            is Protocol.Report.DeviceInfo -> {
                WatchState.log("Watch features: ${r.summary()}")
                WatchState.set {
                    it.copy(firmware = "${r.version} (model ${r.model})", features = r.summary(),
                        spo2Supported = r.spo2, weatherSupported = r.weather)
                }
            }
            is Protocol.Report.StepsSample -> {
                val t = momentOf(r.time) { it.steps == r.steps }
                WatchState.addSample(Sample(t, r.steps, null))
                if (t > prefs.lastStepSample) prefs.lastStepSample = t
            }
            is Protocol.Report.HrSample -> {
                val t = momentOf(r.time) { it.bpm == r.bpm }
                val charger = onCharger(t)
                WatchState.addSample(Sample(t, null, r.bpm, charger = charger))
                if (t > prefs.lastHrSample) prefs.lastHrSample = t
                if (charger) return
                if (r.bpm in 20..250) {
                    // A saved reading taken during "Measuring…" counts as the result when there are no live values.
                    if (WatchState.ui.value.measuringHr && t >= hrStart - 120_000L && hrValues.isEmpty()) {
                        hrGotLive = true
                        WatchState.set { it.copy(heartRate = r.bpm) }
                        finishHr(stoppedByUser = false)
                    } else if (!WatchState.ui.value.measuringHr) showLatest(t) { it.copy(heartRate = r.bpm) }
                }
            }
            is Protocol.Report.Spo2Sample -> {
                val t = momentOf(r.time) { it.spo2 == r.value }
                val charger = onCharger(t)
                WatchState.addSample(Sample(t, null, null, spo2 = r.value, charger = charger))
                if (charger) return
                if (r.value in 50..100) showLatest(t) { it.copy(spo2 = r.value) }
            }
            is Protocol.Report.BpSample -> {
                val t = momentOf(r.time) { it.bp == "${r.sys}/${r.dia}" }
                val charger = onCharger(t)
                WatchState.addSample(Sample(t, null, null, bp = "${r.sys}/${r.dia}", charger = charger))
                if (charger) return
                if (r.sys in 40..300 && r.dia in 20..200 && r.sys > r.dia) showLatest(t) { it.copy(bloodPressure = "${r.sys}/${r.dia}") }
            }
            is Protocol.Report.OtherSample ->
                WatchState.log("Health value 0x%04X: %d / %d (not identified yet)".format(r.code, r.a, r.b))
            is Protocol.Report.FindPhone -> {
                if (r.start) {
                    findPhone.start(prefs.findPhoneSeconds)
                    WatchState.set { it.copy(findingPhone = true) }
                } else {
                    stopFindPhone()
                }
            }
            is Protocol.Report.Music -> mediaKey(r.action)
            is Protocol.Report.Volume -> {
                val am = getSystemService(android.media.AudioManager::class.java)
                val stream = android.media.AudioManager.STREAM_MUSIC
                try { am.setStreamVolume(stream, Math.round(r.level / 100f * am.getStreamMaxVolume(stream)), 0) } catch (_: SecurityException) {}
                WatchState.log("Music volume ${r.level}%")
            }
            is Protocol.Report.Camera -> {
                // Right after camera mode is switched on, the same message can be the watch's "OK" instead of a press.
                val echo = System.currentTimeMillis() - cameraOnAt < 700
                WatchState.log("Watch camera button: ${if (!r.on) "off" else if (echo) "ready" else "pressed"}")
                if (r.on && !echo) {
                    if (CameraRemote.onScreen) WatchState.set { it.copy(cameraTriggers = it.cameraTriggers + 1) }
                    else alert(4, "Take photos with your watch", "Tap to open the camera.", page = "camera")
                }
            }
            is Protocol.Report.CameraFlip -> WatchState.set { it.copy(cameraFlips = it.cameraFlips + 1) }
            is Protocol.Report.BloodPressure -> {
                val measuring = WatchState.ui.value.measuringBp
                // While measuring, the watch may first send empty or impossible values; wait for a real one.
                if (measuring && (r.sys !in 40..300 || r.dia !in 20..200 || r.sys <= r.dia)) return
                WatchState.set { it.copy(bloodPressure = "${r.sys}/${r.dia}") }
                saveLive(bp = "${r.sys}/${r.dia}")
                if (measuring) finishBp("Result: ${r.sys}/${r.dia} mmHg – saved.")
            }
            is Protocol.Report.SleepSegment -> {
                val t = clock.moment(r.time, System.currentTimeMillis()) { WatchState.hasSleep(it, r.type, r.minutes) }
                WatchState.addSleep(SleepSeg(t, r.type, r.minutes))
                if (t > prefs.lastSleepSample) prefs.lastSleepSample = t
            }
            is Protocol.Report.Unknown -> WatchState.log("★ UNKNOWN report 0x%04X – press-test: note what you did on the watch".format(r.code))
            null -> {}
        }
    }

    /** Watch music buttons -> phone media keys (works with Spotify, YouTube Music, etc.). */
    private fun mediaKey(action: Int) {
        val code = when (action) {
            0 -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            1 -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
            2 -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
            else -> { WatchState.log("Music action $action (unknown)"); return }
        }
        val am = getSystemService(android.media.AudioManager::class.java)
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
        WatchState.log("Music: ${listOf("play/pause", "previous", "next")[action]}")
    }

    private val chargePoll = Runnable { if (WatchState.ui.value.conn == Conn.CONNECTED) send(Protocol.batteryRequest()) }

    // ---------- battery alerts ----------
    private var lowWarned = 101

    private fun batteryAlerts(before: UiState, percent: Int, charging: Boolean, full: Boolean) {
        if (!prefs.batteryAlerts) return
        if (full && !before.batteryFull && before.charging) alert(1, "Watch fully charged", "You can take it off the charger.")
        if (charging) { lowWarned = 101; return }
        val level = when { percent <= 5 -> 5; percent <= 15 -> 15; else -> 101 }
        if (level < lowWarned && before.battery != null) {
            lowWarned = level
            alert(2, "Watch battery low: $percent%", if (level == 5) "Charge it soon – it will turn off." else "Time to charge your watch.")
        }
    }

    fun alert(id: Int, title: String, text: String, page: String? = null) {
        val nm = getSystemService(NotificationManager::class.java)
        try {
            nm.createNotificationChannel(NotificationChannel(ALERTS, "Watch alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Battery full or low, camera"
            })
            val open = PendingIntent.getActivity(this, if (page == null) 0 else 100 + id,
                Intent(this, MainActivity::class.java).apply { if (page != null) putExtra(MainActivity.PAGE, page) }, PendingIntent.FLAG_IMMUTABLE)
            nm.notify(100 + id, NotificationCompat.Builder(this, ALERTS)
                .setSmallIcon(R.drawable.ic_stat_watch)
                .setContentTitle(title).setContentText(text)
                .setContentIntent(open).setAutoCancel(true).build())
        } catch (_: SecurityException) {}
        WatchState.log("Alert: $title")
    }

    /** Ask the watch for its battery now (used when the app is opened). */
    fun refreshBattery() { if (WatchState.ui.value.conn == Conn.CONNECTED) send(Protocol.batteryRequest()) }

    private val shareHealth = Runnable { scope.launch { HealthShare.push(this@WatchService) } }

    /**
     * Times the watch was on the charger. Readings from then aren't real, so they are saved with a
     * "charger" mark (never dropped) and left out of the charts. The times are remembered, because the
     * watch often sends those readings only after it was unplugged.
     */
    private val charges = ArrayList<LongArray>()
    private var charging = false
    private var lastUnplugged = 0L

    private fun loadCharges() {
        charges.clear()
        WatchState.parseWindows(prefs.chargeTimes).forEach { charges.add(longArrayOf(it.first, it.last)) }
    }

    private fun noteCharging(on: Boolean) {
        val now = System.currentTimeMillis()
        if (!on) { charging = false; lastUnplugged = now; return }
        val last = charges.lastOrNull()
        // Same charge as before, unless it was unplugged in between or we lost sight of it for a while.
        if (last == null || last[1] < lastUnplugged || now - last[1] > 15 * 60_000L) charges.add(longArrayOf(now, now))
        else last[1] = now
        charging = true
        charges.removeAll { now - it[1] > 60 * 24 * 3600_000L }
        prefs.chargeTimes = charges.joinToString(";") { "${it[0]}-${it[1]}" }
    }

    /** True when the whole time from [from] to [to] was on the charger (battery is checked every 1–10 min). */
    private fun onCharger(from: Long, to: Long = from) = charges.any { c ->
        val end = if (charging && c === charges.last()) c[1] + 11 * 60_000L else c[1]
        from >= c[0] - 5 * 60_000L && to <= end
    }
    private fun onChargerHour(t: Long) = onCharger(t, maxOf(t, minOf(System.currentTimeMillis(), t + 3600_000L - 1)))

    /**
     * Saves a live oxygen or pressure value that arrived outside a measurement started in the app
     * (e.g. measured on the watch). Same value within 2 minutes = the same reading, saved once.
     */
    private var lastLiveSpo2 = 0 to 0L
    private var lastLiveBp = "" to 0L
    private fun saveLive(spo2: Int? = null, bp: String? = null) {
        val now = System.currentTimeMillis()
        val charger = onCharger(now)
        if (spo2 != null && spo2 > 0) {
            if (lastLiveSpo2.first == spo2 && now - lastLiveSpo2.second < 120_000L) return
            lastLiveSpo2 = spo2 to now
            WatchState.addSample(Sample(now, null, null, spo2 = spo2, charger = charger))
        }
        if (bp != null) {
            if (lastLiveBp.first == bp && now - lastLiveBp.second < 120_000L) return
            lastLiveBp = bp to now
            WatchState.addSample(Sample(now, null, null, bp = bp, charger = charger))
        }
    }

    /** Show a history reading on screen if it's the newest one we have. */
    private fun showLatest(t: Long, update: (UiState) -> UiState) {
        val st = WatchState.ui.value
        if (t >= st.lastHealthTime - 60 * 60 * 1000L) {
            WatchState.set { update(it).copy(lastHealthTime = maxOf(it.lastHealthTime, t)) }
        }
    }

    fun stopFindPhone() {
        findPhone.stop()
        WatchState.set { it.copy(findingPhone = false) }
    }

    // ---------- high-level actions used by the UI ----------

    /**
     * Full sync with feedback: ignores extra taps while running, says when the watch isn't
     * connected, and if the watch doesn't answer within 8 s it reconnects instead of doing nothing.
     */
    fun syncAll() {
        if (WatchState.ui.value.syncing) return
        if (WatchState.ui.value.conn != Conn.CONNECTED || writeChar == null) {
            WatchState.set { it.copy(syncNote = "Watch not connected – tap Connect on the Device page") }
            if (prefs.deviceAddress != null && WatchState.ui.value.conn == Conn.DISCONNECTED) { reconnectDelay = 2000L; connectSaved() }
            return
        }
        val start = System.currentTimeMillis()
        WatchState.set { it.copy(syncing = true, syncNote = null) }
        syncTime()
        syncSettings()
        syncProfile()
        syncAlarms()
        fetchActivity()
        main.postDelayed({
            if (lastRx >= start) {
                WatchState.set { it.copy(syncing = false, syncNote = "Synced ✓", lastSync = System.currentTimeMillis()) }
            } else if (wantConnected) {
                // No reply yet. Check the Bluetooth link before doing anything drastic.
                val probeAt = System.currentTimeMillis()
                probeLink()
                main.postDelayed({
                    if (lastRx >= probeAt) {
                        WatchState.log("Sync: watch is connected but didn't reply – not reconnecting")
                        WatchState.set { it.copy(syncing = false, syncNote = "Watch is connected but didn't reply – wake the watch and try again") }
                    } else if (wantConnected && WatchState.ui.value.conn == Conn.CONNECTED) {
                        WatchState.log("Sync: Bluetooth link is gone – reconnecting")
                        WatchState.set { it.copy(syncing = false, syncNote = "Connection lost – reconnecting…", conn = Conn.DISCONNECTED) }
                        closeGatt()
                        reconnectDelay = 2000L
                        scheduleReconnect()
                    } else WatchState.set { it.copy(syncing = false) }
                }, 3000)
            } else WatchState.set { it.copy(syncing = false) }
        }, 8000)
    }

    fun syncTime() {
        send(Protocol.timeMode(prefs.is24h), "Time format")
        if (send(Protocol.setDateTime(Calendar.getInstance(), prefs.fullYear), "Set time") &&
            clock.set(System.currentTimeMillis())) prefs.watchClock = clock.toString()
    }

    fun syncSettings() {
        send(Protocol.headsUp(prefs.headsUp), "Raise to wake")
        send(Protocol.lostReminder(prefs.lostReminder), "Lost reminder")
        send(
            Protocol.quietHours(prefs.quietOn, prefs.quietStart / 60, prefs.quietStart % 60,
                prefs.quietEnd / 60, prefs.quietEnd % 60), "Quiet hours"
        )
        send(
            Protocol.sedentary(prefs.sedentaryOn, prefs.sedentaryStart / 60, prefs.sedentaryStart % 60,
                prefs.sedentaryEnd / 60, prefs.sedentaryEnd % 60, prefs.sedentaryInterval), "Move reminder"
        )
        if (prefs.waterOn) syncWater()
        if (prefs.timedUsed) syncTimed()
        send(Protocol.hourlyMeasure(prefs.hourlyMeasure), "Hourly health check")
        send(
            Protocol.sleepTime(prefs.sleepStart / 60, prefs.sleepStart % 60,
                prefs.sleepEnd / 60, prefs.sleepEnd % 60), "Sleep time"
        )
    }

    /** Medicine, exercise and reading reminders, then the list of which reminders are on. */
    fun syncTimed() {
        val timed = (0..2).map { prefs.timedReminder(it) }
        timed.forEachIndexed { i, t -> send(Protocol.timedReminder(i, t.on, t.minutes / 60, t.minutes % 60), "Reminder ${i + 1}") }
        send(Protocol.reminderMask(prefs.sedentaryOn, prefs.waterOn, timed.map { it.on }), "Reminders on/off")
    }

    fun syncProfile() = send(
        Protocol.personalInfo(prefs.heightCm, prefs.weightKg, prefs.age, prefs.stepGoal, prefs.metric),
        "Profile & step goal"
    )

    fun syncAlarms() {
        for (i in 0 until ALARM_COUNT) {
            val a = prefs.alarm(i)
            send(Protocol.alarm(i, a.on, a.minutes / 60, a.minutes % 60, a.repeat), "Alarm ${i + 1}")
        }
    }

    fun fetchActivity() {
        burst()
        // Battery first: its reply tells us if the watch is on the charger before the readings arrive.
        send(Protocol.batteryRequest())
        WatchState.set { it.copy(lastSync = System.currentTimeMillis()) }
        fun cal(ms: Long): Calendar? = if (ms <= 0) null else clock.askFrom(ms)
        // One hour back for steps & hourly health: that hour may have newer values than the last time we asked.
        send(Protocol.requestFitness(cal((prefs.lastStepSample - 3600_000L).coerceAtLeast(0L)), cal(prefs.lastHrSample)), "Fetch steps & heart rate")
        send(Protocol.requestSleep(cal(prefs.lastSleepSample)), "Fetch sleep")
        // Share with Health Connect once the answers are in (does nothing unless the user turned it on).
        main.removeCallbacks(shareHealth); main.postDelayed(shareHealth, 15_000)
    }

    /** Download the forecast (background thread) and send it to the watch. */
    fun refreshWeather(onDone: ((String?) -> Unit)? = null) {
        if (prefs.weatherAuto) {
            Weather.locate(this) { place ->
                if (place != null) {
                    prefs.weatherCity = place.name; prefs.weatherLat = place.lat.toFloat(); prefs.weatherLon = place.lon.toFloat()
                }
                fetchWeatherNow(onDone)
            }
        } else fetchWeatherNow(onDone)
    }

    private fun fetchWeatherNow(onDone: ((String?) -> Unit)?) {
        val city = prefs.weatherCity ?: run { onDone?.invoke("Set your city first (Device → Weather)."); return }
        val lat = prefs.weatherLat.toDouble(); val lon = prefs.weatherLon.toDouble()
        Thread {
            val err = try {
                val w = Weather.fetch(city, lat, lon)
                main.post {
                    WatchState.set { it.copy(weather = w) }
                    sendWeather(w)
                }
                null
            } catch (e: Exception) {
                WatchState.log("Weather failed: ${e.message}")
                "Couldn't get the weather. Check your internet."
            }
            main.post { onDone?.invoke(err) }
        }.start()
    }

    fun sendWeather(w: WeatherNow) {
        if (!prefs.weatherOn || WatchState.ui.value.conn != Conn.CONNECTED) return
        val days = listOf(Protocol.weatherIcon(w.code) to w.tempC) +
            w.days.drop(1).map { (code, max, _) -> Protocol.weatherIcon(code) to max }
        fun t(c: Int) = if (prefs.celsius) c else c * 9 / 5 + 32
        val conv = days.map { (i, c) -> i to t(c) }
        // Same set of frames the HK8 Ultra gets from Gadgetbridge: city, week, highs/lows, now, UV/pressure.
        send(Protocol.weatherCity(w.city), "Weather city")
        send(Protocol.weather(conv), "Weather week")
        send(Protocol.weatherMinMax(w.days.map { (_, max, min) -> t(max) to t(min) }), "Weather highs/lows")
        send(Protocol.weatherNowHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), Protocol.weatherIcon(w.code),
            t(w.tempC), w.windDir, w.humidity, w.uv), "Weather now")
        if (w.pressure > 0) send(Protocol.weatherUvPressure(w.uv, w.pressure), "Weather UV/pressure")
    }

    /** Switch to one of the watch's built-in faces (experimental on the HK9). */
    fun setBuiltInFace(n: Int) {
        prefs.builtInFace = n
        send(Protocol.builtInFace(n), "Watch face $n (experimental)")
    }

    fun findWatch() = send(Protocol.findDevice(), "Find watch")

    // ---------- one heart-rate measurement, like the watch's own (about 30 s) ----------
    private var hrStart = 0L
    private var hrGotLive = false
    private val hrValues = ArrayList<Int>()

    /**
     * Starts or stops a 30-second measurement. Live values from the watch update one number on
     * screen; at the end the app stops the watch, keeps one result (the median of the last
     * readings) and saves it. If the watch sends no live values, the app asks for its saved
     * readings instead and shows the newest one.
     */
    fun measureHeartRate(on: Boolean) {
        main.removeCallbacks(hrTick); main.removeCallbacks(hrPoll)
        if (!on) { finishHr(stoppedByUser = true); return }
        send(Protocol.singleHeartRate31(true))
        send(Protocol.realtimeHeartRate31(true))
        if (!send(Protocol.realtimeHeartRate(true), "Heart rate ON")) {
            WatchState.set { it.copy(hrNote = "Watch not connected.") }
            return
        }
        hrStart = System.currentTimeMillis(); hrGotLive = false; hrValues.clear()
        WatchState.set { it.copy(measuringHr = true, hrNote = null, hrSecondsLeft = HR_SECONDS, heartRate = null) }
        main.postDelayed(hrTick, 1000)
        main.postDelayed(hrPoll, 10_000)
    }

    private val HR_SECONDS = 30

    private fun stopHrCommands() {
        send(Protocol.singleHeartRate31(false)); send(Protocol.realtimeHeartRate31(false)); send(Protocol.realtimeHeartRate(false))
    }

    /** Counts down once a second; ends the measurement at 0. */
    private val hrTick = object : Runnable {
        override fun run() {
            if (!WatchState.ui.value.measuringHr) return
            val left = HR_SECONDS - ((System.currentTimeMillis() - hrStart) / 1000).toInt()
            if (left <= 0) { finishHr(stoppedByUser = false); return }
            WatchState.set { it.copy(hrSecondsLeft = left) }
            main.postDelayed(this, 1000)
        }
    }

    /** No live values after 10 s: ask the watch for its saved readings every 10 s instead. */
    private val hrPoll = object : Runnable {
        override fun run() {
            if (WatchState.ui.value.measuringHr && hrValues.isEmpty()) {
                fetchActivity()
                main.postDelayed(this, 10_000)
            }
        }
    }

    private fun finishHr(stoppedByUser: Boolean) {
        main.removeCallbacks(hrTick); main.removeCallbacks(hrPoll)
        val wasMeasuring = WatchState.ui.value.measuringHr
        stopHrCommands()
        if (!wasMeasuring) return
        val last = hrValues.takeLast(10).sorted()
        if (last.isNotEmpty()) {
            val result = last[last.size / 2]
            WatchState.addSample(Sample(System.currentTimeMillis(), null, result))
            WatchState.set { it.copy(measuringHr = false, heartRate = result, hrSecondsLeft = 0,
                hrNote = "Result: $result bpm – saved to your history.",
                lastHealthTime = maxOf(it.lastHealthTime, System.currentTimeMillis())) }
            WatchState.log("Heart rate result $result bpm (from ${hrValues.size} readings)")
        } else if (hrGotLive) {
            // The watch saved a reading during the measurement (shown already).
            WatchState.set { it.copy(measuringHr = false, hrSecondsLeft = 0, hrNote = "Result from the watch: ${it.heartRate ?: "–"} bpm.") }
        } else {
            WatchState.set { it.copy(measuringHr = false, hrSecondsLeft = 0,
                hrNote = if (stoppedByUser) "Stopped." else "The watch didn't send a reading. Measure on the watch (Heart rate app) – the result appears here after sync.") }
            fetchActivity()
        }
    }

    // ---------- blood oxygen: one 40-second measurement with a countdown ----------
    private var spo2Start = 0L
    private val SPO2_SECONDS = 40

    fun measureSpo2(on: Boolean = true) {
        main.removeCallbacks(spo2Tick)
        if (!on) { send(Protocol.spo2Single(false)); WatchState.set { it.copy(measuringSpo2 = false, spo2Note = "Stopped.") }; return }
        if (!send(Protocol.spo2Single(true), "Blood oxygen")) { WatchState.set { it.copy(spo2Note = "Watch not connected.") }; return }
        spo2Start = System.currentTimeMillis()
        WatchState.set { it.copy(measuringSpo2 = true, spo2SecondsLeft = SPO2_SECONDS, spo2Note = null, spo2 = null) }
        main.postDelayed(spo2Tick, 1000)
    }

    private val spo2Tick = object : Runnable {
        override fun run() {
            if (!WatchState.ui.value.measuringSpo2) return
            val gone = ((System.currentTimeMillis() - spo2Start) / 1000).toInt()
            val left = SPO2_SECONDS - gone
            if (gone > 0 && gone % 10 == 0) fetchActivity()     // some firmwares only save the result
            if (left <= 0) {
                send(Protocol.spo2Single(false))
                WatchState.set { it.copy(measuringSpo2 = false, spo2SecondsLeft = 0,
                    spo2Note = if (it.spo2 != null) "Result: ${it.spo2}%" else "No reading from the watch. Try measuring on the watch – the result appears here after sync.") }
                return
            }
            WatchState.set { it.copy(spo2SecondsLeft = left) }
            main.postDelayed(this, 1000)
        }
    }

    // ---------- sending faces and apps ----------
    private var sending: kotlinx.coroutines.Job? = null
    private val answers = kotlinx.coroutines.channels.Channel<ByteArray>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    private fun fileChannel(g: BluetoothGatt, kind: String): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        fun find(u: UUID) = g.services.firstNotNullOfOrNull { it.getCharacteristic(u) }
        val write = find(if (kind == "pack") Protocol.SIFLI_DATA else Protocol.FILE_WRITE) ?: return null
        val notify = (if (kind == "pack") write else find(Protocol.FILE_NOTIFY)) ?: return null
        return write to notify
    }

    /** Sends a checked file. Progress and result show up in [UiState.sendProgress] and [UiState.sendNote]. */
    fun sendFile(f: WatchFile) {
        if (sending != null) return
        fun stop(why: String) = WatchState.set { it.copy(sendProgress = null, sendNote = why) }
        val st = WatchState.ui.value
        val g = gatt
        if (g == null || st.conn != Conn.CONNECTED || (prefs.handshakeOn && !handshakeDone)) return stop("Connect the watch first.")
        val kind = if (f is WatchFile.Pack) "pack" else "face"
        val (write, notify) = fileChannel(g, kind).takeIf { st.fileKind == kind } ?: return stop("This file is for another type of watch. Nothing was sent.")
        if (!st.charging && (st.battery ?: 0) < 30) return stop("Charge the watch to at least 30% first.")
        val link = object : FileLink {
            override val maxWrite get() = this@WatchService.maxWrite
            override suspend fun command(bytes: ByteArray) { sendRaw(bytes) }
            override suspend fun file(bytes: ByteArray) { queue.add(Op.Write(write, bytes, file = true)); next() }
            override suspend fun answer() = answers.receive()
        }
        while (answers.tryReceive().isSuccess) { /* old messages */ }
        WatchState.log("Sending ${f.name} (${f.size / 1024} KB) to the watch")
        WatchState.set { it.copy(sendProgress = 0f, sendNote = null) }
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val result = try {
                queue.add(Op.Enable(notify)); next()
                kotlinx.coroutines.delay(600)
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                FileSender(link) { p -> WatchState.set { it.copy(sendProgress = p) } }.send(f)
                "Sent, and the watch confirmed it. Check the watch's screen."
            } catch (e: FileSender.Failed) { e.message!! }
            catch (e: kotlinx.coroutines.CancellationException) { e.message ?: "Stopped." }
            finally { if (gatt === g) g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED) }
            WatchState.log("Send to watch: $result")
            stop(result)
        }
        sending = job
        job.invokeOnCompletion { sending = null }
        job.start()
    }

    fun cancelFile() { sending?.cancel(kotlinx.coroutines.CancellationException("Stopped. The watch keeps its old face.")) }

    private var cameraOnAt = 0L
    fun cameraMode(on: Boolean): Boolean {
        if (on) cameraOnAt = System.currentTimeMillis()
        return send(Protocol.cameraMode(on), if (on) "Camera mode ON" else "Camera mode OFF")
    }

    // ---------- blood pressure: one measurement started from the phone ----------
    private var bpStart = 0L
    private val BP_SECONDS = 60

    fun measureBp(on: Boolean) {
        if (!on) { finishBp("Stopped."); return }
        if (!send(Protocol.bloodPressure(true), "Blood pressure")) { WatchState.set { it.copy(bpNote = "Watch not connected.") }; return }
        bpStart = System.currentTimeMillis()
        lastLiveBp = "" to 0L   // the same result as last time is still a new measurement
        WatchState.set { it.copy(measuringBp = true, bpSecondsLeft = BP_SECONDS, bpNote = null) }
        main.removeCallbacks(bpTick); main.postDelayed(bpTick, 1000)
    }

    private val bpTick = object : Runnable {
        override fun run() {
            if (!WatchState.ui.value.measuringBp) return
            val left = BP_SECONDS - ((System.currentTimeMillis() - bpStart) / 1000).toInt()
            if (left <= 0) { finishBp("No result from the watch. Start it on the watch instead – the result appears here after sync."); fetchActivity(); return }
            WatchState.set { it.copy(bpSecondsLeft = left) }
            main.postDelayed(this, 1000)
        }
    }

    private fun finishBp(note: String) {
        main.removeCallbacks(bpTick)
        if (writeChar != null) send(Protocol.bloodPressure(false))
        WatchState.set { it.copy(measuringBp = false, bpSecondsLeft = 0, bpNote = note) }
    }

    /** Sent on its own, and with the other settings only while it's on, because it isn't proven on this watch. */
    fun syncWater() = send(Protocol.water(prefs.waterOn, prefs.waterStart / 60, prefs.waterStart % 60,
        prefs.waterEnd / 60, prefs.waterEnd % 60, prefs.waterInterval), "Water reminder")

    /** Replaces the contacts on the watch. Only on the user's request, never as part of a sync. */
    fun sendContacts(list: List<WatchContact>, sos: Int): Boolean {
        if (WatchState.ui.value.conn != Conn.CONNECTED || writeChar == null) return false
        send(Protocol.contactCount(sos, list.size), "Contacts (${list.size})")
        list.forEachIndexed { i, c -> send(Protocol.contactName(i, c.name)); send(Protocol.contactNumber(i, c.number)) }
        return true
    }

    fun reboot() = send(Protocol.reboot(), "Reboot watch")

    fun factoryReset() = send(Protocol.factoryReset(), "FACTORY RESET")

    fun notifyWatch(source: Int, text: String) {
        if (WatchState.ui.value.conn != Conn.CONNECTED) return
        send(Protocol.notification(source, text, prefs.utf8Text), "Notification")
    }

    fun incomingCall(name: String) = send(Protocol.incomingCall(name, prefs.utf8Text), "Incoming call")

    fun callEnded() = send(Protocol.endCall(), "Call ended")
}
