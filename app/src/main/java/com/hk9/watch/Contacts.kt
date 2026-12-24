package com.hk9.watch

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Someone to call from the watch. [number] has only digits, with an optional + in front. */
data class WatchContact(val name: String, val number: String) {
    companion object {
        const val MAX = 8

        /** Makes a number the watch can dial, or null when it can't (such as codes with * or #). Arabic digits work too. */
        fun number(raw: String): String? {
            if (raw.any { it == '*' || it == '#' || it == ',' || it == ';' }) return null
            val digits = raw.mapNotNull { it.digitToIntOrNull() }.joinToString("")
            if (digits.length !in 2..20) return null
            return if (raw.trim().startsWith("+")) "+$digits" else digits
        }

        // One line per contact: number, tab, name.
        fun save(list: List<WatchContact>) = list.joinToString("\n") { "${it.number}\t${it.name.replace(Regex("[\\n\\t]"), " ")}" }
        fun load(s: String) = s.split('\n').mapNotNull { l ->
            l.split('\t', limit = 2).takeIf { it.size == 2 && it[0].isNotEmpty() }?.let { WatchContact(it[1], it[0]) }
        }
    }
}

/** The phone's own contact picker, straight to one phone number. */
private class PickNumber : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit) = android.content.Intent(android.content.Intent.ACTION_PICK, Phone.CONTENT_URI)
    override fun parseResult(resultCode: Int, intent: android.content.Intent?) = intent?.data.takeIf { resultCode == android.app.Activity.RESULT_OK }
}

/** Device → Contacts. */
@Composable
fun ContactsPage(prefs: Prefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val st by WatchState.ui.collectAsStateWithLifecycle()
    var list by remember { mutableStateOf(WatchContact.load(prefs.watchContacts)) }
    var sos by remember { mutableIntStateOf(prefs.sosContact) }
    var note by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    fun keep(new: List<WatchContact>, newSos: Int) {
        list = new; sos = newSos.coerceIn(0, (new.size - 1).coerceAtLeast(0)); note = null
        prefs.watchContacts = WatchContact.save(new); prefs.sosContact = sos
    }
    val pick = rememberLauncherForActivityResult(PickNumber()) { uri ->
        if (uri != null) try {
            ctx.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val number = WatchContact.number(c.getString(1).orEmpty())
                    if (number == null) note = "The watch can't dial this number."
                    else if (list.any { it.number == number }) note = "This number is already in the list."
                    else keep(list + WatchContact(c.getString(0) ?: number, number), sos)
                }
            }
        } catch (e: Exception) { note = "The contact couldn't be read." }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTitle("Contacts on the watch", onBack)
        Section {
            Hint("Pick up to ${WatchContact.MAX} people, then send them to the watch. The marked one is the watch's SOS contact.")
            list.forEachIndexed { i, c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = i == sos, onClick = { keep(list, i) })
                    Column(Modifier.weight(1f)) { Text(c.name, fontWeight = FontWeight.Medium); Hint(c.number + if (i == sos) " · SOS" else "") }
                    IconButton(onClick = { keep(list.filterIndexed { k, _ -> k != i }, if (i < sos) sos - 1 else if (i == sos) 0 else sos) }) {
                        Icon(Icons.Filled.Close, "Remove ${c.name}")
                    }
                }
            }
            OutlinedButton(onClick = { try { pick.launch(Unit) } catch (e: Exception) { note = "No contacts app found." } },
                Modifier.fillMaxWidth(), enabled = list.size < WatchContact.MAX) { Text("Add from phone") }
            Button(onClick = { confirm = true }, Modifier.fillMaxWidth(), enabled = list.isNotEmpty() && st.conn == Conn.CONNECTED) { Text("Send to watch") }
            note?.let { Hint(it, Warn) }
            Hint("New and not tried on the HK9 yet. To call from the watch, it must also be paired for calls: Device → Calls & audio.")
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Replace the watch's contacts?") },
        text = { Text("The contacts saved on the watch now may be replaced by these ${list.size}. The app can't read them first, so it can't put them back. Your phone's contacts don't change.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            note = if (svc()?.sendContacts(list, sos) == true) "Sent. Check the contacts on the watch." else "Watch not connected."
        }) { Text("Send") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}
