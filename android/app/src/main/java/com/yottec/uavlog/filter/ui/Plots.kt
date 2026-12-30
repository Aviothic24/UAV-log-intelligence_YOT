// SPDX-License-Identifier: GPL-3.0-only
package com.yottec.uavlog.filter.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yottec.uavlog.Muted
import com.yottec.uavlog.PlotBg
import com.yottec.uavlog.filter.Line
import com.yottec.uavlog.filter.Spectrogram
import kotlin.math.*

/** dashed marks simulated data; logged data is always solid. */
class PlotLine(val name: String, val color: Color, val x: DoubleArray, val y: DoubleArray, val dashed: Boolean = false)
/** A mean position with its range, such as a tracked notch harmonic. */
class PlotMark(val mean: Double, val min: Double, val max: Double, val color: Color)

private fun label(v: Double) = if (abs(v) >= 100 || v == 0.0) "%.0f".format(v) else if (abs(v) >= 1) "%.1f".format(v) else "%.3g".format(v)

/**
 * One finger: the cursor follows while touching. Two fingers: pinch to zoom and drag to move. Double tap: reset.
 * A mostly vertical one finger drag is left to the page so that it can still scroll, unless [ownVertical].
 */
@Composable private fun Modifier.plotGestures(key: Any, ownVertical: Boolean, cursor: (Offset, IntSize) -> Unit,
                                              transform: (Offset, Float, Offset, IntSize) -> Unit, reset: () -> Unit): Modifier {
    val onCursor by rememberUpdatedState(cursor)
    val onTransform by rememberUpdatedState(transform)
    val onReset by rememberUpdatedState(reset)
    val owns by rememberUpdatedState(ownVertical)
    return pointerInput(key) {
        var lastTap = -1000L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val second = down.uptimeMillis - lastTap < 300
            if (second) onReset()
            onCursor(down.position, size)
            var mode = 0   // 0 undecided, 1 cursor, 2 two fingers
            while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2) {
                    mode = 2
                    onTransform(event.calculateCentroid(), event.calculateZoom(), event.calculatePan(), size)
                    event.changes.forEach { it.consume() }
                } else if (mode != 2) {
                    val p = pressed.first()
                    if (mode == 0) {
                        if (p.isConsumed) break   // the page is scrolling
                        val d = p.position - down.position
                        if (abs(d.x) > viewConfiguration.touchSlop && abs(d.x) >= abs(d.y)) mode = 1
                        else if (abs(d.y) > viewConfiguration.touchSlop) { if (owns) mode = 1 else break }
                    }
                    if (mode == 1) { onCursor(p.position, size); p.consume() }
                }
            }
            lastTap = if (mode == 0 && !second) down.uptimeMillis else -1000L
        }
    }
}

