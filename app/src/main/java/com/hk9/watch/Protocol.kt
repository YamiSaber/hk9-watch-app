package com.hk9.watch

import java.util.Calendar
import java.util.UUID

/**
 * Wearfit / Makibes-HR3 style protocol, as documented in Gadgetbridge
 * (MakibesHR3Constants + WearFit support, which says the HK watches use this protocol).
 *
 * Frame sent to the watch:   AB 00 [len] FF [cmd] 80 [args...]
 *   len = number of argument bytes + 3
 *   Two-byte commands (e.g. 31 12) overwrite the 80 byte.
 * Frames longer than 20 bytes are split; every chunk after the first starts
 * with a segment index byte counting from 0x00.
 *
 * Reports from the watch: bytes 4..5 are the report code, arguments start at byte 6.
 */
object Protocol {
    // Nordic-UART style service used by these watches
    val SERVICE: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    val CHAR_WRITE: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    val CHAR_NOTIFY: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    /** File channel for one-file watch faces, and the SiFli channel for packages (faces and apps). */
    val FILE_WRITE: UUID = UUID.fromString("6e400012-b5a3-f393-e0a9-e50e24dcca9e")
    val FILE_NOTIFY: UUID = UUID.fromString("6e400013-b5a3-f393-e0a9-e50e24dcca9e")
    val SIFLI_DATA: UUID = UUID.fromString("00000000-0000-0200-6473-5f696c666973")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // ---- Commands (phone -> watch) ----
    const val CMD_FACTORY_RESET = 0x23
    const val CMD_REQUEST_FITNESS = 0x51
    /** Sleep history (fbiego/dt78: TX AB 00 09 FF 52 80 00 yy mm dd hh 00). */
    const val CMD_REQUEST_SLEEP = 0x52
    const val RPT_SLEEP = 0x5280
    const val CMD_FIND_DEVICE = 0x71
    const val CMD_NOTIFICATION = 0x72
    const val CMD_ALARM = 0x73
    const val CMD_PERSONAL_INFO = 0x74
    const val CMD_SEDENTARY = 0x75
    const val CMD_QUIET_HOURS = 0x76
    const val CMD_HEADS_UP = 0x77
    const val CMD_CAMERA_MODE = 0x79
    const val CMD_LOST_REMINDER = 0x7a
    const val CMD_TIME_MODE = 0x7c
    const val CMD_SLEEP_TIME = 0x7f
    const val CMD_REALTIME_HR = 0x84
    const val CMD_DATE_TIME = 0x93
    const val CMD_REBOOT = 0xff
    val CMD_SPO2_SINGLE = byteArrayOf(0x31, 0x11)
    val CMD_SPO2_REALTIME = byteArrayOf(0x31, 0x12)

    // ---- Notification sources ----
    const val SRC_CALL = 0x01
    const val SRC_STOP_CALL = 0x02
    const val SRC_MESSAGE = 0x03
    const val SRC_QQ = 0x07
    const val SRC_WECHAT = 0x09
    const val SRC_WHATSAPP = 0x0a
    const val SRC_LINE = 0x0e
    const val SRC_TWITTER = 0x0f
    // Icon codes per fbiego/dt78 (WearFit 2.0): 0x10 Messenger, 0x11 Facebook, 0x12 Instagram, 0x08 Skype
    const val SRC_MESSENGER = 0x10
    const val SRC_FACEBOOK = 0x11
    const val SRC_INSTAGRAM = 0x12
    const val SRC_SKYPE = 0x08
    const val SRC_WEIBO = 0x13
    const val SRC_KAKAO = 0x14

