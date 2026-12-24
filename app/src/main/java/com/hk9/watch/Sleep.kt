package com.hk9.watch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val SleepColor = Color(0xFF7C7CFF)
val SleepDeep = Color(0xFF5048E5)
val SleepLight = Color(0xFF8FB4FF)
val SleepAwake = Color(0xFFFFB13D)

fun fmtMinutes(m: Int): String = if (m >= 60) "${m / 60}h ${"%02d".format(m % 60)}m" else "${m}m"

/** Today card: last night at a glance. Compact = one small card; full = big summary. */
@Composable
fun SleepCard(st: UiState, compact: Boolean = true, onClick: () -> Unit) {
    val nights = remember(st.sleep) { WatchState.nights(st.sleep) }
    val last = nights.firstOrNull()?.takeIf { System.currentTimeMillis() - it.end < 36 * 3600_000L }
    if (compact) { CompactSleep(last, onClick); return }
    Section("Sleep", modifier = Modifier.clickable(onClick = onClick)) {
        if (last == null) {
            Text("No sleep recorded for last night", fontWeight = FontWeight.SemiBold)
            Hint("Wear the watch in bed. Sleep shows here after the first sync in the morning.")
        } else {
            NightSummary(last)
        }
    }
}

/** Today page summary: one tile in the same style as the health tiles, with a small stage ring. */
@Composable
private fun CompactSleep(last: Night?, onClick: () -> Unit) {
    val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
    Row(Modifier.padding(horizontal = 14.dp, vertical = 5.dp)) {
        Tile(Modifier.fillMaxWidth(), onClick) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Bedtime, contentDescription = null, tint = SleepColor, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sleep", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (last != null) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(fmtMinutes(last.asleep), fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(6.dp))
                            Text("${tf.format(Date(last.start))} – ${tf.format(Date(last.end))}", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 5.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Dot(SleepDeep); Text(" Deep ${fmtMinutes(last.deep)}   ", fontSize = 12.sp)
                            Dot(SleepLight); Text(" Light ${fmtMinutes(last.light)}", fontSize = 12.sp)
                        }
                    } else {
                        Text("–", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        Text("Wear the watch to bed to see your night here", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (last != null) StageRing(last, Modifier.size(60.dp))
            }
        }
    }
}

@Composable
private fun Dot(color: Color) { Box(Modifier.size(8.dp).background(color, CircleShape)) }

/** Small ring: share of deep, light and awake time. */
@Composable
private fun StageRing(n: Night, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Canvas(modifier) {
        val total = (n.deep + n.light + n.awake).coerceAtLeast(1).toFloat()
        val stroke = size.minDimension * 0.16f
        val inset = stroke / 2
        val arcSize = Size(size.width - stroke, size.height - stroke)
        val style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Butt)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = style)
        var startA = -90f
        for ((mins, color) in listOf(n.deep to SleepDeep, n.light to SleepLight, n.awake to SleepAwake)) {
            val sweep = mins / total * 360f
            if (sweep > 0f) drawArc(color, startA, (sweep - 2f).coerceAtLeast(1f), false, Offset(inset, inset), arcSize, style = style)
            startA += sweep
        }
    }
}

@Composable
private fun NightSummary(n: Night) {
    val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
    Row(verticalAlignment = Alignment.Bottom) {
        Text(fmtMinutes(n.asleep), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = SleepColor)
        Spacer(Modifier.width(10.dp))
        Text("asleep · ${tf.format(Date(n.start))} – ${tf.format(Date(n.end))}",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 6.dp))
    }
    Spacer(Modifier.height(10.dp))
    SleepStages(n, Modifier.fillMaxWidth().height(34.dp))
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        StageLegend("Deep", n.deep, SleepDeep)
        StageLegend("Light", n.light, SleepLight)
        StageLegend("Awake", n.awake, SleepAwake)
    }
}

@Composable
private fun StageLegend(label: String, minutes: Int, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Column {
            Text(fmtMinutes(minutes), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Timeline of the night: deep stages low, light in the middle, awake on top, like Huawei/Samsung. */
@Composable
fun SleepStages(n: Night, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    Canvas(modifier) {
        val total = (n.end - n.start).coerceAtLeast(60_000L).toFloat()
        val rowH = size.height / 3f
        drawRoundRect(track, cornerRadius = CornerRadius(8f, 8f))
        // gaps inside the night = awake
        var lastEnd = n.start
        for (s in n.segs.sortedBy { it.start }) {
            if (s.start > lastEnd) {
                val x = (lastEnd - n.start) / total * size.width
                val w = (s.start - lastEnd) / total * size.width
                drawRoundRect(SleepAwake, Offset(x, 0f), Size(w.coerceAtLeast(2f), rowH), CornerRadius(4f, 4f))
            }
            val x = (s.start - n.start) / total * size.width
            val w = (s.minutes * 60_000L) / total * size.width
            val (color, row) = when (s.kind) { 2 -> SleepDeep to 2; 1 -> SleepLight to 1; else -> SleepAwake to 0 }
            drawRoundRect(color, Offset(x, row * rowH), Size(w.coerceAtLeast(2f), rowH), CornerRadius(4f, 4f))
            lastEnd = maxOf(lastEnd, s.end)
        }
    }
}

/** Health page → Sleep tab. */
@Composable
fun SleepDetail(st: UiState) {
    val nights = remember(st.sleep) { WatchState.nights(st.sleep) }
    val df = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    if (nights.isEmpty()) {
        Section {
            Text("No sleep data yet", fontWeight = FontWeight.SemiBold)
            Hint("Wear the watch to bed with sleep tracking on. In the morning open the app (or press Refresh) and your night shows here: deep, light and awake time.")
        }
        return
    }
    val last = nights.first()
    Section("Last night · ${df.format(Date(last.end))}") { NightSummary(last) }

    // Last 7 nights
    val week = nights.take(7).reversed()
    Section("Last ${week.size} nights") {
        BarChart(
            week.map { it.asleep / 60f }, SleepColor,
            labels = week.map { SimpleDateFormat("EEE", Locale.getDefault()).format(Date(it.end)) },
            highlight = week.lastIndex
        )
        val avg = week.map { it.asleep }.average().toInt()
        val avgDeep = week.map { it.deep }.average().toInt()
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(fmtMinutes(avg), fontWeight = FontWeight.SemiBold)
                Text("average sleep", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(fmtMinutes(avgDeep), fontWeight = FontWeight.SemiBold, color = SleepDeep)
                Text("average deep sleep", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    Section("All nights") {
        val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
        var shown by remember { mutableIntStateOf(30) }
        for (n in nights.take(shown)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(df.format(Date(n.end)), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("${tf.format(Date(n.start))} – ${tf.format(Date(n.end))} · deep ${fmtMinutes(n.deep)}",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(fmtMinutes(n.asleep), fontWeight = FontWeight.SemiBold, color = SleepColor)
            }
        }
        if (nights.size > shown) TextButton(onClick = { shown += 30 }) { Text("Show older nights") }
    }
    Hint("Sleep stages are the watch's own estimate, not a medical sleep test.",
        modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
}