/** Line plot with labelled axes. Dense lines are reduced to a minimum and maximum per pixel column. */
@Composable fun LinePlot(state: PlotState, lines: List<PlotLine>, unit: String, xUnit: String, modifier: Modifier = Modifier,
                         full: Boolean = false, logX: Boolean = false, marks: List<PlotMark> = emptyList(),
                         selection: Pair<Double, Double>? = null) {
    val all = lines.filter { it.x.isNotEmpty() }
    if (all.isEmpty()) { Text("Nothing to plot", color = Muted); return }
    val fullLo = all.minOf { it.x.first() }.let { if (logX) max(it, 1.0) else it }
    val fullHi = max(all.maxOf { it.x.last() }, fullLo + 1e-6)
    fun t(v: Double) = if (logX) ln(max(v, 1e-9)) else v
    fun back(v: Double) = if (logX) exp(v) else v
    val span = t(fullHi) - t(fullLo)
    var from = state.view?.first ?: fullLo; var to = state.view?.second ?: fullHi
    if (from < fullLo || to > fullHi || !(to > from)) { from = fullLo; to = fullHi }
    var lo = Double.POSITIVE_INFINITY; var hi = Double.NEGATIVE_INFINITY
    for (l in all) for (i in l.x.indices) { val y = l.y[i]; if (l.x[i] in from..to && y.isFinite()) { if (y < lo) lo = y; if (y > hi) hi = y } }
    if (lo > hi) { lo = 0.0; hi = 1.0 }
    if (hi - lo < 1e-9) { lo -= 0.5; hi += 0.5 }
    fun setView(start: Double, width: Double) {
        val w = width.coerceIn(span / 2000, span); val a = start.coerceIn(t(fullLo), t(fullHi) - w)
        state.view = back(a) to back(a + w)
    }
    Column(modifier) {
        Text(unit, color = Muted, style = MaterialTheme.typography.labelSmall)
        Row(if (full) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(280.dp)) {
            Column(Modifier.width(40.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                for (k in 4 downTo 0) Text(label(lo + (hi - lo) * k / 4), color = Muted, style = MaterialTheme.typography.labelSmall)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().background(PlotBg).plotGestures(all.size to logX, full,
                cursor = { p, size -> state.cursor = back(t(from) + (p.x / size.width).coerceIn(0f, 1f) * (t(to) - t(from))) },
                transform = { centre, zoom, pan, size ->
                    val a = t(state.view?.first ?: fullLo); val w = t(state.view?.second ?: fullHi) - a
                    val at = a + w * (centre.x / size.width); val next = w / max(zoom, 0.01f)
                    setView(at - next * (centre.x / size.width) - pan.x / size.width * next, next)
                },
                reset = { state.view = null })) {
                val w = size.width; val h = size.height
                fun px(v: Double) = ((t(v) - t(from)) / (t(to) - t(from)) * w).toFloat()
                fun py(v: Double) = (h - (v - lo) / (hi - lo) * h).toFloat()
                clipRect {
                    for (k in 1..3) {
                        drawLine(Color.White.copy(alpha = .13f), Offset(0f, h * k / 4), Offset(w, h * k / 4), 1f)
                        drawLine(Color.White.copy(alpha = .13f), Offset(w * k / 4, 0f), Offset(w * k / 4, h), 1f)
                    }
                    selection?.let { (a, b) -> drawRect(Color(0x33FF6B2C), Offset(px(a), 0f), Size(max(px(b) - px(a), 1f), h)) }
                    for (m in marks) {
                        if (m.max > m.min) drawRect(m.color.copy(alpha = 0.12f), Offset(px(m.min), 0f), Size(max(px(m.max) - px(m.min), 1f), h))
                        drawLine(m.color.copy(alpha = 0.8f), Offset(px(m.mean), 0f), Offset(px(m.mean), h), 1.dp.toPx())
                    }
                    val columns = w.toInt().coerceAtLeast(1)
                    for (l in all) {
                        val path = Path(); var open = false; var column = -1; var mn = 0f; var mx = 0f
                        fun flush() {
                            if (column < 0) return
                            if (!open) path.moveTo(column.toFloat(), mn) else path.lineTo(column.toFloat(), mn)
                            if (mx != mn) path.lineTo(column.toFloat(), mx)
                            open = true
                        }
                        for (i in l.x.indices) {
                            if (l.x[i] < from || l.x[i] > to) continue
                            val y = l.y[i]
                            if (!y.isFinite()) continue
                            val c = px(l.x[i]).toInt().coerceIn(0, columns - 1); val v = py(y)
                            if (c != column) { flush(); column = c; mn = v; mx = v } else { mn = min(mn, v); mx = max(mx, v) }
                        }
                        flush()
                        drawPath(path, l.color, style = Stroke(1.5.dp.toPx(),
                            pathEffect = if (l.dashed) PathEffect.dashPathEffect(floatArrayOf(12f, 7f), 0f) else null))
                    }
                    state.cursor?.let { drawLine(Color.White, Offset(px(it), 0f), Offset(px(it), h), 1.dp.toPx()) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 40.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (k in 0..4) Text(label(back(t(from) + (t(to) - t(from)) * k / 4)), color = Muted, style = MaterialTheme.typography.labelSmall)
        }
        // One entry per trace, always present, so that the plot does not change size while the cursor moves
        val c = state.cursor
        Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (c == null) "Touch the graph to read values" else "Cursor: ${label(c)} $xUnit",
                style = MaterialTheme.typography.labelMedium)
            if (state.view != null) TextButton({ state.view = null }) { Text("Reset zoom") }
        }
        val entries = all.map { l ->
            val value = c?.takeIf { it >= l.x.first() && it <= l.x.last() }?.let { at ->
                var i = l.x.binarySearch(at); if (i < 0) i = -i - 1
                i = i.coerceIn(0, l.x.size - 1); if (i > 0 && at - l.x[i - 1] < l.x[i] - at) i--
                label(l.y[i])
            } ?: "–"
            Triple(l, value, if (l.dashed) "┅" else "━")
        }
        for (pair in entries.chunked(if (full || entries.size > 4) 2 else 1)) Row(Modifier.fillMaxWidth().background(PlotBg).padding(horizontal = 6.dp)) {
            for ((l, value, mark) in pair) Text("$mark ${l.name}: $value", Modifier.weight(1f), color = l.color,
                style = MaterialTheme.typography.labelSmall)
        }
    }
}

private val HEAT = listOf(Color(0xFF0D0887), Color(0xFF6A00A8), Color(0xFFB12A90), Color(0xFFE16462), Color(0xFFFCA636), Color(0xFFF0F921))

private fun heatColor(v: Double): Int {
    val x = v.coerceIn(0.0, 1.0) * (HEAT.size - 1)
    val i = x.toInt().coerceAtMost(HEAT.size - 2)
    return lerp(HEAT[i], HEAT[i + 1], (x - i).toFloat()).toArgb()
}

private class Picture(val bitmap: ImageBitmap, val lo: Double, val hi: Double)

/** Index of the column nearest to a time. */
private fun nearest(time: DoubleArray, at: Double): Int {
    var i = time.binarySearch(at); if (i < 0) i = -i - 1
    i = i.coerceIn(0, time.size - 1)
    return if (i > 0 && at - time[i - 1] < time[i] - at) i - 1 else i
}

private fun render(s: Spectrogram): Picture? {
    val columns = s.z.filterNotNull()
    if (columns.isEmpty() || s.time.size < 2) return null
    // Colour limits from a sample of the values, ignoring the extreme tails
    val sample = ArrayList<Double>()
    val step = max(1, columns.size * s.freq.size / 20000)
    var n = 0
    for (c in columns) for (v in c) { if (n % step == 0 && v.isFinite()) sample += v; n++ }
    if (sample.isEmpty()) return null
    sample.sort()
    val lo = sample[(sample.size * 0.05).toInt()]; val hi = max(sample[((sample.size - 1) * 0.998).toInt()], lo + 1e-9)
    val width = 900; val height = min(s.freq.size, 512)
    val from = s.time.first(); val to = s.time.last()
    val pixels = IntArray(width * height)
    for (x in 0 until width) {
        val column = s.z[nearest(s.time, from + (to - from) * x / (width - 1))] ?: continue
        for (y in 0 until height) {
            val a = y * column.size / height; val b = max(a + 1, (y + 1) * column.size / height)
            var v = Double.NEGATIVE_INFINITY
            for (k in a until b) if (column[k] > v) v = column[k]
            pixels[(height - 1 - y) * width + x] = heatColor((v - lo) / (hi - lo))
        }
    }
    return Picture(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap(), lo, hi)
}

/** Spectrogram over the whole log: time across, frequency up, with tracked notch frequencies drawn on top. */
@Composable fun Heatmap(state: PlotState, s: Spectrogram, unit: String, yScale: Double, yUnit: String,
                        overlays: List<Pair<Color, Line>>, selection: Pair<Double, Double>, modifier: Modifier = Modifier,
                        full: Boolean = false) {
    val image = remember(s) { render(s) }
    if (image == null) { Text("Not enough data for a spectrogram", color = Muted); return }
    val from = s.time.first(); val span = s.time.last() - from; val top = s.freq.last()
    // Visible part as fractions of the whole time and frequency range
    val (x0, x1) = state.view ?: (0.0 to 1.0)
    val (y0, y1) = state.viewY ?: (0.0 to 1.0)
    fun window(start: Double, width: Double): Pair<Double, Double> {
        val w = width.coerceIn(1.0 / 32, 1.0); val a = start.coerceIn(0.0, 1.0 - w); return a to a + w
    }
    Column(modifier) {
        Text("Frequency ($yUnit) against time (s). Colour: ${label(image.lo)} to ${label(image.hi)} $unit",
            color = Muted, style = MaterialTheme.typography.labelSmall)
        Row(if (full) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(360.dp)) {
            Column(Modifier.width(44.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                for (k in 4 downTo 0) Text(label((y0 + (y1 - y0) * k / 4) * top * yScale), color = Muted,
                    style = MaterialTheme.typography.labelSmall)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight().background(PlotBg).plotGestures(s.time.size, full,
                cursor = { p, size ->
                    state.cursor = from + span * (x0 + (p.x / size.width).coerceIn(0f, 1f) * (x1 - x0))
                    state.cursorY = top * (y1 - (p.y / size.height).coerceIn(0f, 1f) * (y1 - y0))
                },
                transform = { centre, zoom, pan, size ->
                    val (a0, a1) = state.view ?: (0.0 to 1.0); val (b0, b1) = state.viewY ?: (0.0 to 1.0)
                    val z = max(zoom, 0.01f); val fx = centre.x / size.width; val fy = 1 - centre.y / size.height
                    val w = (a1 - a0) / z; val h = (b1 - b0) / z
                    state.view = window(a0 + (a1 - a0) * fx - w * fx - pan.x / size.width * w, w)
                    state.viewY = window(b0 + (b1 - b0) * fy - h * fy + pan.y / size.height * h, h)
                },
                reset = { state.view = null; state.viewY = null })) {
                val w = size.width; val h = size.height
                fun px(t: Double) = (((t - from) / span - x0) / (x1 - x0) * w).toFloat()
                fun py(f: Double) = (h - (f / top - y0) / (y1 - y0) * h).toFloat()
                clipRect {
                    val bw = image.bitmap.width; val bh = image.bitmap.height
                    // Whole source pixels around the visible part, placed where exactly those pixels belong
                    val left = floor(x0 * bw).toInt(); val right = ceil(x1 * bw).toInt().coerceIn(left + 1, bw)
                    val upper = floor((1 - y1) * bh).toInt().coerceAtLeast(0); val lower = ceil((1 - y0) * bh).toInt().coerceIn(upper + 1, bh)
                    val dx = (left.toDouble() / bw - x0) / (x1 - x0) * w; val dw = (right - left).toDouble() / bw / (x1 - x0) * w
                    val dy = (upper.toDouble() / bh - (1 - y1)) / (y1 - y0) * h; val dh = (lower - upper).toDouble() / bh / (y1 - y0) * h
                    drawImage(image.bitmap, srcOffset = IntOffset(left, upper), srcSize = IntSize(right - left, lower - upper),
                        dstOffset = IntOffset(dx.roundToInt(), dy.roundToInt()), dstSize = IntSize(dw.roundToInt(), dh.roundToInt()))
                    for ((color, line) in overlays) {
                        val path = Path(); var open = false; var last = Int.MIN_VALUE
                        for (i in line.time.indices) {
                            val x = px(line.time[i]); val f = line.freq[i]
                            if (!f.isFinite() || x.toInt() == last) continue
                            last = x.toInt()
                            if (!open) path.moveTo(x, py(f)) else path.lineTo(x, py(f)); open = true
                        }
                        drawPath(path, color, style = Stroke(1.5.dp.toPx()))
                    }
                    for (t in listOf(selection.first, selection.second)) drawLine(Color.White, Offset(px(t), 0f), Offset(px(t), h), 1.dp.toPx())
                    state.cursor?.let { drawLine(Color.White, Offset(px(it), 0f), Offset(px(it), h), 1f) }
                    state.cursorY?.let { drawLine(Color.White, Offset(0f, py(it)), Offset(w, py(it)), 1f) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 44.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (k in 0..4) Text(label(from + span * (x0 + (x1 - x0) * k / 4)), color = Muted, style = MaterialTheme.typography.labelSmall)
        }
        val at = state.cursor; val f = state.cursorY
        val reading = if (at == null || f == null) "Touch the graph to read values" else {
            val column = s.z[nearest(s.time, at)]
            val bin = nearest(s.freq, f)
            "Time ${"%.2f".format(at)} s, ${label(f * yScale)} $yUnit: " + (column?.let { "${label(it[bin])} $unit" } ?: "logging gap")
        }
        Text(reading, style = MaterialTheme.typography.labelMedium)
        if (state.view != null) TextButton({ state.view = null; state.viewY = null }) { Text("Reset zoom") }
    }
}
