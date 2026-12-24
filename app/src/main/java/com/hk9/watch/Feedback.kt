package com.hk9.watch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * Sends a log or a request to the app's GitHub page as a new issue, where Claude reads it.
 * The page opens in the browser with everything filled in; you just tap "Create" (or edit first).
 * The repository is public, so personal details are removed from the log first.
 */
object Feedback {
    private const val NEW_ISSUE = "https://github.com/YamiSaber/hk9-watch-app/issues/new"

    /**
     * Makes a log safe to post publicly. Removed: notification and call frames (message text,
     * caller names), contacts sent to the watch, the weather city frame, raw continuation chunks that may carry the rest of
     * a long message, and any line quoting a notification. Masked: Bluetooth addresses, phone
     * numbers and e-mail addresses.
     */
    fun clean(lines: List<String>): List<String> {
        val mac = Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")
        val notifFrame = Regex("TX(\\(raw\\))? AB [0-9A-F]{2} [0-9A-F]{2} FF 72")
        val contactFrame = Regex("TX(\\(raw\\))? AB [0-9A-F]{2} [0-9A-F]{2} FF A[23]")   // names and phone numbers
        val cityFrame = Regex("TX(\\(raw\\))? EA [0-9A-F]{2} [0-9A-F]{2} FF 7E 01")
        // A raw write that doesn't start a frame is the tail of a long one (possibly a message).
        val tailChunk = Regex("TX\\(raw\\) (?!AB |EA )[0-9A-F]{2}")
        val phone = Regex("\\+?\\d[\\d \\-]{7,}\\d")
        val email = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")
        return lines.filterNot {
            notifFrame.containsMatchIn(it) || contactFrame.containsMatchIn(it) || cityFrame.containsMatchIn(it) || tailChunk.containsMatchIn(it) ||
                it.contains("Notification:", ignoreCase = true) || it.contains("Incoming call", ignoreCase = true)
        }.map { line ->
            var l = mac.replace(line, "XX:XX:XX:XX:XX:XX")
            // Hex dumps look like numbers; only mask outside them.
            if (!l.contains(" TX ") && !l.contains(" RX ") && !l.contains("TX(raw)")) {
                l = phone.replace(l, "[number]")
                l = email.replace(l, "[email]")
            }
            l
        }
    }

    private fun deviceInfo(ctx: Context, st: UiState) = listOf(
        "App: ${BuildConfigInfo.version(ctx)}",
        "Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        "Watch: ${st.deviceName ?: "?"} · firmware ${st.firmware ?: "?"} · ${st.conn}",
        "Features: ${st.features ?: "?"}",
        "Watch type: ${st.family ?: "?"} · screen ${st.screen ?: "?"}",
    ).joinToString("\n")

    /** kind: "log" (what just happened), "problem" or "idea". [result] = a table-test result, sent instead of a long log. */
    fun open(ctx: Context, kind: String, note: String = "", result: String = "") {
        val st = WatchState.ui.value
        val title = when (kind) {
            "log" -> "Log: " + note.ifBlank { "what just happened" }
            "idea" -> "Idea: " + note.ifBlank { "new feature" }
            else -> "Problem: " + note.ifBlank { "something is wrong" }
        }.take(90)
        val log = clean(WatchState.logs.value.take(120)).joinToString("\n")
        val body = buildString {
            when (kind) {
                "idea" -> append("**What would you like the app to do?**\n\n${note}\n\n")
                "problem" -> append("**What went wrong?**\n\n${note}\n\n")
                else -> append("**What were you doing?** ${note}\n\n")
            }
            if (result.isNotBlank()) append("```\n${result.take(3000)}\n```\n\n")
            append("_This page is public. Message texts, caller names, phone numbers, e-mails, Bluetooth addresses and your city were removed from the log._\n\n")
            append("<details><summary>Device</summary>\n\n```\n${deviceInfo(ctx, st)}\n```\n</details>\n\n")
            if (kind != "idea") append("<details><summary>Log (newest first)</summary>\n\n```\n${log.take(if (result.isBlank()) 5500 else 1200)}\n```\n</details>\n")
        }
        val uri = Uri.parse(NEW_ISSUE).buildUpon()
            .appendQueryParameter("title", title)
            .appendQueryParameter("body", body)
            .build()
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}
