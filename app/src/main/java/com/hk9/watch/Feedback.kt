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

    /** Removes notification/call text and Bluetooth addresses from log lines. */
    fun clean(lines: List<String>): List<String> {
        val mac = Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")
        val notifFrame = Regex("TX(\\(raw\\))? AB [0-9A-F]{2} [0-9A-F]{2} FF 72")
        return lines.filterNot { notifFrame.containsMatchIn(it) }
            .map { mac.replace(it, "XX:XX:XX:XX:XX:XX") }
    }

    private fun deviceInfo(ctx: Context, st: UiState) = listOf(
        "App: ${BuildConfigInfo.version(ctx)}",
        "Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        "Watch: ${st.deviceName ?: "?"} · firmware ${st.firmware ?: "?"} · ${st.conn}",
        "Features: ${st.features ?: "?"}",
    ).joinToString("\n")

    /** kind: "log" (what just happened), "problem" or "idea". */
    fun open(ctx: Context, kind: String, note: String = "") {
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
            append("<details><summary>Device</summary>\n\n```\n${deviceInfo(ctx, st)}\n```\n</details>\n\n")
            if (kind != "idea") append("<details><summary>Log (newest first)</summary>\n\n```\n${log.take(5500)}\n```\n</details>\n")
        }
        val uri = Uri.parse(NEW_ISSUE).buildUpon()
            .appendQueryParameter("title", title)
            .appendQueryParameter("body", body)
            .build()
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}
