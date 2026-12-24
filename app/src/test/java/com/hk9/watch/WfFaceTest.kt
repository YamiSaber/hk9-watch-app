package com.hk9.watch

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

/** Unpacks the pictures again, following the written format description, and compares every pixel. */
class WfFaceTest {
    /** Colour as the watch stores it: transparency and 5-6-5 bits. */
    private fun stored(c: Int) = ((c ushr 24) shl 16) or ((c shr 19 and 31) shl 11) or ((c shr 10 and 63) shl 5) or (c shr 3 and 31)

    private fun line(d: ByteArray, from: Int, to: Int): List<Int> {
        val out = ArrayList<Int>()
        fun u(i: Int) = d[i].toInt() and 0xff
        var i = from
        var alpha = 0
        while (i < to) {
            val op = u(i++)
            val n = op and 63
            check(op >= 0x80 && n > 0)
            if (op < 0xc0) {
                alpha = u(i)
                val c = u(i + 1) or (u(i + 2) shl 8)
                i += 3
                repeat(n) { out += (alpha shl 16) or c }
            } else repeat(n) { out += (alpha shl 16) or u(i) or (u(i + 1) shl 8); i += 2 }
        }
        assertEquals(to, i)
        return out
    }

    private fun lines(d: ByteArray, count: Int): List<List<Int>> {
        val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val step = b.getShort(10).toInt() and 0xffff
        val at = (0..count).map { it * step + b.getShort(16 + 2 * it) + 16 + 2 * (count + 1) }
        assertEquals(d.size, at.last())
        return (0 until count).map { line(d, at[it], at[it + 1]) }
    }

    private val random = Random(7)
    private fun noise(w: Int, h: Int, plainRows: Int, solid: Boolean) = WfFace.Picture(w, h, IntArray(w * h) {
        if (it / w < plainRows) 0xFF203040.toInt() else if (solid) random.nextInt() or (0xFF shl 24) else random.nextInt()
    })

    @Test fun linesComeBackPixelForPixel() {
        // Plain, busy, half and half (needs the evened-out form), and see-through.
        for (p in listOf(noise(410, 494, 494, true), noise(410, 494, 0, true), noise(410, 494, 250, true), noise(53, 700, 90, false))) {
            val got = lines(WfFace.picture(p), p.height)
            for (y in 0 until p.height) assertEquals(List(p.width) { stored(p.argb[y * p.width + it]) }, got[y])
        }
    }

    @Test fun tilesComeBackPixelForPixel() {
        val p = noise(158, 17, 4, false)
        val across = (p.width + 29) / 30
        val got = lines(WfFace.picture(p, tiled = true), across * ((p.height + 29) / 30))
        got.forEachIndexed { t, tile ->
            assertEquals(31 * 31, tile.size)
            tile.forEachIndexed { i, c ->
                val x = t % across * 30 + i % 31
                val y = t / across * 30 + i / 31
                assertEquals(if (x < p.width && y < p.height) stored(p.argb[y * p.width + x]) else 0, c)
            }
        }
    }
}