    /**
     * Icons only some watches have (fbiego/dt78, chronos.md). A watch that doesn't know a code shows
     * nothing at all, so each one is used only after the user tested it and turned it on. Until then
     * these apps use [fallback].
     */
    enum class ExtraIcon(val label: String, val code: Int, val fallback: Int, vararg val packages: String) {
        TELEGRAM("Telegram", 0x18, SRC_MESSAGE, "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
        GMAIL("Gmail", 0x0b, SRC_MESSAGE, "com.google.android.gm"),
        SNAPCHAT("Snapchat", 0x1a, SRC_MESSAGE, "com.snapchat.android"),
        TIKTOK("TikTok", 0x1d, SRC_MESSAGE, "com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        WHATSAPP_BUSINESS("WhatsApp Business", 0x20, SRC_WHATSAPP, "com.whatsapp.w4b"),
    }

    // ---- Reports (watch -> phone) ----
    const val RPT_FIND_PHONE = 0x7d
    const val RPT_HEART_RATE = 0x84
    const val RPT_BATTERY = 0x91
    const val RPT_SOFTWARE = 0x92
    const val RPT_FITNESS = 0x5108
    const val RPT_HR_SAMPLE = 0x5111
    const val RPT_STEPS_SAMPLE = 0x5120
    const val RPT_SPO2_SINGLE = 0x3111
    const val RPT_SPO2_REALTIME = 0x3112

    const val HR_NOT_WORN = 0xff
    const val HR_NO_READING = 0x00

    const val CHUNK = 20

    /** Build one full frame (before chunking). */
    fun frame(cmd: ByteArray, args: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArray(6 + args.size)
        out[0] = 0xAB.toByte()
        out[1] = 0x00
        out[2] = (args.size + 3).toByte()
        out[3] = 0xFF.toByte()
        out[4] = cmd[0]
        out[5] = if (cmd.size > 1) cmd[1] else 0x80.toByte()
        System.arraycopy(args, 0, out, 6, args.size)
        return out
    }

    fun frame(cmd: Int, vararg args: Int): ByteArray =
        frame(byteArrayOf(cmd.toByte()), ByteArray(args.size) { args[it].toByte() })

    /**
     * Split a frame into BLE writes.
     * If the negotiated MTU fits the whole frame, send it in one write (what the
     * working wearfit-pro-ble client does: raw chunks of mtu-3, no index byte).
     * Otherwise fall back to the official app's 20-byte chunks with an index byte.
     */
    fun chunk(frame: ByteArray, maxWrite: Int = CHUNK): List<ByteArray> {
        if (frame.size <= maxOf(maxWrite, CHUNK)) return listOf(frame)
        val parts = ArrayList<ByteArray>()
        parts.add(frame.copyOfRange(0, CHUNK))
        var pos = CHUNK
        var index = 0
        while (pos < frame.size) {
            val take = minOf(CHUNK - 1, frame.size - pos)
            val part = ByteArray(take + 1)
            part[0] = index.toByte()
            System.arraycopy(frame, pos, part, 1, take)
            parts.add(part)
            pos += take
            index++
        }
        return parts
    }

    // ---------- Command builders ----------

    fun setDateTime(cal: Calendar = Calendar.getInstance(), fullYear: Boolean = true): ByteArray {
        val year = cal.get(Calendar.YEAR)
        val y = if (fullYear) year else year - 2000
        return frame(
            CMD_DATE_TIME,
            0x00, (y shr 8) and 0xff, y and 0xff,
            cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
            cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), cal.get(Calendar.SECOND)
        )
    }

    fun timeMode(is24h: Boolean) = frame(CMD_TIME_MODE, if (is24h) 0x00 else 0x01)

    // ---------- WearFit Pro handshake (documented by github.com/milcorix/wearfit-pro-ble) ----------

    /**
     * Connect request the WearFit Pro app sends ~200 ms after notifications are on:
     * AB 00 len FF E0 80 [type] [modelLen] [model ASCII] [uidLen] [uid ASCII]
     * type: 0 = new device, 1 = already bound.
     */
    fun connectRequest(type: Int, phoneModel: String, uid: String): ByteArray {
        val model = phoneModel.filter { it.code in 0x20..0x7e }.take(12).ifEmpty { "android" }.toByteArray(Charsets.US_ASCII)
        val id = uid.take(20).toByteArray(Charsets.US_ASCII)
        val args = ByteArray(1 + 1 + model.size + 1 + id.size)
        var i = 0
        args[i++] = type.toByte()
        args[i++] = model.size.toByte()
        System.arraycopy(model, 0, args, i, model.size); i += model.size
        args[i++] = id.size.toByte()
        System.arraycopy(id, 0, args, i, id.size)
        return frame(byteArrayOf(0xE0.toByte(), 0x80.toByte()), args)
    }

    /** Dual-link status the app sends after the watch accepts the connection. */
    val DUAL_LINK: ByteArray = byteArrayOf(0xEA.toByte(), 0x00, 0x04, 0xFF.toByte(), 0xE3.toByte(), 0x01, 0x00)

