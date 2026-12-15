package com.hk9.watch

import androidx.compose.ui.graphics.Color

/**
 * Colour labels for readings, using common adult reference ranges (resting values).
 * They only label a value – every value is always shown, however unusual, because it may be real.
 * Watch readings are estimates, not medical measurements.
 */
object Ranges {
    data class Label(val text: String, val color: Color)

    private val Low = Color(0xFF4DA3FF)

    /** Resting heart rate. Exercise raises it, so "High" after a walk is normal. */
    fun heart(bpm: Int?): Label? = when {
        bpm == null || bpm <= 0 -> null
        bpm < 40 -> Label("Very low", Bad)
        bpm < 60 -> Label("Low", Low)
        bpm <= 100 -> Label("Normal", Good)
        bpm <= 120 -> Label("High", Warn)
        else -> Label("Very high", Bad)
    }

    fun oxygen(pct: Int?): Label? = when {
        pct == null || pct <= 0 -> null
        pct >= 95 -> Label("Normal", Good)
        pct >= 90 -> Label("Low", Warn)
        else -> Label("Very low", Bad)
    }

    /** Blood pressure "120/80". Uses the higher category of the two numbers. */
    fun pressure(bp: String?): Label? {
        val sys = bp?.substringBefore('/')?.trim()?.toIntOrNull() ?: return null
        val dia = bp.substringAfter('/').trim().toIntOrNull() ?: return null
        return when {
            sys >= 180 || dia >= 120 -> Label("Very high", Bad)
            sys >= 140 || dia >= 90 -> Label("High", Bad)
            sys >= 130 || dia >= 80 -> Label("Raised", Warn)
            sys >= 120 -> Label("Elevated", Warn)
            sys < 90 || dia < 60 -> Label("Low", Low)
            else -> Label("Normal", Good)
        }
    }

    /** Label for a history row of the given metric (1 heart, 2 oxygen, 3 pressure). */
    fun forMetric(metric: Int, s: Sample): Label? = when (metric) {
        1 -> heart(s.bpm); 2 -> oxygen(s.spo2); 3 -> pressure(s.bp); else -> null
    }
}
