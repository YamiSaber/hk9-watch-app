package com.hk9.watch

/**
 * Puts the user's own picture behind a ready-made SiFli face. The face keeps its own code, hands and live numbers;
 * only the pictures that fill the screen and the small picture in the watch's face list change.
 */
object PhotoPack {
    /** The biggest background in the packages studied is 86 KB. Staying in that range avoids asking more of the watch. */
    const val MAX_PICTURE = 88 * 1024
    /** The same for the small picture in the face list, where the biggest one seen is 66 KB. */
    const val MAX_SMALL = 66 * 1024

    class Made(val pack: WatchFile.Pack, val preview: Ezip.Image)

    /**
     * [photo] gives the user's picture at any size, already darkened. [keepMarks] leaves the face's own numbers and lines
     * on top. A face with several backgrounds is a moving one: every step gets the photo, so it stands still.
     */
    fun build(face: WatchFile.Pack, width: Int, height: Int, keepMarks: Boolean, photo: (Int, Int) -> IntArray): Made {
        if (face.app) throw WatchFile.Refused("This is an app, not a watch face.")
        val backs = face.files.filter { Ezip.format(it.data) != 0 && WatchFile.picture(it.data) == width to height }
        if (backs.isEmpty()) throw WatchFile.Refused("This face has no background picture that can be changed. Try another face.")
        val marks = keepMarks && backs.size == 1
        val made = HashMap<Int, ByteArray>()
        fun redo(d: ByteArray): ByteArray {
            val (w, h) = WatchFile.picture(d)!!; val alpha = Ezip.format(d) == 2
            return Ezip.encode(Ezip.Image(w, h, mix(photo(w, h), Ezip.decode(d).argb, marks)), alpha, if (w to h == width to height) MAX_PICTURE else MAX_SMALL)
        }
        val files = face.files.map { f ->
            when {
                f in backs && backs.size > 1 && Ezip.format(f.data) == 1 -> WatchFile.Entry(f.path, made.getOrPut(1) { redo(f.data) })
                f in backs || f.path.endsWith("_tn.bin") && Ezip.format(f.data) != 0 -> WatchFile.Entry(f.path, redo(f.data))
                else -> f
            }
        }
        val preview = Ezip.decode(files.first { it.path == backs[0].path }.data)
        return Made(WatchFile.Pack("Your photo on ${face.name}", false, files), preview)
    }

    /** The photo in the shape of the face's own picture. With [marks], everything on it that isn't nearly black stays on top. */
    fun mix(photo: IntArray, face: IntArray, marks: Boolean) = IntArray(face.size) { i ->
        val f = face[i]; val p = photo[i]
        val bright = if (marks) maxOf(f shr 16 and 255, f shr 8 and 255, f and 255) else 0
        val cover = minOf(bright, 96)
        fun part(shift: Int) = minOf(255, (if (marks) f shr shift and 255 else 0) + (p shr shift and 255) * (96 - cover) / 96) shl shift
        (f and (0xff shl 24)) or part(16) or part(8) or part(0)
    }
}
