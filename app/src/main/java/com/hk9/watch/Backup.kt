package com.hk9.watch

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.Reader
import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One backup file with all readings, sleep and settings, saved where the user chooses. Restoring adds
 * what is missing on this phone; it never removes or replaces a saved reading.
 */
object Backup {
    private const val FORMAT = 1

    class Content(
        val created: Long, val samples: List<Sample>, val sleep: List<SleepSeg>,
        /** Times of table tests ("start-end;..."): those readings stay out of the charts. */
        val tableWindows: String, val settings: Map<String, Any>,
    )

    /** The message is shown to the user. */
    class Unreadable(message: String) : IOException(message)

    fun write(out: Writer, c: Content) {
        val w = JsonWriter(out)
        w.beginObject()
        w.name("app").value("hk9-watch").name("format").value(FORMAT).name("created").value(c.created)
        w.name("tableWindows").value(c.tableWindows)
        w.name("settings").beginObject()
        for ((k, v) in c.settings) {
            w.name(k)
            when (v) {
                is Boolean -> w.value(v)
                is Int -> w.value(v)
                // Kept apart from whole numbers, so they come back as the same type.
                is Float -> w.beginObject().name("float").value(v.toDouble()).endObject()
                is Set<*> -> { w.beginArray(); v.forEach { w.value(it.toString()) }; w.endArray() }
                else -> w.value(v.toString())
            }
        }
        w.endObject()
        w.name("sleep"); HealthJson.writeSleep(w, c.sleep)
        w.name("readings"); HealthJson.writeSamples(w, c.samples)
        w.endObject()
        w.flush()
    }

    /** Reads a whole backup, or throws [Unreadable]. Nothing is changed on the phone here. */
    fun read(input: Reader): Content {
        var app: String? = null; var format = 0; var created = 0L; var windows = ""
        val settings = HashMap<String, Any>()
        val sleep = ArrayList<SleepSeg>(); val samples = ArrayList<Sample>()
        var hasReadings = false
        try {
            val r = JsonReader(input)
            r.beginObject()
            while (r.hasNext()) when (r.nextName()) {
                "app" -> app = r.nextString()
                "format" -> {
                    format = r.nextInt()
                    if (format > FORMAT) throw Unreadable("This backup was made by a newer version of the app. Update the app first.")
                }
                "created" -> created = r.nextLong()
                "tableWindows" -> windows = r.nextString()
                "settings" -> readSettings(r, settings)
                "sleep" -> HealthJson.readSleep(r, sleep)
                "readings" -> { HealthJson.readSamples(r, samples); hasReadings = true }
                else -> r.skipValue()
            }
            r.endObject()
            HealthJson.end(r)
        } catch (e: Unreadable) {
            throw e
        } catch (e: Exception) {
            throw Unreadable(if (app == "hk9-watch") "This backup is damaged or incomplete. Nothing was changed."
                else "This isn't an HK9 Watch backup. Nothing was changed.")
        }
        if (app != "hk9-watch" || format < 1 || !hasReadings) throw Unreadable("This isn't an HK9 Watch backup. Nothing was changed.")
        return Content(created, samples, sleep, windows, settings)
    }

