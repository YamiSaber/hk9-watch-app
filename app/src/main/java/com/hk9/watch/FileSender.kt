package com.hk9.watch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The Bluetooth side of a file transfer. [WatchService] is the real one; tests use a pretend watch. */
interface FileLink {
    /** Biggest single write. */
    val maxWrite: Int
    suspend fun command(bytes: ByteArray)
    suspend fun file(bytes: ByteArray)
    /** Next message on the file channel. */
    suspend fun answer(): ByteArray
}

/** Sends a checked [WatchFile] and waits for the watch to confirm every step. */
class FileSender(private val link: FileLink, private val progress: (Float) -> Unit) {

    class Failed(message: String) : Exception(message)

    suspend fun send(f: WatchFile) = when (f) {
        is WatchFile.Face -> face(f.data)
        is WatchFile.Pack -> pack(f)
    }

    /** Next answer that [match] accepts, or a clear failure when the watch stays quiet. */
    private suspend fun answer(what: String, match: (ByteArray) -> Boolean): ByteArray = try {
        withTimeout(12_000) {
            var a = link.answer()
            while (!match(a)) a = link.answer()
            a
        }
    } catch (_: TimeoutCancellationException) { throw Failed("The watch stopped answering ($what).") }

    // ---------- WF face over the file channel (steps from andrewr8712/hk11-custom-watchfaces) ----------

    private suspend fun face(data: ByteArray) {
        if (link.maxWrite < 241) throw Failed("The Bluetooth link is too slow for files. Disconnect, connect and try again.")
        link.command(Protocol.fastTransfer(true))
        try {
            delay(150)
            link.command(Protocol.faceState(0))
            try {
                link.file(faceHeader("hk9face.bin", data))
                if (answer("start") { it.size >= 4 && it[0] == B0 }[3].toInt() != 0) throw Failed("The watch refused this face.")
                val blocks = (data.size + BLOCK - 1) / BLOCK
                var complete = false
                for (b in 0 until blocks) {
                    for (packet in faceBlock(b, data.copyOfRange(b * BLOCK, minOf(data.size, (b + 1) * BLOCK)))) link.file(packet)
                    val a = answer("part ${b + 1} of $blocks") { it.size >= 4 && it[0] == B1 }
                    val index = ((a[1].toInt() and 0xff) shl 8) or (a[2].toInt() and 0xff)
                    complete = index == 0xffff && a[3].toInt() == 3
                    if (complete && b == blocks - 1) break
                    if (index != b || a[3].toInt() != 0) throw Failed("The watch rejected part ${b + 1} of $blocks.")
                    progress((b + 1f) / blocks)
                }
                if (!complete) answer("finish") { it.size >= 4 && it[0] == B1 && it[1] == FF && it[2] == FF && it[3].toInt() == 3 }
            } catch (e: Exception) {
                // Tell the watch to drop what it has, also when the user cancelled.
                withContext(NonCancellable) { runCatching { link.command(Protocol.faceState(2)) } }
                throw e
            }
            withContext(NonCancellable) { delay(35); link.command(Protocol.faceState(1)); delay(110) }
            progress(1f)
        } finally {
            withContext(NonCancellable) { runCatching { link.command(Protocol.fastTransfer(false)) } }
        }
    }

    // ---------- SiFli package (message layout from the VeriBotOfficial/Plum-Watch research notes) ----------

    private suspend fun pack(p: WatchFile.Pack) {
        val files = p.files.map { it.path to if (p.app) padded(it.data) else it.data }
        val total = files.sumOf { it.second.size }
        try {
            val start = ask(0, le(7) { putShort(if (p.app) 5 else 0); put(2); putInt(total) }, "start")
            val slice = if (start.size >= 6) u16(start, 4).coerceIn(4, 10 * 1024) else 10 * 1024
            var sent = 0
            for ((path, data) in files) {
                val name = path.toByteArray(Charsets.UTF_8)
                ask(2, le(6 + name.size) { putInt(data.size); putShort(name.size.toShort()); put(name) }, path.substringAfterLast('/'))
                var part = 1
                for (at in data.indices step slice) {
                    val n = minOf(slice, data.size - at)
                    ask(4, le(4 + n) { putInt(part++); put(data, at, n) }, path.substringAfterLast('/'))
                    sent += n
                    progress(sent.toFloat() / total)
                }
                ask(6, ByteArray(0), path.substringAfterLast('/'))
            }
            ask(8, ByteArray(0), "finish")
        } catch (e: Exception) {
            withContext(NonCancellable) { runCatching { message(12, byteArrayOf(1)) } }
            throw e
        }
    }

    private val joiner = SifliJoiner()

    private suspend fun message(id: Int, payload: ByteArray) {
        for (f in sifliFrames(id, payload, minOf(link.maxWrite, 512))) link.file(f)
    }

