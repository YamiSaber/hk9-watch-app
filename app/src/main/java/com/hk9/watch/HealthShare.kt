package com.hk9.watch

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Pressure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Copies readings to Health Connect (Android's shared health store on the phone), so other health
 * apps can use them. Write only, off by default, and only for the data types the user allows.
 * Every record has a fixed id, so sending it again never makes a double.
 */
object HealthShare {
    val PERMISSIONS = setOf(
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(BloodPressureRecord::class),
        HealthPermission.getWritePermission(SleepSessionRecord::class),
    )
    private const val DAY = 24 * 3600_000L
    private val lock = Mutex()
    /** Last outcome, shown in Settings. */
    val status = MutableStateFlow<String?>(null)

    fun available(ctx: Context) = HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE

    suspend fun push(ctx: Context) {
        val prefs = Prefs(ctx)
        if (!prefs.healthConnect || !lock.tryLock()) return
        try {
            if (!available(ctx)) { status.value = "Health Connect isn't available on this phone."; return }
            val client = HealthConnectClient.getOrCreate(ctx)
            val granted = client.permissionController.getGrantedPermissions()
            if (granted.none { it in PERMISSIONS }) { status.value = "Not allowed yet. Turn the switch off and on to allow it."; return }
            val now = System.currentTimeMillis()
            // First time: the last 30 days. Later: two days before the last copy, for readings that arrive late.
            val from = if (prefs.healthConnectLast == 0L) now - 30 * DAY else prefs.healthConnectLast - 2 * DAY
            val st = WatchState.ui.value
            val records = withContext(Dispatchers.Default) { build(st, from, now) }
                .filter { HealthPermission.getWritePermission(it::class) in granted }
            for (part in records.chunked(500)) client.insertRecords(part)
            prefs.healthConnectLast = now
            status.value = "Last copied ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(now))}"
            WatchState.log("Health Connect: ${records.size} records copied")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status.value = "Couldn't copy right now. The app tries again at the next sync."
            WatchState.log("Health Connect failed: ${e.javaClass.simpleName} ${e.message}")
        } finally { lock.unlock() }
    }

    private fun zone(t: Long): ZoneOffset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(t))

    private fun meta(id: String, version: Long = 1L) =
        Metadata.autoRecorded(clientRecordId = id, clientRecordVersion = version, device = Device(type = Device.TYPE_WATCH))

    private fun build(st: UiState, from: Long, now: Long): List<Record> {
        val out = ArrayList<Record>()
        // Health Connect refuses values outside its own limits (e.g. pressure above 200); those stay in this app only.
        fun add(make: () -> Record) { try { out.add(make()) } catch (_: IllegalArgumentException) {} }
        val worn = WatchState.wornOnly(st.history, st.sleep).filter { it.timeMillis in from..now }

        // Steps: one record per hour with the highest count seen for that hour.
        val hours = HashMap<Long, Int>()
        for (s in worn) { val n = s.steps ?: continue; if (n > 0) hours[s.timeMillis] = maxOf(hours[s.timeMillis] ?: 0, n) }
        for ((t, n) in hours) {
            val end = minOf(t + 3600_000L, now)
            if (end - t >= 60_000L) add {
                StepsRecord(startTime = Instant.ofEpochMilli(t), startZoneOffset = zone(t), endTime = Instant.ofEpochMilli(end),
                    endZoneOffset = zone(end), count = n.toLong(), metadata = meta("hk9-steps-$t", n.toLong()))
            }
        }
        for (s in worn) {
            val t = s.timeMillis; val at = Instant.ofEpochMilli(t)
            s.bpm?.let { v -> add {
                HeartRateRecord(startTime = at, startZoneOffset = zone(t), endTime = at.plusSeconds(1), endZoneOffset = zone(t),
                    samples = listOf(HeartRateRecord.Sample(time = at, beatsPerMinute = v.toLong())), metadata = meta("hk9-hr-$t-$v"))
            } }
            s.spo2?.let { v -> add {
                OxygenSaturationRecord(time = at, zoneOffset = zone(t), percentage = Percentage(v.toDouble()), metadata = meta("hk9-ox-$t-$v"))
            } }
            s.bp?.let { v ->
                val sys = v.substringBefore('/').toDoubleOrNull(); val dia = v.substringAfter('/').toDoubleOrNull()
                if (sys != null && dia != null) add {
                    BloodPressureRecord(time = at, zoneOffset = zone(t), systolic = Pressure.millimetersOfMercury(sys),
                        diastolic = Pressure.millimetersOfMercury(dia), metadata = meta("hk9-bp-$t-$v"))
                }
            }
        }
        for (n in WatchState.nights(st.sleep)) {
            if (n.end < from || n.end > now) continue
            val stages = ArrayList<SleepSessionRecord.Stage>()
            var last = n.start
            for (g in n.segs.sortedBy { it.start }) {
                val a = maxOf(g.start, last); val b = g.end
                if (b <= a) continue
                stages.add(SleepSessionRecord.Stage(Instant.ofEpochMilli(a), Instant.ofEpochMilli(b), when (g.kind) {
                    1 -> SleepSessionRecord.STAGE_TYPE_LIGHT
                    2 -> SleepSessionRecord.STAGE_TYPE_DEEP
                    else -> SleepSessionRecord.STAGE_TYPE_AWAKE
                }))
                last = b
            }
            add {
                SleepSessionRecord(startTime = Instant.ofEpochMilli(n.start), startZoneOffset = zone(n.start),
                    endTime = Instant.ofEpochMilli(n.end), endZoneOffset = zone(n.end), stages = stages,
                    metadata = meta("hk9-sleep-${n.start}", n.end / 60_000L))
            }
        }
        return out
    }
}