    private fun readSettings(r: JsonReader, into: MutableMap<String, Any>) {
        r.beginObject()
        while (r.hasNext()) {
            val key = r.nextName()
            when (r.peek()) {
                JsonToken.BOOLEAN -> into[key] = r.nextBoolean()
                JsonToken.NUMBER -> into[key] = r.nextInt()
                JsonToken.STRING -> into[key] = r.nextString()
                JsonToken.BEGIN_ARRAY -> {
                    val set = HashSet<String>()
                    r.beginArray(); while (r.hasNext()) set.add(r.nextString()); r.endArray()
                    into[key] = set
                }
                JsonToken.BEGIN_OBJECT -> {
                    r.beginObject()
                    while (r.hasNext()) if (r.nextName() == "float") into[key] = r.nextDouble().toFloat() else r.skipValue()
                    r.endObject()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
    }

    // ---------- used by the Settings page ----------

    data class State(val busy: Boolean = false, val note: String? = null, val good: Boolean = true, val found: Content? = null)
    val state = MutableStateFlow(State())
    // Not tied to the page, so leaving Settings doesn't stop a backup halfway.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun fileName() = "hk9-backup-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.json"

    fun save(ctx: Context, uri: Uri) {
        if (state.value.busy) return
        state.value = State(busy = true, note = "Saving…")
        val app = ctx.applicationContext
        scope.launch {
            state.value = try {
                val prefs = Prefs(app)
                val st = WatchState.ui.value
                val c = Content(System.currentTimeMillis(), st.history, st.sleep, prefs.tableWindows, prefs.exportSettings())
                withContext(Dispatchers.IO) {
                    (app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no file")).bufferedWriter().use { write(it, c) }
                    // Read it back, so "saved" really means it can be restored.
                    val back = open(app, uri)
                    if (back.samples != c.samples || back.sleep != c.sleep) throw IOException("file differs")
                }
                prefs.lastBackup = c.created
                WatchState.log("Backup saved and checked: ${c.samples.size} readings, ${c.sleep.size} sleep stages")
                State(note = "Backup saved and checked: ${count(c)}.")
            } catch (e: Exception) {
                WatchState.log("Backup failed: ${e.javaClass.simpleName}")
                State(note = "The backup couldn't be saved. Try another folder. Your data on this phone is unchanged.", good = false)
            }
        }
    }

    /** Reads the chosen file and shows what is in it; [restore] then does the work. */
    fun look(ctx: Context, uri: Uri) {
        if (state.value.busy) return
        state.value = State(busy = true, note = "Reading the backup…")
        val app = ctx.applicationContext
        scope.launch {
            state.value = try {
                State(found = withContext(Dispatchers.IO) { open(app, uri) })
            } catch (e: Unreadable) { State(note = e.message, good = false) }
            catch (e: Exception) { State(note = "The file couldn't be opened. Nothing was changed.", good = false) }
        }
    }

    private fun open(ctx: Context, uri: Uri): Content =
        (ctx.contentResolver.openInputStream(uri) ?: throw IOException("no file")).bufferedReader().use { read(it) }

    fun cancel() = state.update { State() }

    fun restore(ctx: Context, c: Content, withSettings: Boolean, onDone: () -> Unit) {
        if (state.value.busy) return
        state.value = State(busy = true, note = "Restoring…")
        val app = ctx.applicationContext
        scope.launch {
            val prefs = Prefs(app)
            // Table-test times go with the readings, or the test readings would show up in the charts.
            val windows = (WatchState.parseWindows(prefs.tableWindows) + WatchState.parseWindows(c.tableWindows)).distinct()
            prefs.tableWindows = windows.joinToString(";") { "${it.first}-${it.last}" }
            WatchState.tableWindows = (WatchState.tableWindows + windows).distinct()
            val (readings, stages) = withContext(Dispatchers.Default) { WatchState.restore(c.samples, c.sleep) }
            if (withSettings) {
                prefs.importSettings(c.settings)
                ThemeState.mode = prefs.themeMode
                ThemeState.accent = prefs.accent
                WatchState.hideSuspicious = prefs.hideSuspicious
                svc()?.takeIf { WatchState.ui.value.conn == Conn.CONNECTED }?.syncAll()
            }
            WatchState.log("Backup restored: $readings new readings, $stages new sleep stages")
            state.value = State(note = (if (readings + stages == 0) "Everything in this backup was already on this phone"
                else "Restored: %,d readings and %,d sleep stages added".format(readings, stages)) +
                (if (withSettings) ", settings taken over." else "."))
            onDone()
        }
    }

    /** "1,234 readings and 45 nights, 12 Oct 2026 to 24 Dec 2026" */
    fun count(c: Content): String {
        val day = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
        val span = WatchState.since(c.samples)?.let { ", ${day.format(Date(it))} to ${day.format(Date(c.samples.first().timeMillis))}" } ?: ""
        return "%,d readings and %,d nights".format(c.samples.size, WatchState.nights(c.sleep).size) + span
    }
}

/** Settings → Data: back up and restore. */
@Composable
fun BackupControls(prefs: Prefs, hasData: Boolean) {
    val ctx = LocalContext.current
    val b by Backup.state.collectAsStateWithLifecycle()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) Backup.save(ctx, uri)
    }
    // Some file apps don't know .json, so every file can be picked; the app checks what is inside.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) Backup.look(ctx, uri)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { save.launch(Backup.fileName()) }, Modifier.weight(1f), enabled = hasData && !b.busy) { Text("Back up") }
            OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, Modifier.weight(1f), enabled = !b.busy) { Text("Restore") }
        }
        b.note?.let { Hint(it, if (b.good) Good else Warn) }
        Hint((if (prefs.lastBackup > 0) "Last backup ${ago(prefs.lastBackup)}. " else "No backup yet. ") +
            "One file with all readings, sleep and settings. It isn't locked with a password, so keep it somewhere private.")
    }

    b.found?.let { c ->
        // On a new phone the settings are wanted; on one already in use they'd replace what's there.
        var withSettings by remember(c) { mutableStateOf(prefs.deviceAddress == null) }
        AlertDialog(
            onDismissRequest = { Backup.cancel() },
            title = { Text("Restore this backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("From ${SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(c.created))}: ${Backup.count(c)}.", fontSize = 14.sp)
                    Text("Missing readings are added. Nothing saved on this phone is removed.", fontSize = 14.sp)
                    Row(Modifier.clickable { withSettings = !withSettings }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = withSettings, onCheckedChange = { withSettings = it })
                        Text("Also replace my settings and alarms", fontSize = 14.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                Backup.restore(ctx, c, withSettings) { if (withSettings) (ctx as? MainActivity)?.recreate() }
            }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { Backup.cancel() }) { Text("Cancel") } }
        )
    }
}
