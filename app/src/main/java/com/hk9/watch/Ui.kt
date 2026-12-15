package com.hk9.watch

import android.app.TimePickerDialog
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------- colours ----------------

val Good = Color(0xFF34C77B)
val Warn = Color(0xFFFFB13D)
val Bad = Color(0xFFFF4D5E)
val HeartColor = Color(0xFFFF4D5E)
val OxygenColor = Color(0xFF3DB8FF)
val PressureColor = Color(0xFFB07CFF)
val RingMove = Color(0xFFFF3B6B)
val RingDistance = Color(0xFF9BE15D)
val RingEnergy = Color(0xFF2FD3E8)

data class AccentOption(val name: String, val color: Color)

val ACCENTS = listOf(
    AccentOption("Ice", Color(0xFF4FC3F7)),
    AccentOption("Lime", Color(0xFF9BE15D)),
    AccentOption("Ember", Color(0xFFFF8A3D)),
    AccentOption("Violet", Color(0xFFB388FF)),
    AccentOption("Rose", Color(0xFFFF5C8A)),
)

val THEMES = listOf("Follow phone", "Dark sporty", "Clean light", "AMOLED black")

/** Live theme choice, so changes in Settings apply instantly. */
object ThemeState {
    var mode by mutableIntStateOf(1)
    var accent by mutableIntStateOf(0)
}

/** The accent colour of the current theme. */
val Accent: Color @Composable get() = MaterialTheme.colorScheme.primary

private fun onAccent(c: Color): Color =
    if (c.red * 0.299f + c.green * 0.587f + c.blue * 0.114f > 0.6f) Color(0xFF0B0D10) else Color.White

private fun darkScheme(accent: Color, amoled: Boolean): ColorScheme = darkColorScheme(
    primary = accent,
    onPrimary = onAccent(accent),
    secondary = accent,
    background = if (amoled) Color.Black else Color(0xFF0E1014),
    surface = if (amoled) Color.Black else Color(0xFF0E1014),
    surfaceVariant = if (amoled) Color(0xFF111214) else Color(0xFF191C22),
    surfaceContainer = if (amoled) Color(0xFF0A0A0B) else Color(0xFF14171C),
    surfaceContainerHigh = if (amoled) Color(0xFF1A1B1E) else Color(0xFF232730),
    onSurface = Color(0xFFF2F4F7),
    onSurfaceVariant = Color(0xFF9AA3AF),
    outline = Color(0xFF3A404A),
    outlineVariant = Color(0xFF2A2F37),
)

private fun lightScheme(accent: Color): ColorScheme {
    // Light backgrounds need a deeper version of bright accents to stay readable.
    val deep = Color(accent.red * 0.72f, accent.green * 0.72f, accent.blue * 0.72f)
    return lightColorScheme(
        primary = deep,
        onPrimary = Color.White,
        secondary = deep,
        background = Color(0xFFF3F4F7),
        surface = Color(0xFFF3F4F7),
        surfaceVariant = Color.White,
        surfaceContainer = Color.White,
        surfaceContainerHigh = Color(0xFFE9EBF0),
        onSurface = Color(0xFF14171C),
        onSurfaceVariant = Color(0xFF5D6673),
        outline = Color(0xFFC9CED6),
        outlineVariant = Color(0xFFE1E4EA),
    )
}

/** True when the current theme is a light one (for drawing). */
val isLight: Boolean @Composable get() = MaterialTheme.colorScheme.background.red > 0.5f

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val accent = ACCENTS[ThemeState.accent.coerceIn(0, ACCENTS.lastIndex)].color
    val systemDark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when (ThemeState.mode) {
        0 -> if (Build.VERSION.SDK_INT >= 31) {
            if (systemDark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        } else if (systemDark) darkScheme(accent, false) else lightScheme(accent)
        2 -> lightScheme(accent)
        3 -> darkScheme(accent, true)
        else -> darkScheme(accent, false)
    }
    // Status bar and navigation bar follow the app theme: dark icons on the light theme, light icons
    // on dark themes (on the light theme the clock and battery icons used to be invisible).
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        val bg = scheme.background
        val lightBars = bg.luminance() > 0.5f
        androidx.compose.runtime.SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            window.statusBarColor = bg.toArgb()
            window.navigationBarColor = bg.toArgb()
            val ctl = androidx.core.view.WindowCompat.getInsetsController(window, view)
            ctl.isAppearanceLightStatusBars = lightBars
            ctl.isAppearanceLightNavigationBars = lightBars
        }
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

