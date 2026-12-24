package com.hk9.watch

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.Reader
import java.io.Writer

/**
 * A saved file that can't be lost by a crash, a full disk or damage while writing: the new version is
 * written completely before it replaces the old one, and the version before it is kept as ".bak".
 */
class SafeFile(private val dir: File, private val name: String) {
    private val file = File(dir, name)
    private val bak = File(dir, "$name.bak")
    private val tmp = File(dir, "$name.new")

    /** Throws when the file couldn't be written; the old version is then still there. */
    fun write(block: (Writer) -> Unit) {
        FileOutputStream(tmp).use { out ->
            val w = out.bufferedWriter()
            block(w)
            w.flush()
            out.fd.sync()
        }
        if (file.exists() && !file.renameTo(bak)) throw IOException("Could not keep the old $name")
        if (!tmp.renameTo(file)) throw IOException("Could not replace $name")
    }

    /**
     * Reads the file with [block], which adds what it finds to its own list as it goes. If the file is
     * missing or damaged, the version before it is read as well, and the damaged file is put aside
     * instead of being overwritten. Returns a note when something went wrong.
     */
    fun read(block: (Reader) -> Unit): String? {
        var problem: String? = null
        if (file.exists()) {
            try { file.bufferedReader().use(block); return null } catch (e: Exception) {
                problem = "$name is damaged (${e.javaClass.simpleName})"
                file.renameTo(File(dir, "$name.damaged-${System.currentTimeMillis()}"))
            }
        } else if (!bak.exists()) return null
        try {
            if (bak.exists()) bak.bufferedReader().use(block)
        } catch (e: Exception) { problem = "$name and its older copy are damaged" }
        return problem ?: "$name was missing, its older copy was used"
    }

    /** Removes the older and damaged copies too (only when the user deletes their history). */
    fun deleteCopies() {
        dir.listFiles()?.forEach { if (it.name == bak.name || it.name.startsWith("$name.damaged-")) it.delete() }
    }
}

/** Readings and sleep as JSON. The app's own files and the backup files use the same form. */
object HealthJson {
    fun writeSamples(w: JsonWriter, list: List<Sample>) {
        w.beginArray()
        for (s in list) {
            w.beginObject().name("t").value(s.timeMillis)
            s.steps?.let { w.name("s").value(it) }
            s.bpm?.let { w.name("h").value(it) }
            s.spo2?.let { w.name("o").value(it) }
            s.bp?.let { w.name("b").value(it) }
            if (s.charger) w.name("c").value(1)
            w.endObject()
        }
        w.endArray()
    }

    fun readSamples(r: JsonReader, into: MutableList<Sample>) {
        r.beginArray()
        while (r.hasNext()) {
            var t: Long? = null; var steps: Int? = null; var bpm: Int? = null; var spo2: Int? = null
            var bp: String? = null; var charger = false
            r.beginObject()
            while (r.hasNext()) when (r.nextName()) {
                "t" -> t = r.nextLong()
                "s" -> steps = r.nextInt()
                "h" -> bpm = r.nextInt()
                "o" -> spo2 = r.nextInt()
                "b" -> bp = r.nextString()
                "c" -> charger = r.nextInt() == 1
                else -> r.skipValue()
            }
            r.endObject()
            into.add(Sample(t ?: throw IOException("Reading without a time"), steps, bpm, spo2, bp, charger))
        }
        r.endArray()
    }

    fun writeSleep(w: JsonWriter, list: List<SleepSeg>) {
        w.beginArray()
        for (s in list) w.beginObject().name("t").value(s.start).name("k").value(s.type).name("m").value(s.minutes).endObject()
        w.endArray()
    }

    fun readSleep(r: JsonReader, into: MutableList<SleepSeg>) {
        r.beginArray()
        while (r.hasNext()) {
            var t: Long? = null; var type: Int? = null; var minutes: Int? = null
            r.beginObject()
            while (r.hasNext()) when (r.nextName()) {
                "t" -> t = r.nextLong()
                "k" -> type = r.nextInt()
                "m" -> minutes = r.nextInt()
                else -> r.skipValue()
            }
            r.endObject()
            if (t == null || type == null || minutes == null) throw IOException("Incomplete sleep stage")
            into.add(SleepSeg(t, type, minutes))
        }
        r.endArray()
    }

    /** The document must end here; anything after it means the file is damaged. */
    fun end(r: JsonReader) { if (r.peek() != JsonToken.END_DOCUMENT) throw IOException("Unexpected extra data") }
}
