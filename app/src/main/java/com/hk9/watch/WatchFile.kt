package com.hk9.watch

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Something that can be installed on the watch, checked before a single byte is sent.
 * Two families of WearFit watches take two different kinds of file:
 *  - [Face]: one .bin in the "WF" format, over the file channel (6e400011). Known from the HK11 PRO-A.
 *  - [Pack]: a .zip of small files, over the SiFli channel. Known from the HK10 Pro Max+.
 * Anything else is refused: a face made for another watch type can leave a watch restarting in a loop.
 */
sealed class WatchFile(val name: String, val size: Int) {
    class Face(name: String, val data: ByteArray) : WatchFile(name, data.size)
    class Pack(name: String, val app: Boolean, val files: List<Entry>) : WatchFile(name, files.sumOf { it.data.size })
    class Entry(val path: String, val data: ByteArray)

    class Refused(message: String) : Exception(message)

    companion object {
        private const val MAX_TOTAL = 12 * 1024 * 1024
        private const val MAX_FILES = 512
        const val FACES = "/dyn/dynamic_app/watchface/"
        const val APPS = "/dyn/dynamic_app/qjs_app/"

        /** Reads and checks a file the user picked. [width] x [height] is the screen the watch itself reported. */
        fun read(name: String, input: InputStream, width: Int, height: Int): WatchFile {
            val bytes = limited(input, MAX_TOTAL)
            return when {
                WfFace.isFace(bytes) -> {
                    val size = WfFace.check(bytes)
                    if (size != width to height) wrongScreen(size, width, height)
                    Face(name, bytes)
                }
                bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> pack(name, bytes, width, height)
                else -> throw Refused("This isn't a face or app for this kind of watch. Nothing was sent.")
            }
        }

        private fun pack(name: String, zip: ByteArray, width: Int, height: Int): Pack {
            val files = ArrayList<Entry>()
            var total = 0
            ZipInputStream(zip.inputStream()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory) continue
                    val path = "/" + e.name.replace('\\', '/').trimStart('/')
                    // Only the two folders meant for faces and apps. Everything else on the watch stays untouched.
                    val plain = path.split('/').drop(1).all { it.isNotEmpty() && it != "." && it != ".." } &&
                        path.all { it.code in 0x21..0x7e || it == ' ' } && path.length <= 200
                    if (!plain || !(path.startsWith(FACES) || path.startsWith(APPS)))
                        throw Refused("This package wants to write outside the face and app folders. Nothing was sent.")
                    if (files.any { it.path == path }) throw Refused("The package has the same file twice. Nothing was sent.")
                    val data = limited(z, MAX_TOTAL - total)
                    total += data.size
                    if (data.isNotEmpty()) files += Entry(path, data)
                    if (files.size > MAX_FILES) throw Refused("The package has too many files. Nothing was sent.")
                }
            }
            if (files.isEmpty()) throw Refused("The package is empty or damaged.")
            val app = files.all { it.path.startsWith(APPS) }
            if (!app && !files.all { it.path.startsWith(FACES) }) throw Refused("The package mixes a face and an app. Nothing was sent.")
            if (app && files.none { it.path.endsWith(".js") }) throw Refused("There's no app inside this package.")
            if (!app) {
                if (files.none { it.path.endsWith(".dsc") } || files.none { it.path.endsWith(".so") })
                    throw Refused("There's no watch face inside this package.")
                // The biggest picture is the background, and it shows which screen the face was made for.
                val back = files.filter { it.path.endsWith(".bin") }.mapNotNull { picture(it.data) }.maxByOrNull { it.first * it.second }
                    ?: throw Refused("Can't tell which screen this face is made for. Nothing was sent.")
                if (back != width to height) wrongScreen(back, width, height)
            }
            // The order the watch maker's own software uses: big files first, animations last.
            return Pack(name, app, files.sortedWith(compareBy<Entry> { it.path.endsWith(".gif") }.thenByDescending { it.data.size }))
        }

        /** Width and height from the 4-byte picture header (5 bits format, 11 bits width and height at the top). */
        fun picture(d: ByteArray): Pair<Int, Int>? {
            if (d.size < 8) return null
            val v = (0..3).sumOf { (d[it].toLong() and 0xff) shl (8 * it) }
            val w = ((v shr 10) and 0x7ff).toInt(); val h = ((v shr 21) and 0x7ff).toInt()
            return if (w in 1..1024 && h in 1..1024) w to h else null
        }

        private fun wrongScreen(size: Pair<Int, Int>, width: Int, height: Int): Nothing =
            throw Refused("This face is made for a ${size.first} × ${size.second} screen and your watch is $width × $height. Nothing was sent.")

        private fun limited(input: InputStream, max: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) return out.toByteArray()
                if (out.size() + n > max) throw Refused("This file is too big for the watch.")
                out.write(buf, 0, n)
            }
        }
    }
}