    /** Ask the watch for firmware version, model code and feature bits. */
    fun deviceInfoRequest() = frame(0x92, 0x01)

    /** Read-only screen-size query (milcorix/wearfit-pro-ble): EA 00 03 00 14 01. */
    val SCREEN_QUERY: ByteArray = byteArrayOf(0xEA.toByte(), 0x00, 0x03, 0x00, 0x14, 0x01)

    /** Reply the watch expects to its heartbeat (EA .. 0B 02). */
    val HEARTBEAT_REPLY: ByteArray = byteArrayOf(0xEA.toByte(), 0x00, 0x03, 0x00, 0x0B, 0x02)

    fun findDevice() = frame(CMD_FIND_DEVICE)

    fun headsUp(on: Boolean) = frame(CMD_HEADS_UP, if (on) 1 else 0)

    fun lostReminder(on: Boolean) = frame(CMD_LOST_REMINDER, if (on) 1 else 0)

    fun quietHours(on: Boolean, sh: Int, sm: Int, eh: Int, em: Int) =
        frame(CMD_QUIET_HOURS, if (on) 1 else 0, sh, sm, eh, em)

    /** dt78 docs show a 6th byte: reminder interval in minutes (e.g. 0x2D = 45). */
    fun sedentary(on: Boolean, sh: Int, sm: Int, eh: Int, em: Int, intervalMin: Int = 45) =
        frame(CMD_SEDENTARY, if (on) 1 else 0, sh, sm, eh, em, intervalMin.coerceIn(15, 180))

    /** Automatic hourly health measuring (dt78: AB 00 04 FF 78 80 01/00). */
    fun hourlyMeasure(on: Boolean) = frame(0x78, if (on) 1 else 0)

    fun sleepTime(sh: Int, sm: Int, wh: Int, wm: Int) = frame(CMD_SLEEP_TIME, 0x01, sh, sm, wh, wm)

    /** repeat: bit0=Mon ... bit6=Sun, 0x80 = one time */
    fun alarm(id: Int, on: Boolean, hour: Int, minute: Int, repeat: Int) =
        frame(CMD_ALARM, id, if (on) 1 else 0, hour, minute, repeat)

    fun personalInfo(heightCm: Int, weightKg: Int, age: Int, stepGoal: Int, metric: Boolean): ByteArray {
        val stepLength = Math.round(heightCm * 0.43f)
        return frame(
            CMD_PERSONAL_INFO,
            stepLength, age, heightCm, weightKg, if (metric) 0x01 else 0x00,
            (stepGoal / 1000).coerceIn(1, 255),
            0x5a, 0x82, 0x3c, 0x5a, 0x28, 0xb4, 0x5d, 0x64
        )
    }

    fun realtimeHeartRate(on: Boolean) = frame(CMD_REALTIME_HR, if (on) 1 else 0)

    /** WearFit 2.0 style real-time heart rate (31 0A), documented in fbiego/dt78. */
    /** One-off heart-rate measurement (WearFit 2.0 style, 31 09). */
    fun singleHeartRate31(on: Boolean) = frame(byteArrayOf(0x31, 0x09), byteArrayOf(if (on) 1 else 0))
    fun realtimeHeartRate31(on: Boolean) = frame(byteArrayOf(0x31, 0x0A), byteArrayOf(if (on) 1 else 0))

    /** Ask for battery: AB 00 04 FF 91 80 01 -> reply 91 80 [0 discharging/1 charging/2 full] [percent]. */
    fun batteryRequest() = frame(RPT_BATTERY, 0x01)

    fun spo2Single(on: Boolean) = frame(CMD_SPO2_SINGLE, byteArrayOf(if (on) 1 else 0))

    /** Blood pressure, one measurement (fbiego/dt78: 31 21). The watch answers with 31 21 [upper] [lower]. */
    fun bloodPressure(on: Boolean) = frame(byteArrayOf(0x31, 0x21), byteArrayOf(if (on) 1 else 0))

    /** Drink reminder, same layout as [sedentary] (chronos-esp32, command 53). */
    fun water(on: Boolean, sh: Int, sm: Int, eh: Int, em: Int, intervalMin: Int) =
        frame(0x53, if (on) 1 else 0, sh, sm, eh, em, intervalMin.coerceIn(15, 240))