    /** Send request [id] and wait for its answer, which is always the next number. */
    private suspend fun ask(id: Int, payload: ByteArray, what: String): ByteArray {
        message(id, payload)
        var got: ByteArray? = null
        answer(what) { frame ->
            val m = joiner.add(frame)
            if (m != null && m.size >= 2 && u16(m, 0) == 12) throw Failed("The watch stopped the transfer.")
            if (m != null && m.size >= 4 && u16(m, 0) == id + 1) got = m
            got != null
        }
        val status = u16(got!!, 2)
        if (status != 0) throw Failed(when (status) {
            37 -> "The watch is out of space. Delete a face or app on the watch first."
            20, 22, 23, 29 -> "The watch doesn't accept this kind of file (code $status)."
            else -> "The watch refused at $what (code $status)."
        })
        return got!!
    }

    companion object {
        private const val B0 = 0xb0.toByte()
        private const val B1 = 0xb1.toByte()
        private const val FF = 0xff.toByte()
        private const val BLOCK = 4096
        private const val CHUNK = 232
        private const val SIFLI_FACE_CATEGORY: Byte = 4

        private fun le(size: Int, fill: ByteBuffer.() -> Unit): ByteArray = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()
        private fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8)

        /** CRC-16/MODBUS. */
        fun crc16(d: ByteArray): Int {
            var c = 0xffff
            for (b in d) { c = c xor (b.toInt() and 0xff); repeat(8) { c = if (c and 1 != 0) (c shr 1) xor 0xa001 else c shr 1 } }
            return c
        }

        fun faceHeader(name: String, data: ByteArray): ByteArray {
            val n = name.toByteArray(Charsets.US_ASCII); val type = "watchface".toByteArray(Charsets.US_ASCII)
            val body = ByteBuffer.allocate(2 + n.size + 1 + type.size + 6)
                .put(0).put(n.size.toByte()).put(n).put(type.size.toByte()).put(type).putInt(data.size).putShort(crc16(data).toShort()).array()
            return ByteBuffer.allocate(9 + body.size).put(0xa0.toByte()).putInt(0).putShort(body.size.toShort()).putShort(crc16(body).toShort()).put(body).array()
        }

        fun faceBlock(index: Int, block: ByteArray): List<ByteArray> = block.indices.step(CHUNK).mapIndexed { i, at ->
            val n = minOf(CHUNK, block.size - at)
            val b = ByteBuffer.allocate((if (i == 0) 9 else 5) + n).put(0xa1.toByte()).putShort(index.toShort()).putShort(i.toShort())
            if (i == 0) b.putShort(block.size.toShort()).putShort(crc16(block).toShort())
            b.put(block, at, n).array()
        }

        /** App files are filled up with spaces to a multiple of 4 and end with a CRC-32/MPEG-2 over that. */
        fun padded(d: ByteArray): ByteArray {
            val full = d.copyOf((d.size + 3) / 4 * 4).also { it.fill(0x20, d.size) }
            return le(full.size + 4) { put(full); putInt(crc32(full, full.size)) }
        }

        /** CRC-32/MPEG-2 of the first [size] bytes. */
        fun crc32(d: ByteArray, size: Int): Int {
            var c = -1
            for (i in 0 until size) { c = c xor (d[i].toInt() shl 24); repeat(8) { c = if (c < 0) (c shl 1) xor 0x04C11DB7 else c shl 1 } }
            return c
        }

        /** One message = number, length, content; cut into writes that start with category and position. */
        fun sifliFrames(id: Int, payload: ByteArray, maxWrite: Int): List<ByteArray> {
            val m = le(4 + payload.size) { putShort(id.toShort()); putShort(payload.size.toShort()); put(payload) }
            val room = maxWrite - 4
            return m.indices.step(room).map { at ->
                val n = minOf(room, m.size - at)
                val flag = if (m.size <= room) 0 else if (at == 0) 1 else if (at + n == m.size) 3 else 2
                le((if (at == 0) 4 else 2) + n) {
                    put(SIFLI_FACE_CATEGORY); put(flag.toByte())
                    if (at == 0) putShort(m.size.toShort())
                    put(m, at, n)
                }
            }
        }
    }

    /** Puts the watch's answers back together. */
    class SifliJoiner {
        private var parts = ByteArray(0)
        private var length = 0
        fun add(f: ByteArray): ByteArray? {
            if (f.size < 4 && !(f.size >= 2 && f[1].toInt() in 2..3) || f[0] != SIFLI_FACE_CATEGORY) return null
            when (f[1].toInt()) {
                0, 1 -> { length = u16(f, 2); parts = f.copyOfRange(4, f.size) }
                2, 3 -> parts += f.copyOfRange(2, f.size)
                else -> return null
            }
            return if ((f[1].toInt() == 0 || f[1].toInt() == 3) && length > 0 && parts.size >= length) parts.copyOf(length) else null
        }
    }
}
