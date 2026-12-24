package com.hk9.watch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.cos
import kotlin.math.sin

/** Turns a face-studio design into a watch face file. The time is live; the rest is part of the picture. */
object FaceDesign {
    /** [photo] fills the screen (null = the gradient). [style]: 1 bold, 2 minimal, 3 analog, anything else classic. */
    fun build(width: Int, height: Int, photo: Bitmap?, dim: Int, gradient: Pair<Int, Int>, style: Int, color: Int): ByteArray {
        val back = backdrop(width, height, photo, dim, gradient)
        val c = Canvas(back)
        val parts = if (style == 3) analog(c, width, height, color) else digital(c, width, height, style, color)
        return WfFace.build(width, height, listOf(WfFace.background(picture(back))) + parts)
    }

    /** The same background as plain pixels, for [PhotoPack]. */
    fun pixels(width: Int, height: Int, photo: Bitmap?, dim: Int, gradient: Pair<Int, Int>): IntArray = picture(backdrop(width, height, photo, dim, gradient)).argb

    private fun backdrop(width: Int, height: Int, photo: Bitmap?, dim: Int, gradient: Pair<Int, Int>): Bitmap {
        val back = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(back)
        val w = width.toFloat(); val h = height.toFloat()
        if (photo != null) {
            c.drawBitmap(photo, null, android.graphics.RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            c.drawColor((dim.coerceIn(0, 100) * 255 / 100) shl 24)
        } else c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, gradient.first, gradient.second, Shader.TileMode.CLAMP) })
        return back
    }

    private fun digital(c: Canvas, width: Int, height: Int, style: Int, color: Int): List<WfFace.Part> {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; textAlign = Paint.Align.CENTER
            typeface = Typeface.create(if (style == 2) "sans-serif-light" else "sans-serif", if (style == 2) Typeface.NORMAL else Typeface.BOLD)
            textSize = height * (if (style == 1) 0.25f else if (style == 2) 0.17f else 0.22f)
        }
        val cellW = (0..9).maxOf { paint.measureText("$it") }.toInt() + 2
        val cellH = (paint.textSize * 0.95f).toInt()
        val fm = paint.fontMetrics
        fun base(centre: Float) = centre - (fm.ascent + fm.descent) / 2
        val strip = Bitmap.createBitmap(cellW, cellH * 10, Bitmap.Config.ARGB_8888)
        Canvas(strip).let { s -> for (i in 0..9) s.drawText("$i", cellW / 2f, base(cellH * (i + 0.5f)), paint) }
        val colon = paint.measureText(":")
        val y = (height * (if (style == 1) 0.80f else if (style == 2) 0.17f else 0.5f)).toInt()
        val off = (cellW + colon / 2).toInt()
        c.drawText(":", width / 2f, base(y.toFloat()), paint)
        val digits = picture(strip)
        return listOf(WfFace.digits(digits, WfFace.HOUR, width / 2 - off, y), WfFace.digits(digits, WfFace.MINUTE, width / 2 + off, y))
    }

    private fun analog(c: Canvas, width: Int, height: Int, color: Int): List<WfFace.Part> {
        val cx = width / 2; val cy = height / 2
        val r = width / 2f * 0.88f
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeCap = Paint.Cap.ROUND }
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0)
            line.strokeWidth = if (i % 3 == 0) width / 60f else width / 120f
            line.alpha = if (i % 3 == 0) 255 else 140
            c.drawLine(cx + r * 0.86f * cos(a).toFloat(), cy + r * 0.86f * sin(a).toFloat(), cx + r * cos(a).toFloat(), cy + r * sin(a).toFloat(), line)
        }
        fun hand(binding: Int, length: Float, thick: Float, col: Int): WfFace.Part {
            val pad = (thick / 2 + 2).toInt(); val tail = (r * 0.08f).toInt() + pad
            val b = Bitmap.createBitmap(tail + (r * length).toInt() + pad, pad * 2 + 1, Bitmap.Config.ARGB_8888)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = col; strokeCap = Paint.Cap.ROUND; strokeWidth = thick }
            Canvas(b).drawLine(pad.toFloat(), pad + 0.5f, (b.width - pad).toFloat(), pad + 0.5f, p)
            return WfFace.hand(picture(b), binding, cx, cy, tail, pad)
        }
        return listOf(hand(WfFace.HOUR, 0.5f, width / 32f, color), hand(WfFace.MINUTE, 0.78f, width / 45f, color),
            hand(WfFace.SECOND, 0.85f, width / 130f, 0xFFFF7043.toInt()))
    }

    private fun picture(b: Bitmap): WfFace.Picture {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return WfFace.Picture(b.width, b.height, px)
    }
}