    // Contacts (fbiego/DT78-App-Android and chronos-esp32): first how many there are, then name and number of each.
    fun contactCount(sos: Int, count: Int) = frame(0xA5, sos, count)
    fun contactName(i: Int, name: String): ByteArray {
        val b = cleanText(name).toByteArray(Charsets.UTF_8)
        return frame(byteArrayOf(0xA2.toByte(), i.toByte()), if (b.size > 30) cutUtf8(b, 30) else b)
    }
    /** Two digits per byte with the second one first; "+" is sent as A, and an odd last digit gets a 0 that the length leaves out. */
    fun contactNumber(i: Int, number: String): ByteArray {
        val n = number.replace('+', 'A').let { if (it.length % 2 == 0) it else it + "0" }
        val packed = ByteArray(n.length / 2) { k -> "${n[k * 2 + 1]}${n[k * 2]}".toInt(16).toByte() }
        return frame(byteArrayOf(0xA3.toByte(), i.toByte()), byteArrayOf(number.length.toByte()) + packed)
    }

    /** Faster link while a file is being sent (andrewr8712/hk11-custom-watchfaces). */
    fun fastTransfer(on: Boolean) = frame(0x87, if (on) 1 else 0)
    /** Tells the watch a face is coming (0), arrived (1) or failed (2). */
    fun faceState(state: Int) = ByteArray(12).also { it[0] = 0xb0.toByte(); it[11] = state.toByte() }

    /** Reminder at a fixed time: kind 0 exercise, 1 medicine, 2 reading. Every day (same day bits as the alarms). */
    fun timedReminder(kind: Int, on: Boolean, hour: Int, minute: Int) =
        frame(byteArrayOf(0x9E.toByte(), kind.toByte()), byteArrayOf(0, if (on) 1 else 0, hour.toByte(), minute.toByte(), 0x7f))
    /** Which reminders are on. Always the complete set: a missing one is switched off. */
    fun reminderMask(move: Boolean, water: Boolean, timed: List<Boolean>): ByteArray =
        frame(0xA0, (if (move) 1 else 0) or (if (water) 2 else 0) or timed.withIndex().sumOf { (i, on) -> if (on) 0x10 shl i else 0 }, 0x10)

    fun cameraMode(on: Boolean) = frame(CMD_CAMERA_MODE, if (on) 1 else 0)

    /**
     * Weather, WearFit 2.0 layout (fbiego/dt78): AB 00 11 FF 7E 80 then 7 day pairs
     * [icon<<4 | sign][abs temp °C]. Icons: 0 sun+cloud, 1 sun, 2 snow, 3 rain, 4 clouds,
     * 5 tornado, 6 wind, 7 haze. Experimental on the HK9.
     */
    fun weather(days: List<Pair<Int, Int>>): ByteArray {
        val seven = (days + List(7) { days.lastOrNull() ?: (1 to 20) }).take(7)
        val args = IntArray(14)
        seven.forEachIndexed { i, (icon, t) ->
            args[i * 2] = ((icon and 0x0F) shl 4) or (if (t < 0) 1 else 0)
            args[i * 2 + 1] = kotlin.math.abs(t).coerceAtMost(99)
        }
        return frame(0x7E, *args)
    }

    // ----- WearFit Pro weather extras (HK8 Ultra code in Gadgetbridge: WearFitDeviceSupport.onSendWeather) -----

    /** Extended frame: EA 00 len FF cmd op payload (len = bytes after the length field). */
    fun eaFrame(cmd: Int, op: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 3
        val out = ByteArray(6 + payload.size)
        out[0] = 0xEA.toByte(); out[1] = (len shr 8).toByte(); out[2] = (len and 0xff).toByte()
        out[3] = 0xFF.toByte(); out[4] = cmd.toByte(); out[5] = op.toByte()
        System.arraycopy(payload, 0, out, 6, payload.size)
        return out
    }

    /** City name shown on the watch's weather screen: EA .. FF 7E 01 <len> <utf-8 name>. */
    fun weatherCity(name: String): ByteArray {
        var b = cleanText(name).toByteArray(Charsets.UTF_8)
        if (b.size > 30) b = cutUtf8(b, 30)
        return eaFrame(0x7E, 0x01, byteArrayOf(b.size.toByte()) + b)
    }

