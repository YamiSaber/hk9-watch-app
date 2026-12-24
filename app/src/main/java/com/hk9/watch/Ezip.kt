package com.hk9.watch

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.Adler32
import kotlin.math.abs

/**
 * Reads and writes the compressed pictures inside SiFli watch face packages ("EZIP").
 *
 * Layout, checked against every compressed picture in six real 410 x 494 packages:
 *  - 4 bytes, little-endian: format (1 = no transparency, 2 = with transparency), width << 10, height << 21
 *  - the stream: its own length, kind of pixels, size, rows per block, number of blocks, and where each block starts
 *  - one Huffman table shared by all blocks, then the blocks, each starting on a multiple of 4 bytes
 *  - Adler-32 of the unpacked rows, zeros up to a multiple of 4, and a CRC-32/MPEG-2 of the whole file
 * Pixels are RGB565 (low byte first), plus one byte of alpha. Rows use the PNG filters and start fresh in every block.
 */
object Ezip {
    class Image(val width: Int, val height: Int, val argb: IntArray)

    private const val ROWS = 4
    private const val HEAD = 20
    private val LEN_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
    private val LEN_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DIST_BASE = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145)
    private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11)
    private val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

    /** 1 or 2 for a compressed picture this class can handle, anything else otherwise. */
    fun format(d: ByteArray): Int = if (d.size < 32 || WatchFile.picture(d) == null) 0 else when {
        d[0].toInt() and 31 == 1 && d[8].toInt() == 0x48 && d[9].toInt() == 16 -> 1
        d[0].toInt() and 31 == 2 && d[8].toInt() == 0x4c && d[9].toInt() == 24 -> 2
        else -> 0
    }

    // ---------- Writing ----------

    /** Packs [image] in at most [maxSize] bytes by letting nearly equal neighbours become equal, only as much as needed. */
    fun encode(image: Image, alpha: Boolean, maxSize: Int): ByteArray {
        for (tolerance in intArrayOf(0, 6, 10, 14, 18, 23, 28, 34, 42, 52, 64, 80, 100, 128)) {
            val d = pack(image, alpha, tolerance)
            if (d.size <= maxSize) return d
        }
        throw WatchFile.Refused("This picture is too complex for the watch.")
    }

    private fun pack(image: Image, alpha: Boolean, tolerance: Int): ByteArray {
        val w = image.width; val h = image.height
        val rows = filtered(image, alpha, tolerance)
        val rowSize = w * (if (alpha) 3 else 2) + 1
        val perBlock = minOf(ROWS, h)
        val blocks = (h + perBlock - 1) / perBlock
        val tokens = (0 until blocks).map { matches(rows, it * perBlock * rowSize, minOf((it + 1) * perBlock, h) * rowSize) }

        val litCount = IntArray(286); val distCount = IntArray(30)
        for (t in tokens) {
            for (v in t) if (v < 256) litCount[v]++ else { litCount[257 + lengthCode(v shr 16)]++; distCount[distCode(v and 0xffff)]++ }
            litCount[256]++
        }
        val lit = lengths(litCount, 15); val dist = lengths(distCount, 15)
        val litCodes = codes(lit); val distCodes = codes(dist)

        val out = Bits()
        table(out, lit.copyOf(maxOf(257, lit.indexOfLast { it > 0 } + 1)), dist.copyOf(maxOf(1, dist.indexOfLast { it > 0 } + 1)))
        out.align(4)
        val starts = IntArray(blocks); val dataStart = HEAD + 4 * blocks
        tokens.forEachIndexed { i, t ->
            starts[i] = dataStart + out.size
            out.bits(if (i == blocks - 1) 1 else 0, 1); out.bits(2, 2)
            for (v in t) if (v < 256) out.code(litCodes[v], lit[v]) else {
                val length = v shr 16; val lc = lengthCode(length); val distance = v and 0xffff; val dc = distCode(distance)
                out.code(litCodes[257 + lc], lit[257 + lc]); out.bits(length - LEN_BASE[lc], LEN_EXTRA[lc])
                out.code(distCodes[dc], dist[dc]); out.bits(distance - DIST_BASE[dc], DIST_EXTRA[dc])
            }
            out.code(litCodes[256], lit[256])
            out.align(if (i == blocks - 1) 1 else 4)
        }
        val body = out.bytes(); val size = dataStart + body.size + 4
        val b = ByteBuffer.allocate((4 + size + 3) / 4 * 4 + 4)
        b.putInt(Integer.reverseBytes((if (alpha) 2 else 1) or (w shl 10) or (h shl 21)))
        b.putInt(size).putInt(if (alpha) 0x4c182000 else 0x48102000).putShort(w.toShort()).putShort(h.toShort()).putInt(0)
        b.putShort(perBlock.toShort()).putShort(blocks.toShort())
        starts.forEach { b.putInt(it) }
        b.put(body).putInt(Adler32().apply { update(rows) }.value.toInt())
        val d = b.array()
        b.putInt(d.size - 4, Integer.reverseBytes(FileSender.crc32(d, d.size - 4)))
        return d
    }

    /** All rows, each with its filter number in front. The filter that leaves the fewest differences wins. */
    private fun filtered(image: Image, alpha: Boolean, tolerance: Int): ByteArray {
        val w = image.width; val bpp = if (alpha) 3 else 2; val stride = w * bpp
        val out = ByteArray((stride + 1) * image.height)
        var above = IntArray(w)
        val row = IntArray(w); val best = ByteArray(stride + 1); val trial = ByteArray(stride + 1)
        for (y in 0 until image.height) {
            val first = y % ROWS == 0
            var bestCost = Int.MAX_VALUE; var bestRow = row
            for (filter in if (first) intArrayOf(0, 1) else intArrayOf(0, 1, 2, 4)) {
                quantise(image, y, alpha, if (filter == 2) above else null, when (filter) { 1 -> tolerance / 2; 2 -> tolerance; else -> 0 }, row)
                trial[0] = filter.toByte()
                var cost = 0
                for (x in 0 until w) for (k in 0 until bpp) {
                    val left = if (x > 0) at(row[x - 1], k) else 0
                    val up = if (first) 0 else at(above[x], k)
                    val guess = when (filter) { 1 -> left; 2 -> up; 4 -> paeth(left, up, if (first || x == 0) 0 else at(above[x - 1], k)); else -> 0 }
                    val v = (at(row[x], k) - guess).toByte()
                    trial[1 + x * bpp + k] = v
                    // A changed byte costs more than its size alone says, because it breaks a repeat.
                    if (v.toInt() != 0) cost += 24 + minOf(abs(v.toInt()), 64)
                }
                if (cost < bestCost) { bestCost = cost; bestRow = row.copyOf(); trial.copyInto(best) }
            }
            best.copyInto(out, y * (stride + 1))
            above = bestRow
        }
        return out
    }

    private fun at(packed: Int, byte: Int) = (packed shr (8 * byte)) and 0xff

    /** One row as RGB565 + alpha. Copies from the left get half the tolerance, because long sideways runs show as streaks.
     * Within [tolerance] a pixel copies its neighbour; the error moves on to the next pixel. */
    private fun quantise(image: Image, y: Int, alpha: Boolean, above: IntArray?, tolerance: Int, out: IntArray) {
        var er = 0; var eg = 0; var eb = 0
        for (x in 0 until image.width) {
            val c = image.argb[y * image.width + x]
            val a = if (alpha) c ushr 24 else 0
            if (alpha && a == 0) { out[x] = 0; er = 0; eg = 0; eb = 0; continue }
            val r = ((c shr 16 and 255) + er).coerceIn(0, 255); val g = ((c shr 8 and 255) + eg).coerceIn(0, 255); val b = ((c and 255) + eb).coerceIn(0, 255)
            val near = if (tolerance == 0) -1 else above?.get(x) ?: if (x > 0) out[x - 1] else -1
            if (near >= 0 && (near shr 16) == a) {
                val dr = r - red(near); val dg = g - green(near); val db = b - blue(near)
                if (maxOf(abs(dr), abs(dg), abs(db) * 2 / 3) <= tolerance) {
                    out[x] = near; er = dr / 2; eg = dg / 2; eb = db / 2; continue
                }
            }
            out[x] = (a shl 16) or ((r * 31 + 127) / 255 shl 11) or ((g * 63 + 127) / 255 shl 5) or ((b * 31 + 127) / 255)
            er = 0; eg = 0; eb = 0
        }
    }

    private fun red(p: Int) = (p shr 11 and 31) * 255 / 31
    private fun green(p: Int) = (p shr 5 and 63) * 255 / 63
    private fun blue(p: Int) = (p and 31) * 255 / 31

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c; val pa = abs(p - a); val pb = abs(p - b); val pc = abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    /** Single bytes, and repeats as length << 16 | distance. A block never looks back into the block before it. */
    private fun matches(d: ByteArray, from: Int, to: Int): IntArray {
        val out = IntArray(to - from); var n = 0
        val head = IntArray(4096) { -1 }; val prev = IntArray(to - from)
        fun hash(i: Int) = ((d[i].toInt() and 255) * 0x9E5 xor (d[i + 1].toInt() and 255) * 0x1F3 xor (d[i + 2].toInt() and 255) * 0x3B) and 4095
        fun add(i: Int) { if (i + 2 < to) { val k = hash(i); prev[i - from] = head[k]; head[k] = i } }
        fun find(i: Int): Int {
            if (i + 2 >= to) return 0
            var p = head[hash(i)]; var best = 2; var where = 0; var tries = 64; val max = minOf(258, to - i)
            while (p >= 0 && tries-- > 0 && best < max) {
                if (d[p + best] == d[i + best]) {
                    var l = 0
                    while (l < max && d[p + l] == d[i + l]) l++
                    if (l > best) { best = l; where = i - p }
                }
                p = prev[p - from]
            }
            return if (best < 3 || best == 3 && where > 1024) 0 else (best shl 16) or where
        }
        var i = from
        while (i < to) {
            var m = find(i); add(i)
            // Wait one byte when the next position repeats more.
            if (m != 0 && (m shr 16) < 32 && i + 1 < to && (find(i + 1) shr 16) > (m shr 16)) m = 0
            if (m == 0) out[n++] = d[i++].toInt() and 255
            else { out[n++] = m; for (k in 1 until (m shr 16)) add(i + k); i += m shr 16 }
        }
        return out.copyOf(n)
    }

    private fun lengthCode(l: Int) = LEN_BASE.indexOfLast { it <= l }
    private fun distCode(v: Int) = DIST_BASE.indexOfLast { it <= v }

    /** Huffman code lengths, at most [max] bits. At least two codes, so that the table is always complete. */
    private fun lengths(count: IntArray, max: Int): IntArray {
        val c = count.copyOf()
        var i = 0
        while (c.count { it > 0 } < 2) { if (c[i] == 0) c[i] = 1; i++ }
        while (true) {
            val weight = IntArray(c.size * 2); val parent = IntArray(c.size * 2) { -1 }
            val queue = java.util.PriorityQueue<Int>(compareBy<Int> { weight[it] }.thenBy { it })
            for (s in c.indices) if (c[s] > 0) { weight[s] = c[s]; queue += s }
            var next = c.size
            while (queue.size > 1) {
                val a = queue.poll()!!; val b = queue.poll()!!
                weight[next] = weight[a] + weight[b]; parent[a] = next; parent[b] = next; queue += next++
            }
            val out = IntArray(c.size) { s -> if (c[s] == 0) 0 else { var l = 0; var p = parent[s]; while (p >= 0) { l++; p = parent[p] }; l } }
            if (out.max() <= max) return out
            for (s in c.indices) if (c[s] > 0) c[s] = (c[s] + 1) / 2
        }
    }

    private fun codes(length: IntArray): IntArray {
        val out = IntArray(length.size); var code = 0
        for (l in 1..15) { for (s in length.indices) if (length[s] == l) out[s] = code++; code = code shl 1 }
        return out
    }

    private fun table(out: Bits, lit: IntArray, dist: IntArray) {
        val all = lit + dist; val runs = ArrayList<IntArray>() // symbol, extra value, extra bits
        var i = 0
        while (i < all.size) {
            var n = 1
            while (i + n < all.size && all[i + n] == all[i]) n++
            if (all[i] == 0 && n >= 3) {
                n = minOf(n, 138); runs += if (n <= 10) intArrayOf(17, n - 3, 3) else intArrayOf(18, n - 11, 7); i += n
            } else {
                runs += intArrayOf(all[i], 0, 0)
                if (all[i] != 0 && n >= 4) { val k = minOf(n - 1, 6); runs += intArrayOf(16, k - 3, 2); i += k }
                i++
            }
        }
        val count = IntArray(19); runs.forEach { count[it[0]]++ }
        val l = lengths(count, 7); val c = codes(l)
        val used = maxOf(4, ORDER.indexOfLast { l[it] > 0 } + 1)
        out.bits(lit.size - 257, 5); out.bits(dist.size - 1, 5); out.bits(used - 4, 4)
        for (k in 0 until used) out.bits(l[ORDER[k]], 3)
        for (r in runs) { out.code(c[r[0]], l[r[0]]); out.bits(r[1], r[2]) }
    }

    private class Bits {
        private val out = ByteArrayOutputStream(); private var hold = 0; private var held = 0
        val size get() = out.size()
        fun bits(v: Int, n: Int) { for (i in 0 until n) bit(v shr i and 1) }
        fun code(v: Int, n: Int) { for (i in n - 1 downTo 0) bit(v shr i and 1) }
        private fun bit(b: Int) { hold = hold or (b shl held); if (++held == 8) { out.write(hold); hold = 0; held = 0 } }
        fun align(to: Int) { while (held != 0) bit(0); while (out.size() % to != 0) out.write(0) }
        fun bytes(): ByteArray = out.toByteArray()
    }

    // ---------- Reading ----------

    fun decode(d: ByteArray): Image = try { unpack(d) } catch (e: IndexOutOfBoundsException) { damaged() }

    private fun damaged(): Nothing = throw WatchFile.Refused("A picture inside this face is damaged.")

    private fun unpack(d: ByteArray): Image {
        val alpha = when (format(d)) { 1 -> false; 2 -> true; else -> damaged() }
        val (w, h) = WatchFile.picture(d) ?: damaged()
        val b = ByteBuffer.wrap(d)
        val size = b.getInt(4); val perBlock = b.getShort(20).toInt(); val blocks = b.getShort(22).toInt()
        if (size < HEAD || size > d.size - 4 || b.getShort(12).toInt() != w || b.getShort(14).toInt() != h ||
            perBlock !in 1..h || blocks != (h + perBlock - 1) / perBlock) damaged()
        val e = d.copyOfRange(4, 4 + size)
        val r = Reader(e, (HEAD + 4 * blocks) * 8)
        val nLit = r.bits(5) + 257; val nDist = r.bits(5) + 1; val nCode = r.bits(4) + 4
        val cl = IntArray(19); for (i in 0 until nCode) cl[ORDER[i]] = r.bits(3)
        val ct = Tree(cl); val all = IntArray(nLit + nDist); var n = 0
        while (n < all.size) when (val s = r.symbol(ct)) {
            16 -> { val v = all[n - 1]; repeat(r.bits(2) + 3) { all[n++] = v } }
            17 -> n += r.bits(3) + 3
            18 -> n += r.bits(7) + 11
            else -> all[n++] = s
        }
        val lt = Tree(all.copyOf(nLit)); val dt = Tree(all.copyOfRange(nLit, all.size))
        val bpp = if (alpha) 3 else 2; val stride = w * bpp
        val rows = ByteArray((stride + 1) * h); var at = 0
        for (i in 0 until blocks) {
            r.position = b.getInt(24 + 4 * i) * 8
            r.bits(1); if (r.bits(2) != 2) damaged()
            val start = at
            while (true) {
                val s = r.symbol(lt)
                if (s == 256) break
                if (s < 256) { rows[at++] = s.toByte(); continue }
                val length = LEN_BASE[s - 257] + r.bits(LEN_EXTRA[s - 257])
                val ds = r.symbol(dt); val distance = DIST_BASE[ds] + r.bits(DIST_EXTRA[ds])
                if (distance > at - start) damaged()
                repeat(length) { rows[at] = rows[at - distance]; at++ }
            }
        }
        if (at != rows.size || Adler32().apply { update(rows) }.value.toInt() != b.getInt(size)) damaged()

        val px = ByteArray(stride * h)
        for (y in 0 until h) {
            val from = y * (stride + 1); val to = y * stride; val first = y % perBlock == 0
            for (x in 0 until stride) {
                val left = if (x >= bpp) px[to + x - bpp].toInt() and 255 else 0
                val up = if (first) 0 else px[to - stride + x].toInt() and 255
                val corner = if (first || x < bpp) 0 else px[to - stride + x - bpp].toInt() and 255
                val guess = when (rows[from].toInt()) { 0 -> 0; 1 -> left; 2 -> up; 3 -> (left + up) / 2; 4 -> paeth(left, up, corner); else -> damaged() }
                px[to + x] = (rows[from + 1 + x] + guess).toByte()
            }
        }
        return Image(w, h, IntArray(w * h) { i ->
            val v = (px[i * bpp].toInt() and 255) or ((px[i * bpp + 1].toInt() and 255) shl 8)
            val a = if (alpha) px[i * bpp + 2].toInt() and 255 else 255
            (a shl 24) or (red(v) shl 16) or (green(v) shl 8) or blue(v)
        })
    }

    private class Tree(length: IntArray) {
        val count = IntArray(16).also { c -> length.forEach { if (it > 0) c[it]++ } }
        val symbols = (1..15).flatMap { l -> length.indices.filter { length[it] == l } }.toIntArray()
    }

    private class Reader(val d: ByteArray, var position: Int) {
        fun bits(n: Int): Int { var v = 0; for (i in 0 until n) { v = v or ((d[position shr 3].toInt() shr (position and 7) and 1) shl i); position++ }; return v }
        fun symbol(t: Tree): Int {
            var code = 0; var first = 0; var index = 0
            for (l in 1..15) {
                code = code or bits(1)
                val c = t.count[l]
                if (code - first < c) return t.symbols[index + code - first]
                index += c; first = (first + c) shl 1; code = code shl 1
            }
            damaged()
        }
    }
}