// ---------------- building blocks ----------------

@Composable
fun ScreenTitle(text: String, sub: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (sub != null) Text(sub.uppercase(), fontSize = 11.sp, letterSpacing = 1.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
            Text(text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        trailing?.invoke()
    }
}

/** Title bar for a sub-page, with a back arrow. */
@Composable
fun PageTitle(text: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Text(text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Section(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)) {
        if (title != null) Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp, top = 4.dp))
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

/** A rounded tile (used in grids). */
@Composable
fun Tile(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(12.dp)
    Column(m, verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

/** Circle with an icon in it, coloured softly. */
@Composable
fun IconBadge(icon: ImageVector, tint: Color, size: Int = 32) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size((size * 0.55f).dp))
    }
}

/** Settings-style row that opens a page. */
@Composable
fun NavRow(icon: ImageVector, tint: Color, title: String, sub: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, tint)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (sub != null) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, sub: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label)
            if (sub != null) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun TimeRow(label: String, minutes: Int, enabled: Boolean = true, onChange: (Int) -> Unit) {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) {
            TimePickerDialog(ctx, { _, h, m -> onChange(h * 60 + m) }, minutes / 60, minutes % 60, true).show()
        }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f))
        Text(hhmm(minutes), color = if (enabled) Accent else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Stat(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = color)
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Hint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, modifier: Modifier = Modifier) =
    Text(text, fontSize = 12.sp, color = color, lineHeight = 16.sp, modifier = modifier)

@Composable
fun Gap(w: Int = 8) = Spacer(Modifier.width(w.dp))

@Composable
fun VGap(h: Int = 8) = Spacer(Modifier.height(h.dp))

fun hhmm(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

// ---------------- charts ----------------

/** Activity rings: each value is 0..1+ of its goal. */
@Composable
fun Rings(values: List<Float>, colors: List<Color>, modifier: Modifier = Modifier, strokeDp: Int = 16) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Canvas(modifier) {
        val stroke = strokeDp.dp.toPx()
        val gap = stroke * 0.22f
        values.forEachIndexed { i, v ->
            val inset = stroke / 2 + i * (stroke + gap)
            val sz = Size(size.width - inset * 2, size.height - inset * 2)
            if (sz.width <= 0f) return@forEachIndexed
            val tl = Offset(inset, inset)
            drawArc(track, 0f, 360f, false, tl, sz, style = Stroke(stroke))
            val sweep = 360f * v.coerceIn(0f, 1f)
            if (v > 0f) drawArc(colors[i], -90f, sweep.coerceAtLeast(1f), false, tl, sz,
                style = Stroke(stroke, cap = StrokeCap.Round))
            // A second lap shows when a goal is beaten.
            if (v > 1f) drawArc(colors[i].copy(alpha = 0.55f), -90f, 360f * (v - 1f).coerceAtMost(1f), false, tl, sz,
                style = Stroke(stroke * 0.6f, cap = StrokeCap.Round))
        }
    }
}