    /** Today + 6 days of high/low: AB .. FF 88 80, 2 bytes per day (max, min), bit 7 = below zero. */
    fun weatherMinMax(days: List<Pair<Int, Int>>): ByteArray {
        val seven = (days + List(7) { days.lastOrNull() ?: (25 to 15) }).take(7)
        fun enc(t: Int) = (kotlin.math.abs(t).coerceAtMost(127)) or (if (t < 0) 0x80 else 0)
        val args = IntArray(14)
        seven.forEachIndexed { i, (max, min) -> args[i * 2] = enc(max); args[i * 2 + 1] = enc(min) }
        return frame(0x88, *args)
    }

    /** Current hour: EA .. FF 7E 02 01 <hour> <icon<<4|sign> <temp> <wind dir hi> <lo> <humidity> <uv>. */
    fun weatherNowHour(hour: Int, icon: Int, temp: Int, windDir: Int, humidity: Int, uv: Int): ByteArray {
        val p = byteArrayOf(
            1, hour.toByte(),
            (((icon and 0x0F) shl 4) or (if (temp < 0) 1 else 0)).toByte(), kotlin.math.abs(temp).coerceAtMost(99).toByte(),
            (windDir / 256).toByte(), (windDir % 256).toByte(), humidity.coerceIn(0, 100).toByte(), uv.coerceIn(0, 20).toByte()
        )
        return eaFrame(0x7E, 0x02, p)
    }

    /** UV index and air pressure (hPa): AB .. FF 8A 80 <uv> <pressure hi> <lo> 00. */
    fun weatherUvPressure(uv: Int, pressure: Int) = frame(0x8A, uv.coerceIn(0, 20), pressure / 256, pressure % 256, 0)

    /** Map an Open-Meteo / WMO weather code to the watch's icon number. */
    fun weatherIcon(wmo: Int): Int = when (wmo) {
        0 -> 1
        1, 2 -> 0
        3 -> 4
        45, 48 -> 7
        in 51..67, in 80..82, in 95..99 -> 3
        in 71..77, 85, 86 -> 2
        else -> 0
    }

    /** Switch to built-in watch face n (dt78: AB 00 06 FF 95 80 01 0F nn). Experimental. */
    fun builtInFace(n: Int) = frame(0x95, 0x01, 0x0F, n.coerceIn(1, 20))

    fun reboot() = frame(CMD_REBOOT)

    fun factoryReset() = frame(CMD_FACTORY_RESET)

    /** Ask for step and heart-rate history newer than the given times (null = everything). */
    fun requestFitness(stepsSince: Calendar?, hrSince: Calendar?): ByteArray {
        fun part(c: Calendar?): IntArray = if (c == null) intArrayOf(0, 0, 0, 0, 0) else intArrayOf(
            c.get(Calendar.YEAR) - 2000, c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
            c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE)
        )
        return frame(CMD_REQUEST_FITNESS, 0x00, *part(stepsSince), *part(hrSince))
    }

