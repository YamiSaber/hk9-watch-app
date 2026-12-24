package com.hk9.watch

import android.content.Context
import android.content.SharedPreferences

/** All saved settings in one place. */
class Prefs(context: Context) {
    private val p: SharedPreferences =
        context.applicationContext.getSharedPreferences("hk9", Context.MODE_PRIVATE)

    var deviceAddress: String?
        get() = p.getString("addr", null)
        set(v) = p.edit().putString("addr", v).apply()
    var deviceName: String?
        get() = p.getString("name", null)
        set(v) = p.edit().putString("name", v).apply()

    // Alerts
    var notificationsOn by bool("notif_on", true)
    var callsOn by bool("calls_on", true)
    var utf8Text by bool("utf8_v2", true)   // Arabic letters on by default (v2.2.9)
    var allowedApps: Set<String>
        get() = p.getStringSet("apps", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("apps", v).apply()
    /** true = only apps in the list; false = all apps except system noise */
    var onlySelectedApps by bool("only_selected", false)

    /** Do Not Disturb on the phone also keeps notifications off the watch, except the ones it lets through. */
    var followDnd by bool("follow_dnd", true)
    /** Names of the [Protocol.ExtraIcon]s the user has seen working on the watch. */
    var extraIcons: Set<String>
        get() = p.getStringSet("extra_icons", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("extra_icons", v).apply()
    var swapFacebook by bool("swap_facebook", false)

    // Watch settings
    var is24h by bool("24h", true)
    var headsUp by bool("heads_up", true)
    var lostReminder by bool("lost", false)
    var quietOn by bool("quiet_on", false)
    var quietStart by int("quiet_start", 22 * 60)
    var quietEnd by int("quiet_end", 7 * 60)
    var sedentaryOn by bool("sed_on", false)
    var sedentaryStart by int("sed_start", 9 * 60)
    var sedentaryEnd by int("sed_end", 18 * 60)
    var sedentaryInterval by int("sed_interval", 45)
    var waterOn by bool("water_on", false)
    var waterStart by int("water_start", 9 * 60)
    var waterEnd by int("water_end", 21 * 60)
    var waterInterval by int("water_interval", 60)
    /** Reminders at a fixed time: 0 exercise, 1 medicine, 2 reading. Nothing is sent until one was changed. */
    var timedUsed by bool("timed_used", false)
    fun timedReminder(i: Int) = Alarm(i, p.getBoolean("timed_on_$i", false), p.getInt("timed_time_$i", listOf(18 * 60, 9 * 60, 21 * 60)[i]), 0x7f)
    fun setTimedReminder(i: Int, on: Boolean, minutes: Int) {
        p.edit().putBoolean("timed_on_$i", on).putInt("timed_time_$i", minutes).putBoolean("timed_used", true).apply()
    }
    /** People to call from the watch (see [WatchContact]); not part of the backup file, it holds other people's numbers. */
    var watchContacts: String
        get() = p.getString("watch_contacts", "") ?: ""
        set(v) = p.edit().putString("watch_contacts", v).apply()
    var sosContact by int("sos_contact", 0)
    var hourlyMeasure by bool("hourly_measure", true)
    var sleepStart by int("sleep_start", 23 * 60)
    var sleepEnd by int("sleep_end", 7 * 60)
    var fullYear by bool("full_year", true)

    // WearFit Pro handshake
    var handshakeOn by bool("hs_on", true)
    /** 0 = pair as new device, 1 = already bound */
    var handshakeType by int("hs_type", 0)
    /** "0" is what the verified open-source client sends and the watch accepts. */
    var userId: String
        get() = p.getString("uid", null) ?: "0"
        set(v) = p.edit().putString("uid", v).apply()

    // Profile
    var heightCm by int("height", 175)
    var weightKg by int("weight", 75)
    var age by int("age", 25)
    var stepGoal by int("goal", 8000)
    var metric by bool("metric", true)

    var startOnBoot by bool("boot", true)

    // Find phone
    var findPhoneSeconds by int("find_secs", 30)

    // Times the watch was on the charger, "start-end;..." (readings from then stay marked after unplugging)
    var chargeTimes: String
        get() = p.getString("charge_times", "") ?: ""
        set(v) = p.edit().putString("charge_times", v).apply()

    /** What the watch's clock was set to and when (see [WatchClock]). */
    var watchClock: String
        get() = p.getString("watch_clock", "") ?: ""
        set(v) = p.edit().putString("watch_clock", v).apply()

    // Table test (Device → Table test)
    var tableStart by long("table_start", 0L)          // 0 = not running
    var tableNotes: String
        get() = p.getString("table_notes", "") ?: ""
        set(v) = p.edit().putString("table_notes", v).apply()
    var tableResult: String
        get() = p.getString("table_result", "") ?: ""
        set(v) = p.edit().putString("table_result", v).apply()
    var tableWindows: String
        get() = p.getString("table_windows", "") ?: ""
        set(v) = p.edit().putString("table_windows", v).apply()

    /** When the last backup file was saved (0 = never). */
    var lastBackup by long("last_backup", 0L)

    // Health Connect (off until the user turns it on and allows it)
    var healthConnect by bool("health_connect", false)
    var healthConnectLast by long("health_connect_last", 0L)

    // Look & feel: 0 follow phone, 1 dark sporty, 2 clean light, 3 AMOLED black
    var themeMode by int("theme", 1)
    var accent by int("accent", 0)

    // Today page: card order and hidden cards (comma separated ids)
    var todayOrder: String
        get() = p.getString("today_order", null) ?: "morning,weather,rings,health,sleep,trends,awards,actions"
        set(v) = p.edit().putString("today_order", v).apply()
    var todayHidden: Set<String>
        get() = p.getStringSet("today_hidden", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("today_hidden", v).apply()

    // Watch battery readings since the last charge, "millis:percent;..." (for the time-left estimate)
    var batteryLog: String
        get() = p.getString("batt_log", "") ?: ""
        set(v) = p.edit().putString("batt_log", v).apply()

    // Battery history for the chart, "millis:percent:charging;..." (7 days)
    var batteryHistory: String
        get() = p.getString("batt_hist", "") ?: ""
        set(v) = p.edit().putString("batt_hist", v).apply()
    var lastFullCharge by long("batt_full_at", 0L)
    var batteryAlerts by bool("batt_alerts", true)

    // Hide unlikely health readings in charts (watch off the wrist, charging, glitches)
    var hideSuspicious by bool("hide_suspicious", true)

    // Battery: low-power connection after syncing, and how often to refresh (minutes)
    var powerSave by bool("power_save", true)
    var syncMinutes by int("sync_min", 30)

    // Weather (experimental, sent to the watch)
    var weatherOn by bool("weather_on", false)
    var weatherCity: String?
        get() = p.getString("w_city", null)
        set(v) = p.edit().putString("w_city", v).apply()
    var weatherLat: Float
        get() = p.getFloat("w_lat", 0f)
        set(v) = p.edit().putFloat("w_lat", v).apply()
    var weatherLon: Float
        get() = p.getFloat("w_lon", 0f)
        set(v) = p.edit().putFloat("w_lon", v).apply()
    var celsius by bool("celsius", true)
    var weatherAuto by bool("weather_auto", true)   // follow the phone's location

    // Calls: true = talk through the watch speaker/mic, false = keep audio on the phone
    var callAudioWatch by bool("call_audio_watch", true)

    // Watch faces
    var builtInFace by int("face_builtin", 1)
    var faceBg: String?
        get() = p.getString("face_bg", null)
        set(v) = p.edit().putString("face_bg", v).apply()
    var faceStyle by int("face_style", 0)
    var faceColor by int("face_color", 0)
    var faceBgPreset by int("face_preset", 0)      // gradient used when there's no photo
    var faceMarks by bool("face_marks", true)      // keep the ready-made face's own numbers over the photo
    var faceDim by int("face_dim", 25)             // % darkening over a photo, for readable text
    var faceShowDate by bool("face_date", true)
    var faceShowData by bool("face_data", true)

    // History bookmarks (millis), 0 = never synced
    var lastStepSample by long("last_steps", 0L)
    var lastHrSample by long("last_hr", 0L)
    var lastSleepSample by long("last_sleep", 0L)
    /** The user pressed Disconnect: don't reconnect by ourselves until they press Connect. */
    var userDisconnected by bool("user_disconnected", false)
    /** Today page sleep card: 0 = compact, 1 = full. */
    var sleepCardStyle by int("sleep_card_style", 0)
    /** One-time move of the Sleep card below the health readings (v2.2.8). */
    var sleepMoved by bool("sleep_moved_v1", false)

    fun alarm(i: Int): Alarm = Alarm(
        i,
        p.getBoolean("al_on_$i", false),
        p.getInt("al_time_$i", 7 * 60),
        p.getInt("al_rep_$i", 0x1F)
    )

    fun saveAlarm(a: Alarm) = p.edit()
        .putBoolean("al_on_${a.id}", a.on)
        .putInt("al_time_${a.id}", a.minutes)
        .putInt("al_rep_${a.id}", a.repeat)
        .apply()

    // ---------- settings in a backup file ----------

    /** The settings that go into a backup, with their current values. Only ones the user has changed. */
    fun exportSettings(): Map<String, Any> {
        val all = p.all
        return BACKUP_KEYS.mapNotNull { (key, check) -> all[key]?.takeIf(check)?.let { key to it } }.toMap()
    }

    /** Takes over settings from a backup. Unknown names and values that make no sense are left out. Returns how many were set. */
    fun importSettings(values: Map<String, Any>): Int {
        val e = p.edit()
        var n = 0
        for ((key, v) in values) {
            if (BACKUP_KEYS[key]?.invoke(v) != true) continue
            when (v) {
                is Boolean -> e.putBoolean(key, v)
                is Int -> e.putInt(key, v)
                is Float -> e.putFloat(key, v)
                is String -> e.putString(key, v)
                is Set<*> -> e.putStringSet(key, v.filterIsInstance<String>().toSet())
                else -> continue
            }
            n++
        }
        e.apply()
        return n
    }

    companion object {
        /**
         * Every setting a backup may hold, with a check of its type and range. Left out on purpose: the paired
         * watch and its handshake, sync bookmarks and battery logs (they belong to this phone), the face photo
         * (a file outside the app) and Health Connect (needs its own permission).
         */
        private val BACKUP_KEYS: Map<String, (Any) -> Boolean> = buildMap {
            for (k in listOf("notif_on", "calls_on", "utf8_v2", "only_selected", "follow_dnd", "swap_facebook", "24h", "heads_up", "lost",
                "quiet_on", "sed_on", "water_on", "timed_used", "timed_on_0", "timed_on_1", "timed_on_2", "hourly_measure", "full_year", "metric", "boot", "batt_alerts", "hide_suspicious", "power_save",
                "weather_on", "celsius", "weather_auto", "call_audio_watch", "face_date", "face_data", "face_marks", "sleep_moved_v1")) put(k) { it is Boolean }
            fun int(key: String, range: IntRange) = put(key) { it is Int && it in range }
            val time = 0 until 24 * 60
            for (k in listOf("quiet_start", "quiet_end", "sed_start", "sed_end", "water_start", "water_end", "timed_time_0", "timed_time_1", "timed_time_2", "sleep_start", "sleep_end")) int(k, time)
            int("sed_interval", 15..180); int("water_interval", 15..240); int("height", 50..250); int("weight", 20..350); int("age", 1..120); int("goal", 500..100_000)
            int("find_secs", 5..120); int("theme", 0..THEMES.lastIndex); int("accent", 0..ACCENTS.lastIndex); int("sync_min", 5..240)
            int("face_builtin", 1..20); int("face_style", 0..20); int("face_color", 0..20); int("face_preset", 0..20); int("face_dim", 0..100)
            int("sleep_card_style", 0..1)
            for (i in 0 until ALARM_COUNT) { put("al_on_$i") { it is Boolean }; int("al_time_$i", time); int("al_rep_$i", 0..0xFF) }
            put("w_lat") { it is Float && it in -90f..90f }; put("w_lon") { it is Float && it in -180f..180f }
            put("w_city") { it is String }; put("today_order") { it is String }
            for (k in listOf("apps", "today_hidden", "extra_icons")) put(k) { it is Set<*> }
        }
    }

    // --- small delegate helpers ---
    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = p.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            p.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, def: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = p.getInt(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) =
            p.edit().putInt(key, value).apply()
    }

    private fun long(key: String, def: Long) = object : kotlin.properties.ReadWriteProperty<Any?, Long> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = p.getLong(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Long) =
            p.edit().putLong(key, value).apply()
    }
}

/** minutes = minutes after midnight; repeat bit0 = Mon ... bit6 = Sun, 0x80 = once */
data class Alarm(val id: Int, val on: Boolean, val minutes: Int, val repeat: Int)

const val ALARM_COUNT = 5
