package com.hk9.watch

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The "WF" watch face file: a header, a table of parts (background, digits, hands) and their pictures.
 * Written from the format notes in andrewr8712/hk11-custom-watchfaces (tested there on an HK11 PRO-A,
 * 320 x 385). Numbers in the file are little-endian.
 */
object WfFace {
    private val MAGIC = byteArrayOf(0x57, 0x46, 1, 0, 0, 0x80.toByte())
    private const val HEADER = 52
    private const val PART = 20

    /** Straight ARGB pixels, row by row. */
    class Picture(val width: Int, val height: Int, val argb: IntArray)

    /** What a part shows. */
    const val HOUR = 5
    const val MINUTE = 6
    const val SECOND = 7

    class Part(val picture: Picture, val kind: Int, val binding: Int, val frames: Int, val x: Int, val y: Int, val p1: Int, val p2: Int, val tiled: Boolean = false)

    fun background(p: Picture) = Part(p, 2, 16, 1, p.width / 2, p.height / 2, 0, 0)

    /** [strip]: the digits 0-9 on top of each other. The two digits are drawn centred on [x], [y]. */
    fun digits(strip: Picture, binding: Int, x: Int, y: Int) = Part(strip, 4, binding, 10, x, y, (strip.width shl 8) or 1, 0x1700)

    /** [p] points to the right (3 o'clock) and turns around ([pivotX], [pivotY]) inside the picture. */
    fun hand(p: Picture, binding: Int, x: Int, y: Int, pivotX: Int, pivotY: Int) =
        Part(p, 1, binding, 1, x, y, (pivotY shl 16) or pivotX, 900, tiled = true)

    fun isFace(d: ByteArray) = d.size > HEADER && MAGIC.indices.all { d[it] == MAGIC[it] }

    /** Checks the whole file and gives its screen size. */
    fun check(d: ByteArray): Pair<Int, Int> {
        val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val parts = b.getShort(46).toInt() and 0xffff
        val first = HEADER + parts * PART
        val ok = isFace(d) && b.getInt(48) == d.size && parts > 0 && first < d.size && (0 until parts).all { i ->
            val at = b.getInt(HEADER + i * PART)
            at >= first && at + 16 <= d.size && d[at] == 'P'.code.toByte() && d[at + 1] == 'A'.code.toByte()
        }
        if (!ok) throw WatchFile.Refused("This face file is damaged. Nothing was sent.")
        return (b.getShort(42).toInt() and 0xffff) to (b.getShort(44).toInt() and 0xffff)
    }

    fun build(width: Int, height: Int, parts: List<Part>): ByteArray {
        val pictures = LinkedHashMap<Picture, ByteArray>()
        for (p in parts) pictures.getOrPut(p.picture) { picture(p.picture, p.tiled) }
        val offsets = HashMap<Picture, Int>()
        var at = HEADER + parts.size * PART
        for ((p, bytes) in pictures) { offsets[p] = at; at += bytes.size }
        val out = ByteBuffer.allocate(at).order(ByteOrder.LITTLE_ENDIAN)
        out.put(MAGIC)
        out.position(42)
        out.putShort(width.toShort()).putShort(height.toShort()).putShort(parts.size.toShort()).putInt(at)
        for (p in parts) out.putInt(offsets.getValue(p.picture)).put(p.kind.toByte()).put(p.binding.toByte())
            .putShort(p.frames.toShort()).putShort(p.x.toShort()).putShort(p.y.toShort()).putInt(p.p1).putInt(p.p2)
        for (bytes in pictures.values) out.put(bytes)
        return out.array()
    }

    // ---------- pictures ("PA": RGB565 with transparency, packed line by line) ----------

    private const val TILE = 30

    /** [tiled] pictures are stored as overlapping 31 x 31 squares so that the watch can turn them. */
    fun picture(p: Picture, tiled: Boolean = false): ByteArray {
        val lines = if (!tiled) List(p.height) { y -> p.argb.copyOfRange(y * p.width, (y + 1) * p.width) }
        else (0 until p.height step TILE).flatMap { ty -> (0 until p.width step TILE).map { tx ->
            IntArray(31 * 31) { i ->
                val x = tx + i % 31; val y = ty + i / 31
                if (x < p.width && y < p.height) p.argb[y * p.width + x] else 0
            }
        } }
        // The table stores each line's distance from an even spacing in 16 bits. A picture that is plain in one half
        // and busy in the other doesn't fit, so then every line gets the same, unpacked length.
        return pack(p, tiled, lines.map { line(it, squeeze = true) }) ?: pack(p, tiled, lines.map { line(it, squeeze = false) })
            ?: throw WatchFile.Refused("This picture is too complex for the watch.")
    }

    private fun pack(p: Picture, tiled: Boolean, lines: List<ByteArray>): ByteArray? {
        val total = lines.sumOf { it.size }
        val step = Math.round(total.toFloat() / lines.size)
        val out = ByteBuffer.allocate(16 + 2 * (lines.size + 1) + total).order(ByteOrder.LITTLE_ENDIAN)
        out.put('P'.code.toByte()).put('A'.code.toByte()).putShort(0x100)
            .putShort(p.width.toShort()).putShort(p.height.toShort())
            .putShort((if (tiled) 0x021e else 0x0200).toShort()).putShort(step.toShort()).putInt(0)
        var at = 0
        for (i in 0..lines.size) {
            val off = at - i * step
            if (step > 0xffff || off !in Short.MIN_VALUE..Short.MAX_VALUE) return null
            out.putShort(off.toShort())
            if (i < lines.size) at += lines[i].size
        }
        for (l in lines) out.put(l)
        return out.array()
    }

    private fun rgb565(c: Int) = ((c shr 19 and 31) shl 11) or ((c shr 10 and 63) shl 5) or (c shr 3 and 31)

    private fun line(argb: IntArray, squeeze: Boolean): ByteArray {
        val out = ByteArrayOutputStream(argb.size * 2 + 16)
        fun color(c: Int) { val v = rgb565(c); out.write(v and 0xff); out.write(v shr 8) }
        fun same(a: Int, b: Int) = argb[a] ushr 24 == argb[b] ushr 24 && rgb565(argb[a]) == rgb565(argb[b])
        var i = 0
        while (i < argb.size) {
            // A run: how often, transparency, colour.
            var end = i + 1
            if (squeeze) while (end < argb.size && end - i < 63 && same(end, i)) end++
            out.write(0x80 or (end - i)); out.write(argb[i] ushr 24); color(argb[i])
            i = end
            // Then single colours with the same transparency.
            while (i < argb.size && argb[i] ushr 24 == argb[i - 1] ushr 24) {
                end = i
                while (end < argb.size && end - i < 63 && argb[end] ushr 24 == argb[i - 1] ushr 24 &&
                    !(squeeze && end + 1 < argb.size && same(end, end + 1))) end++
                if (end == i) break
                out.write(0xc0 or (end - i))
                for (k in i until end) color(argb[k])
                i = end
            }
        }
        return out.toByteArray()
    }
}