    /**
     * Ask for sleep records since [since] (default: the last 7 days). The watch answers with one
     * 52 80 frame per sleep stage: yy mm dd hh mi type minutes(2 bytes). Source: fbiego/dt78
     * DT78_COMMANDS.md and DT78-App-Android (LEManager.syncData / ForegroundService).
     */
    fun requestSleep(since: Calendar?): ByteArray {
        val c = since ?: Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -7) }
        return frame(CMD_REQUEST_SLEEP, 0x00, c.get(Calendar.YEAR) - 2000, c.get(Calendar.MONTH) + 1,
            c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY), 0x00)
    }

    /**
     * Notification text: UTF-8 when [utf8] is on (Arabic etc.), otherwise ASCII.
     * The text is cleaned (one line, no emoji the watch can't draw) and kept to [maxBytes]:
     * the DT78 reference app caps it at 125 bytes; longer messages can arrive blank.
     */
    fun notification(source: Int, text: String, utf8: Boolean, maxBytes: Int = 120): ByteArray {
        val clean = cleanText(text)
        var body = if (utf8) clean.toByteArray(Charsets.UTF_8) else asciiBytes(clean)
        if (body.size > maxBytes) body = cutUtf8(body, maxBytes - 3) + "...".toByteArray()
        val args = ByteArray(2 + body.size)
        args[0] = source.toByte()
        args[1] = 0x02
        System.arraycopy(body, 0, args, 2, body.size)
        return frame(byteArrayOf(CMD_NOTIFICATION.toByte()), args)
    }

    /** One line, no emoji/pictographs (outside the basic plane), single spaces. */
    fun cleanText(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val keep = when {
                cp == '\n'.code || cp == '\r'.code || cp == '\t'.code -> { sb.append(' '); false }
                cp > 0xFFFF -> false                                  // emoji and other pictographs
                cp in 0x2600..0x27BF || cp in 0xFE00..0xFE0F || cp == 0x200D -> false   // symbols, emoji variation marks
                Character.getType(cp) == Character.CONTROL.toInt() -> false
                else -> true
            }
            if (keep) sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.toString().replace(Regex(" {2,}"), " ").trim()
    }

    /** Cut UTF-8 bytes to at most [max] without splitting a character. */
    private fun cutUtf8(b: ByteArray, max: Int): ByteArray {
        var end = max.coerceAtMost(b.size)
        while (end > 0 && end < b.size && (b[end].toInt() and 0xC0) == 0x80) end--   // don't stop inside a multi-byte letter
        return b.copyOf(end)
    }

    private fun asciiBytes(s: String): ByteArray {
        val clean = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
        return ByteArray(clean.length) { i ->
            val c = clean[i]
            if (c.code in 0x20..0x7e) c.code.toByte() else '?'.code.toByte()
        }
    }

    fun incomingCall(name: String, utf8: Boolean) = notification(SRC_CALL, name, utf8, 60)

    fun endCall() = notification(SRC_STOP_CALL, "", false)

    /**
     * Map an Android package to the watch's notification icon. [extra] = names of the [ExtraIcon]s that work
     * on this watch. [swapFacebook]: sources disagree on which of 0x10 and 0x11 is Facebook and which Messenger.
     */
    fun sourceFor(pkg: String, extra: Set<String> = emptySet(), swapFacebook: Boolean = false): Int {
        ExtraIcon.entries.firstOrNull { pkg in it.packages }?.let { return if (it.name in extra) it.code else it.fallback }
        val src = baseSource(pkg)
        return if (!swapFacebook) src else when (src) { SRC_MESSENGER -> SRC_FACEBOOK; SRC_FACEBOOK -> SRC_MESSENGER; else -> src }
    }

    private fun baseSource(pkg: String): Int = when {
        pkg.contains("whatsapp") -> SRC_WHATSAPP
        pkg == "com.facebook.orca" -> SRC_MESSENGER
        pkg.contains("instagram") -> SRC_INSTAGRAM
        pkg.contains("skype") -> SRC_SKYPE
        pkg.contains("facebook") -> SRC_FACEBOOK
        pkg.contains("twitter") || pkg == "com.twitter.android" -> SRC_TWITTER
        pkg.contains("tencent.mm") -> SRC_WECHAT
        pkg.contains("tencent.mobileqq") -> SRC_QQ
        pkg.contains("jp.naver.line") -> SRC_LINE
        pkg.contains("kakao") -> SRC_KAKAO
        pkg.contains("weibo") -> SRC_WEIBO
        else -> SRC_MESSAGE
    }

    // ---------- Report parsing ----------

    sealed class Report {
        data class Battery(val percent: Int, val charging: Boolean, val full: Boolean = false, val state: Int = 0) : Report()
        data class HeartRate(val bpm: Int?) : Report()       // null = not worn / no reading
        data class StepsTotal(val steps: Int) : Report()
        data class StepsSample(val time: Calendar, val steps: Int) : Report()
        data class HrSample(val time: Calendar, val bpm: Int) : Report()
        data class Spo2(val value: Int) : Report()
        /** History samples seen from the HK9 (51 12 SpO2, 51 14 blood pressure, 51 0B unknown metric). */
        data class Spo2Sample(val time: Calendar, val value: Int) : Report()
        data class BpSample(val time: Calendar, val sys: Int, val dia: Int) : Report()
        data class OtherSample(val time: Calendar, val code: Int, val a: Int, val b: Int) : Report()
        data class FindPhone(val start: Boolean) : Report()
        data class Firmware(val version: String) : Report()
        /** 0x92 device info with feature bits (layout from milcorix/wearfit-pro-ble). */
        data class DeviceInfo(
            val version: String, val model: Int, val healthPack: Int, val bits15: Int, val bits17: Int
        ) : Report() {
            /** health pack: 0 BP+SpO2, 10 BP, 11 cont. HR, 12 ECG, 14 all, 15 cont. HR+SpO2, 16 SpO2 */
            val spo2: Boolean get() = healthPack in setOf(0, 14, 15, 16)
            val bloodPressure: Boolean get() = healthPack in setOf(0, 10, 14)
            val weather: Boolean get() = bits17 and 0x40 != 0
            val sedentary: Boolean get() = bits17 and 0x04 != 0
            val extendedMessages: Boolean get() = bits17 and 0x20 != 0
            val instagram: Boolean get() = bits17 and 0x02 != 0
            val hrWarning: Boolean get() = bits15 and 0x10 != 0
            fun summary(): String = buildList {
                add("fw $version, model $model")
                if (spo2) add("SpO2")
                if (bloodPressure) add("blood pressure")
                if (sedentary) add("move reminder")
                if (weather) add("weather")
                if (extendedMessages) add("extended messages")
                if (hrWarning) add("HR warning")
            }.joinToString(", ")
        }
        data class HealthSample(val time: Calendar, val steps: Int, val bpm: Int?, val spo2: Int?, val sys: Int?, val dia: Int?) : Report()
        data class ConnectAccepted(val code: Int) : Report()
        /** 0 = play/pause, 1 = previous, 2 = next (fbiego/dt78; codes 0x99 / 0x9D) */
        data class Music(val action: Int, val variant: Int) : Report()
        /** Music volume 0–100 set on the watch (chronos-esp32: 99 80 A0 level). */
        data class Volume(val level: Int) : Report()
        data class Camera(val on: Boolean) : Report()
        /** The watch asks to change between the front and back camera. */
        object CameraFlip : Report()
        data class BloodPressure(val sys: Int, val dia: Int) : Report()
        /** One sleep stage: type 1 = light, 2 = deep (as the DT78 app reads it); other values = awake. */
        data class SleepSegment(val time: Calendar, val type: Int, val minutes: Int) : Report()
        object Heartbeat : Report()
        data class Screen(val width: Int, val height: Int) : Report()
        data class Unknown(val code: Int, val raw: ByteArray) : Report()
    }

    /** Total frame length from the header (bytes 1-2 are a big-endian length). */
    fun frameLength(v: ByteArray): Int =
        if (v.size < 3) Int.MAX_VALUE else (((v[1].toInt() and 0xff) shl 8) or (v[2].toInt() and 0xff)) + 3

    fun isFrameStart(b: Byte): Boolean { val x = b.toInt() and 0xff; return x == 0xAB || x == 0xEA }

    private fun u(b: Byte) = b.toInt() and 0xff

    fun parse(v: ByteArray): Report? {
        if (v.size < 6 || !isFrameStart(v[0])) return null
        val a = v.copyOfRange(6, v.size)
        fun arg(i: Int) = if (i < a.size) u(a[i]) else 0
        fun opt(i: Int) = if (i < a.size && u(a[i]) != 0) u(a[i]) else null
        val c1 = u(v[4])
        val c2 = u(v[5])
        if (u(v[0]) == 0xEA) {
            return when {
                c1 == 0x0B && c2 == 0x02 -> Report.Heartbeat
                // Camera messages of newer WearFit watches (VeriBotOfficial/Plum-Watch research notes).
                c1 == 0x15 && (c2 == 0x02 || c2 == 0x01 && arg(0) == 2) -> Report.CameraFlip
                c1 == 0x15 && c2 == 0x01 && arg(0) == 1 -> Report.Camera(true)
                // reply payload e.g. 01 01 70 01 C0 01 -> 368 x 448 (little-endian u16)
                // reply ends with width, height as little-endian u16: HK9 sends 01 9A 01 EE 01 -> 410 x 494
                c1 == 0x14 && c2 == 0x01 && a.size >= 4 -> {
                    val n = a.size
                    Report.Screen(arg(n - 4) or (arg(n - 3) shl 8), arg(n - 2) or (arg(n - 1) shl 8))
                }
                else -> Report.Unknown((c1 shl 8) or c2, v)
            }
        }
        return when (c1) {
            // WearFit Pro uses 0x91 as a time-sync acknowledgement; only treat it as battery when it looks like one.
            RPT_BATTERY -> if (a.size >= 2 && arg(1) in 1..100) Report.Battery(arg(1), arg(0) == 1 || arg(0) == 2, full = arg(0) == 2, state = arg(0))
                           else Report.Unknown(c1 shl 8 or c2, v)
            RPT_HEART_RATE -> {
                val bpm = arg(0)
                Report.HeartRate(if (bpm == HR_NOT_WORN || bpm == HR_NO_READING) null else bpm)
            }
            RPT_FIND_PHONE -> Report.FindPhone(arg(0) == 1)
            // Device info: version = d[6] + d[7]/100, model code = d[9]*256 + d[10]
            RPT_SOFTWARE -> if (a.size >= 12) Report.DeviceInfo(
                "%d.%02d".format(arg(0), arg(1)), arg(3) * 256 + arg(4), arg(10), arg(9), arg(11)
            ) else Report.Firmware(
                "%d.%02d".format(arg(0), arg(1)) + if (a.size > 4) " (model ${arg(3) * 256 + arg(4)})" else ""
            )
            0xE0 -> Report.ConnectAccepted(arg(0))
            0x99, 0x9D -> if (c1 == 0x99 && arg(0) == 0xA0 && a.size >= 2) Report.Volume(arg(1).coerceAtMost(100)) else Report.Music(arg(0), c1)
            CMD_CAMERA_MODE -> Report.Camera(arg(0) == 1)
            else -> when ((c1 shl 8) or c2) {
                RPT_FITNESS -> Report.StepsTotal(arg(1) * 256 + arg(2))
                // WearFit Pro health frame: year, month, day, hour, counters..., then HR, SpO2, BP at args 10..13
                RPT_STEPS_SAMPLE -> if (a.size >= 14) Report.HealthSample(
                    cal(arg(0) + 2000, arg(1), arg(2), arg(3), 0), arg(5) * 256 + arg(6),
                    opt(10), opt(11), opt(12), opt(13)
                ) else Report.StepsSample(
                    cal(arg(0) + 2000, arg(1), arg(2), arg(3), 0), arg(5) * 256 + arg(6)
                )
                RPT_HR_SAMPLE -> Report.HrSample(cal(arg(0) + 2000, arg(1), arg(2), arg(3), arg(4)), arg(5))
                0x5112 -> Report.Spo2Sample(cal(arg(0) + 2000, arg(1), arg(2), arg(3), arg(4)), arg(5))
                0x5114 -> Report.BpSample(cal(arg(0) + 2000, arg(1), arg(2), arg(3), arg(4)), arg(5), arg(6))
                0x510B -> Report.OtherSample(cal(arg(0) + 2000, arg(1), arg(2), arg(3), arg(4)), 0x510B, arg(5), arg(6))
                RPT_SPO2_SINGLE, RPT_SPO2_REALTIME -> Report.Spo2(arg(0))
                0x3109, 0x310A -> {
                    val bpm = arg(0)
                    Report.HeartRate(if (bpm == HR_NOT_WORN || bpm == HR_NO_READING) null else bpm)
                }
                0x3121, 0x3122 -> Report.BloodPressure(arg(0), arg(1))
                RPT_SLEEP -> if (a.size >= 8) Report.SleepSegment(
                    cal(arg(0) + 2000, arg(1), arg(2), arg(3), arg(4)), arg(5), arg(6) * 256 + arg(7)
                ) else Report.Unknown((c1 shl 8) or c2, v)
                else -> Report.Unknown((c1 shl 8) or c2, v)
            }
        }
    }

    private fun cal(y: Int, mo: Int, d: Int, h: Int, mi: Int): Calendar =
        Calendar.getInstance().apply {
            clear()
            set(y, (mo - 1).coerceAtLeast(0), d.coerceAtLeast(1), h, mi, 0)
        }

    fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }

    fun parseHex(s: String): ByteArray? = try {
        val clean = s.replace(Regex("[^0-9A-Fa-f]"), "")
        if (clean.isEmpty() || clean.length % 2 != 0) null
        else ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    } catch (e: Exception) { null }
}
