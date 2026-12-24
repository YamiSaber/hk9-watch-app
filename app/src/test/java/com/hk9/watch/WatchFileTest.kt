package com.hk9.watch

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WatchFileTest {
    private fun hex(b: ByteArray) = Protocol.hex(b)
    private fun noise(w: Int, h: Int, from: Int = 0) = WfFace.Picture(w, h, Random(1).let { r -> IntArray(w * h) { if (it / w < from) 0xFF102030.toInt() else r.nextInt() or (0xFF shl 24) } })

    private fun face(w: Int = 410, h: Int = 494): ByteArray {
        val strip = WfFace.Picture(50, 700, IntArray(50 * 700) { if (it % 7 < 3) 0x80FFFFFF.toInt() else 0 })
        val hand = WfFace.Picture(130, 22, IntArray(130 * 22) { if (it / 130 in 8..13) -1 else 0 })
        // Half plain, half noise: the case that doesn't fit the format's table without evening out the lines.
        return WfFace.build(w, h, listOf(WfFace.background(noise(w, h, h / 2)), WfFace.digits(strip, WfFace.HOUR, 130, 247),
            WfFace.digits(strip, WfFace.MINUTE, 280, 247), WfFace.hand(hand, WfFace.SECOND, 205, 247, 15, 11)))
    }

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, d) in files) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
    }.toByteArray()
    private fun image(w: Int, h: Int, size: Int = 100) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).putInt(2 or (w shl 10) or (h shl 21)).array()
    private fun read(b: ByteArray) = WatchFile.read("x", b.inputStream(), 410, 494)
    private fun refused(b: ByteArray) = assertThrows(WatchFile.Refused::class.java) { read(b) }.message!!

    private val dir = "dyn/dynamic_app/watchface/"
    private val good = arrayOf(dir + "installer/a.dsc" to ByteArray(92) { 1 }, dir + "installer/a.so" to ByteArray(3000) { 2 }, dir + "a/bg.bin" to image(410, 494, 30_000))

    @Test fun ownFacePassesTheCheck() {
        val d = face()
        assertTrue(read(d) is WatchFile.Face)
        // For the cross-check with the independent decoder.
        System.getProperty("java.io.tmpdir")?.let { File(it, "hk9-test-face.bin").writeBytes(d) }
        assertTrue("360 × 390" in refused(WfFace.build(360, 390, listOf(WfFace.background(noise(360, 390))))))
        refused(d.copyOf(d.size - 1)); refused("hello".toByteArray()); refused(ByteArray(0))
    }

    @Test fun packagesMayOnlyTouchFacesAndApps() {
        val p = read(zip(*good)) as WatchFile.Pack
        assertEquals(listOf("/${dir}a/bg.bin", "/${dir}installer/a.so", "/${dir}installer/a.dsc"), p.files.map { it.path })
        refused(zip(*good, "dyn/system.bin" to ByteArray(4)))
        refused(zip(*good, dir + "../../boot.bin" to ByteArray(4)))
        refused(zip(good[0], good[1])); refused(zip(good[0], good[2])); refused(zip())
        assertTrue("320 × 386" in refused(zip(good[0], good[1], dir + "a/bg.bin" to image(320, 386))))
        val app = read(zip("dyn/dynamic_app/qjs_app/JA_x/JA_x_main.js" to "1".toByteArray())) as WatchFile.Pack
        assertTrue(app.app)
        refused(zip(*good, "dyn/dynamic_app/qjs_app/JA_x/main.js" to ByteArray(4)))
    }

    /** A pretend watch that follows the documented steps and keeps what it received. */
    private class FaceWatch(val refuseBlock: Int = -1) : FileLink {
        override val maxWrite = 244
        val commands = ArrayList<String>(); val got = ByteArrayOutputStream(); val answers = Channel<ByteArray>(Channel.UNLIMITED)
        var total = 0; var fileCrc = 0; var block = ByteArrayOutputStream(); var length = 0; var crc = 0
        fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 255) shl 8) or (b[i + 1].toInt() and 255)
        override suspend fun command(bytes: ByteArray) { commands += Protocol.hex(bytes) }
        override suspend fun answer() = answers.receive()
        override suspend fun file(bytes: ByteArray) {
            assertTrue(bytes.size <= 241)
            if (bytes[0] == 0xa0.toByte()) {
                val body = bytes.copyOfRange(9, bytes.size)
                assertEquals(body.size, u16(bytes, 5)); assertEquals(FileSender.crc16(body), u16(bytes, 7))
                assertEquals("watchface", String(body, body.size - 15, 9))
                total = (u16(body, body.size - 6) shl 16) or u16(body, body.size - 4); fileCrc = u16(body, body.size - 2)
                answers.send(byteArrayOf(0xb0.toByte(), 0, 0, 0)); return
            }
            val index = u16(bytes, 1); val first = u16(bytes, 3) == 0
            if (first) { block = ByteArrayOutputStream(); length = u16(bytes, 5); crc = u16(bytes, 7) }
            block.write(bytes, if (first) 9 else 5, bytes.size - if (first) 9 else 5)
            if (block.size() < length) return
            assertEquals(crc, FileSender.crc16(block.toByteArray())); got.write(block.toByteArray())
            if (got.size() == total) { assertEquals(fileCrc, FileSender.crc16(got.toByteArray())); answers.send(byteArrayOf(0xb1.toByte(), -1, -1, 3)) }
            else answers.send(byteArrayOf(0xb1.toByte(), (index shr 8).toByte(), index.toByte(), if (index == refuseBlock) 1 else 0))
        }
    }

    @Test fun faceArrivesWhole() = runBlocking {
        assertEquals(0x4b37, FileSender.crc16("123456789".toByteArray()))
        val d = face(); val w = FaceWatch(); var last = 0f
        FileSender(w) { last = it }.send(read(d))
        assertArrayEquals(d, w.got.toByteArray()); assertEquals(1f, last)
        assertEquals(listOf("AB 00 04 FF 87 80 01", "B0 00 00 00 00 00 00 00 00 00 00 00", "B0 00 00 00 00 00 00 00 00 00 00 01", "AB 00 04 FF 87 80 00"), w.commands)
        val bad = FaceWatch(refuseBlock = 2)
        assertThrows(FileSender.Failed::class.java) { runBlocking { FileSender(bad) {}.send(read(d)) } }
        assertEquals(listOf("B0 00 00 00 00 00 00 00 00 00 00 02", "AB 00 04 FF 87 80 00"), bad.commands.takeLast(2))
    }

    private class PackWatch(val full: Boolean = false) : FileLink {
        override val maxWrite = 244
        val answers = Channel<ByteArray>(Channel.UNLIMITED); val files = LinkedHashMap<String, ByteArrayOutputStream>()
        private val joiner = FileSender.SifliJoiner(); var name = ""; var ended = false; var type = -1; var aborted = false
        override suspend fun command(bytes: ByteArray) = error("not used")
        override suspend fun answer() = answers.receive()
        override suspend fun file(bytes: ByteArray) {
            assertTrue(bytes.size <= 244)
            val m = ByteBuffer.wrap(joiner.add(bytes) ?: return).order(ByteOrder.LITTLE_ENDIAN)
            val id = m.short.toInt(); assertEquals(m.short.toInt() and 0xffff, m.remaining())
            var status = 0
            when (id) {
                0 -> type = m.short.toInt()
                2 -> { m.int; val n = ByteArray(m.short.toInt()); m.get(n); name = String(n); files[name] = ByteArrayOutputStream(); if (full) status = 37 }
                4 -> { val i = m.int; assertEquals(files.getValue(name).size() / 1000 + 1, i); val r = ByteArray(m.remaining()); m.get(r); files.getValue(name).write(r) }
                8 -> ended = true
                12 -> { aborted = true; return }
            }
            val a = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN).putShort((id + 1).toShort()).putShort(status.toShort()).putShort(1000).array()
            for (f in FileSender.sifliFrames(0, ByteArray(0), 244).take(0)) answers.send(f)
            answers.send(byteArrayOf(4, 0, 6, 0) + a)
        }
    }

    @Test fun packageArrivesWhole() = runBlocking {
        val p = read(zip(*good)) as WatchFile.Pack; val w = PackWatch()
        FileSender(w) {}.send(p)
        assertTrue(w.ended); assertEquals(0, w.type)
        assertEquals(p.files.map { it.path }, w.files.keys.toList())
        p.files.forEach { assertArrayEquals(it.data, w.files.getValue(it.path).toByteArray()) }
        val full = PackWatch(full = true)
        val e = assertThrows(FileSender.Failed::class.java) { runBlocking { FileSender(full) {}.send(p) } }
        assertTrue("space" in e.message!!); assertTrue(full.aborted)
    }

    @Test fun appFilesGetTheirChecksum() {
        // CRC-32/MPEG-2 of "12345678    " style input: checked against its defining property (data + CRC, big-endian, gives 0).
        val d = FileSender.padded("12345".toByteArray())
        assertEquals("12345   ", String(d, 0, 8)); assertEquals(12, d.size)
        var c = -1
        for (b in d.copyOf(8) + d.copyOfRange(8, 12).reversedArray()) { c = c xor (b.toInt() shl 24); repeat(8) { c = if (c < 0) (c shl 1) xor 0x04C11DB7 else c shl 1 } }
        assertEquals(0, c)
    }

    @Test fun remindersAndCameraMessages() {
        assertEquals("AB 00 08 FF 9E 01 00 01 09 1E 7F", hex(Protocol.timedReminder(1, true, 9, 30)))
        assertEquals("AB 00 05 FF A0 80 63 10", hex(Protocol.reminderMask(true, true, listOf(false, true, true))))
        fun rx(s: String) = Protocol.parse(Protocol.parseHex(s)!!)
        assertEquals(Protocol.Report.Camera(true), rx("EA 00 04 00 15 01 01"))
        assertEquals(Protocol.Report.CameraFlip, rx("EA 00 04 00 15 01 02")); assertEquals(Protocol.Report.CameraFlip, rx("EA 00 03 00 15 02"))
    }
}
