package com.hk9.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class EzipTest {
    private val black = 0xFF shl 24
    private fun on565(c: Int): Int { val r = (c shr 16 and 255) * 31 / 255 * 255 / 31; val g = (c shr 8 and 255) * 63 / 255 * 255 / 63; val b = (c and 255) * 31 / 255 * 255 / 31
        return (c and black) or (r shl 16) or (g shl 8) or b }
    private fun crcFits(d: ByteArray) = Integer.reverseBytes(FileSender.crc32(d, d.size - 4)) == java.nio.ByteBuffer.wrap(d).getInt(d.size - 4)

    @Test fun picturesComeBackTheSame() {
        val r = Random(3)
        for ((w, h) in listOf(1 to 1, 3 to 3, 27 to 30, 44 to 82, 410 to 494)) for (kind in 0..2) for (alpha in listOf(false, true)) {
            val px = IntArray(w * h) { i -> val x = i % w; val y = i / w
                val c = when (kind) { 0 -> 0x204060; 1 -> (x * 255 / w shl 16) or (y * 255 / h shl 8) or ((x + y) and 255); else -> r.nextInt() and 0xffffff }
                val a = if (alpha) (if (x * 2 < w) 255 else 1 + (y and 127)) else 255
                on565(c or (a shl 24)) }
            val d = Ezip.encode(Ezip.Image(w, h, px), alpha, Int.MAX_VALUE)
            assertEquals(if (alpha) 2 else 1, Ezip.format(d)); assertEquals(w to h, WatchFile.picture(d)); assertTrue(crcFits(d)); assertEquals(0, d.size % 4)
            assertArrayEquals("$w x $h kind $kind", px, Ezip.decode(d).argb)
        }
    }

    @Test fun busyPhotosAreMadeToFit() {
        val r = Random(5)
        val px = IntArray(410 * 494) { i -> val v = 90 + 60 * kotlin.math.sin(i % 410 / 30.0) + 40 * kotlin.math.cos(i / 410 / 25.0) + r.nextInt(24); val c = v.toInt().coerceIn(0, 255); black or (c shl 16) or (c / 2 shl 8) or (255 - c) }
        val d = Ezip.encode(Ezip.Image(410, 494, px), true, PhotoPack.MAX_PICTURE)
        assertTrue(d.size <= PhotoPack.MAX_PICTURE)
        val back = Ezip.decode(d).argb
        fun average(p: IntArray) = p.sumOf { (it shr 16 and 255).toLong() }.toDouble() / p.size
        assertEquals(average(px), average(back), 6.0)
    }

    @Test fun damagedPicturesAreRefused() {
        val good = Ezip.encode(Ezip.Image(40, 40, IntArray(1600) { on565(black or it * 999) }), true, Int.MAX_VALUE)
        for (i in good.indices step 7) runCatching { Ezip.decode(good.copyOf().also { it[i] = (it[i] + 1).toByte() }) }
            .exceptionOrNull()?.let { assertTrue("$it", it is WatchFile.Refused) }
        assertThrows(WatchFile.Refused::class.java) { Ezip.decode(good.copyOf(good.size / 2)) }
    }

    private fun face(backs: Int): WatchFile.Pack {
        val dir = WatchFile.FACES
        fun e(p: String, d: ByteArray) = WatchFile.Entry(dir + p, d)
        val back = IntArray(410 * 494) { if (it % 410 == 200) -1 else if (it == 0) 0 else black }
        return WatchFile.Pack("Test", false, listOf(e("installer/a.dsc", ByteArray(9)), e("installer/a.so", ByteArray(99)), e("a/ezip/a_h.bin", ByteArray(500) { 5 }),
            e("installer/a_tn.bin", Ezip.encode(Ezip.Image(262, 316, IntArray(262 * 316) { black }), true, Int.MAX_VALUE))) +
            (1..backs).map { e("a/ezip/a_bg$it.bin", Ezip.encode(Ezip.Image(410, 494, back), backs == 1, Int.MAX_VALUE)) })
    }

    @Test fun photoReplacesOnlyTheBackground() {
        val f = face(1); val blue = on565(black or 0x2040C0)
        val made = PhotoPack.build(f, 410, 494, true) { w, h -> IntArray(w * h) { blue } }
        assertEquals(f.files.map { it.path }, made.pack.files.map { it.path })
        for (i in 0..2) assertSame(f.files[i].data, made.pack.files[i].data)
        val px = made.preview.argb
        assertEquals(blue, px[5]); assertEquals("the face's own line stays", -1, px[200]); assertEquals("see-through corners stay", 0, px[0] ushr 24)
        val plain = PhotoPack.build(f, 410, 494, false) { w, h -> IntArray(w * h) { blue } }.preview.argb
        assertEquals(blue, plain[200])
        val moving = PhotoPack.build(face(3), 410, 494, true) { w, h -> IntArray(w * h) { blue } }.pack
        assertTrue(moving.files.takeLast(3).all { Ezip.decode(it.data).argb[200] == blue })
        assertThrows(WatchFile.Refused::class.java) { PhotoPack.build(f, 320, 386, true) { w, h -> IntArray(w * h) } }
    }

    // Set HK9_FACES (packages) and HK9_PHOTOS (w h + ARGB, big-endian) to try real files; results go to HK9_OUT.
    @Test fun realPackages() {
        org.junit.Assume.assumeTrue(System.getenv("HK9_FACES") != null)
        val faces = java.io.File(System.getenv("HK9_FACES")!!).listFiles()!!
        val photos = java.io.File(System.getenv("HK9_PHOTOS")!!).listFiles()!!
        for (f in faces) {
            val p = f.inputStream().use { WatchFile.read(f.name, it, 410, 494) } as WatchFile.Pack
            p.files.filter { Ezip.format(it.data) != 0 }.forEach { Ezip.decode(it.data) }
            for (ph in photos) {
                val b = java.nio.ByteBuffer.wrap(ph.readBytes()).asIntBuffer(); val w = b.get(); val h = b.get(); val px = IntArray(w * h).also { b.get(it) }
                val t = System.nanoTime()
                val m = PhotoPack.build(p, 410, 494, true) { tw, th -> IntArray(tw * th) { i -> px[(i / tw * h / th) * w + i % tw * w / tw] } }
                println("REAL ${f.name} ${ph.name} ${(System.nanoTime() - t) / 1000000} ms")
                m.pack.files.filterIndexed { i, e -> e.data !== p.files[i].data }.forEach {
                    java.io.File(System.getenv("HK9_OUT")!!, "${f.name}-${ph.name}-${it.path.substringAfterLast('/')}").writeBytes(it.data) }
            }
        }
    }
}