/** Simple bar chart. Highlights the bar at [highlight]. With [valueText], tap or slide to read a bar. */
@Composable
fun BarChart(values: List<Float>, color: Color, modifier: Modifier = Modifier, labels: List<String> = emptyList(),
             highlight: Int = -1, goal: Float? = null, valueText: ((Int) -> String)? = null) {
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    var picked by remember(values) { mutableIntStateOf(-1) }
    Column(modifier) {
        if (valueText != null) ChartReadout(values.indices.contains(picked), if (values.indices.contains(picked)) valueText(picked) else "", color)
        Canvas(Modifier.fillMaxWidth().height(110.dp).chartTouch(valueText != null, values) { f ->
            if (values.isNotEmpty()) picked = (f * values.size).toInt().coerceIn(0, values.lastIndex)
        }) {
            val max = maxOf(values.maxOrNull() ?: 0f, goal ?: 0f, 1f)
            val n = values.size.coerceAtLeast(1)
            val slot = size.width / n
            val barW = (slot * 0.62f).coerceAtMost(28.dp.toPx())
            val r = CornerRadius(barW / 2, barW / 2)
            values.forEachIndexed { i, v ->
                val x = i * slot + (slot - barW) / 2
                drawRoundRect(faint, Offset(x, 0f), Size(barW, size.height), r)
                val h = size.height * (v / max)
                if (v > 0f) drawRoundRect(
                    if (i == picked || (picked == -1 && (highlight == -1 || i == highlight))) color else color.copy(alpha = 0.55f),
                    Offset(x, size.height - h), Size(barW, h.coerceAtLeast(barW)), r
                )
            }
            if (goal != null && goal > 0f) {
                val y = size.height * (1 - goal / max)
                var x = 0f
                while (x < size.width) {
                    drawLine(labelColor.copy(alpha = 0.6f), Offset(x, y), Offset(x + 8f, y), 2f); x += 16f
                }
            }
        }
        if (labels.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            labels.forEach { Text(it, Modifier.weight(1f), fontSize = 10.sp, color = labelColor,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
    }
}

/** The line above a chart: the value you tapped, or how to see one. */
@Composable
private fun ChartReadout(on: Boolean, text: String, color: Color) =
    Text(if (on) text else "Tap the chart to see a value", fontSize = 13.sp,
        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        color = if (on) color else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))

/** Tap or slide sideways on a chart; [onX] gets the place as 0..1 from left to right. */
private fun Modifier.chartTouch(on: Boolean, key: Any?, onX: (Float) -> Unit): Modifier = if (!on) this else this
    .pointerInput(key) { detectTapGestures { onX((it.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)) } }
    .pointerInput(key) { detectHorizontalDragGestures { change, _ -> onX((change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)) } }

/**
 * Dots joined by a line, x in 0..xMax (hours of a day). [second] = a second value for each point
 * (lower blood pressure). [band] = shaded usual range. With [valueText], tap or slide to read a point.
 */
@Composable
fun LineChart(points: List<Pair<Float, Int>>, color: Color, modifier: Modifier = Modifier, xMax: Float = 24f,
              xLabels: List<String> = listOf("00", "06", "12", "18", "24"), second: List<Int?>? = null,
              band: IntRange? = null, valueText: ((Int) -> String)? = null) {
    val grid = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    var picked by remember(points) { mutableIntStateOf(-1) }
    Column(modifier) {
        if (valueText != null) ChartReadout(points.indices.contains(picked), if (points.indices.contains(picked)) valueText(picked) else "", color)
        Canvas(Modifier.fillMaxWidth().height(if (second != null) 150.dp else 120.dp).chartTouch(valueText != null, points) { f ->
            picked = points.indices.minByOrNull { kotlin.math.abs(points[it].first - f * xMax) } ?: -1
        }) {
            for (k in 0..4) {
                val y = size.height * k / 4
                drawLine(grid, Offset(0f, y), Offset(size.width, y), 2f)
            }
            if (points.isEmpty()) return@Canvas
            val all = points.map { it.second } + second.orEmpty().filterNotNull() + (band?.let { listOf(it.first, it.last) } ?: emptyList())
            val lo = all.min() - 5
            val hi = all.max() + 5
            val span = (hi - lo).coerceAtLeast(1).toFloat()
            fun pos(p: Pair<Float, Int>) = Offset(size.width * (p.first / xMax).coerceIn(0f, 1f),
                size.height * (1 - (p.second - lo) / span))
            if (band != null) {
                val top = pos(0f to band.last).y
                drawRect(color.copy(alpha = 0.12f), Offset(0f, top), Size(size.width, (pos(0f to band.first).y - top).coerceAtLeast(3f)))
            }
            if (points.indices.contains(picked)) pos(points[picked]).x.let { x ->
                drawLine(labelColor.copy(alpha = 0.6f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            }
            if (second != null) {
                val low = points.mapIndexedNotNull { i, p -> second.getOrNull(i)?.let { pos(p.first to it) } }
                for (i in 1 until low.size) drawLine(color.copy(alpha = 0.4f), low[i - 1], low[i], 2.dp.toPx(), cap = StrokeCap.Round)
                low.forEach { drawCircle(color.copy(alpha = 0.6f), 3.dp.toPx(), it) }
            }
            for (i in 1 until points.size) {
                drawLine(color.copy(alpha = 0.75f), pos(points[i - 1]), pos(points[i]), 2.dp.toPx(), cap = StrokeCap.Round)
            }
            points.forEachIndexed { i, p -> drawCircle(color, if (i == picked) 6.dp.toPx() else 3.5.dp.toPx(), pos(p)) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            xLabels.forEach { Text(it, fontSize = 10.sp, color = labelColor) }
        }
    }
}

/** Small coloured pill. */
@Composable
fun Pill(text: String, color: Color) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f))
            .padding(horizontal = 10.dp, vertical = 4.dp))
}
