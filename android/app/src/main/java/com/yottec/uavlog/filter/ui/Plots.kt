// SPDX-License-Identifier: GPL-3.0-only
package com.yottec.uavlog.filter.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import com.yottec.uavlog.Panel
import com.yottec.uavlog.filter.Line
import com.yottec.uavlog.filter.Spectrogram
import kotlin.math.*

class PlotLine(val name: String, val color: Color, val x: DoubleArray, val y: DoubleArray)
/** A mean position with its range, such as a tracked notch harmonic. */
class PlotMark(val mean: Double, val min: Double, val max: Double, val color: Color)

private fun label(v: Double) = if (abs(v) >= 100 || v == 0.0) "%.0f".format(v) else if (abs(v) >= 1) "%.1f".format(v) else "%.3g".format(v)

/** Line plot with zoom, pan and a tap cursor. Dense lines are reduced to a minimum and maximum per pixel column. */
@Composable fun LinePlot(lines: List<PlotLine>, unit: String, xUnit: String, modifier: Modifier = Modifier, logX: Boolean = false,
                         marks: List<PlotMark> = emptyList(), selection: Pair<Double, Double>? = null, controls: Boolean = true) {
    val all = lines.filter { it.x.isNotEmpty() }
    if (all.isEmpty()) { Text("Nothing to plot", color = Muted); return }
    val fullLo = all.minOf { it.x.first() }.let { if (logX) max(it, 1.0) else it }
    val fullHi = max(all.maxOf { it.x.last() }, fullLo + 1e-6)
    var view by remember(fullLo, fullHi, logX) { mutableStateOf(fullLo to fullHi) }
    var cursor by remember(fullLo, fullHi, logX) { mutableStateOf<Double?>(null) }
    fun t(v: Double) = if (logX) ln(max(v, 1e-9)) else v
    fun back(v: Double) = if (logX) exp(v) else v
    fun setView(lo: Double, width: Double) {
        val w = min(width, t(fullHi) - t(fullLo)); val a = lo.coerceIn(t(fullLo), t(fullHi) - w)
        view = back(a) to back(a + w)
    }
    val (from, to) = view
    var lo = Double.POSITIVE_INFINITY; var hi = Double.NEGATIVE_INFINITY
    for (l in all) for (i in l.x.indices) { val y = l.y[i]; if (l.x[i] in from..to && !y.isNaN() && !y.isInfinite()) { if (y < lo) lo = y; if (y > hi) hi = y } }
    if (lo > hi) { lo = 0.0; hi = 1.0 }
    if (hi - lo < 1e-9) { lo -= 0.5; hi += 0.5 }
    Column(modifier) {
        val readout = cursor?.let { c ->
            "  |  ${label(c)} $xUnit: " + all.joinToString("  ") { l ->
                var i = l.x.binarySearch(c); if (i < 0) i = -i - 1
                i = i.coerceIn(0, l.x.size - 1); if (i > 0 && c - l.x[i - 1] < l.x[i] - c) i--
                "${l.name} ${label(l.y[i])}"
            }
        } ?: ""
        Text("$unit  [${label(lo)} … ${label(hi)}]$readout", color = Muted, style = MaterialTheme.typography.labelSmall)
        Canvas(Modifier.fillMaxWidth().weight(1f).background(Panel)
            .pointerInput(fullLo, fullHi, logX) { detectTapGestures { p -> cursor = back(t(view.first) + (p.x / size.width) * (t(view.second) - t(view.first))) } }
            .pointerInput(fullLo, fullHi, logX) { detectHorizontalDragGestures { change, dx ->
                change.consume(); val w = t(view.second) - t(view.first); setView(t(view.first) - dx / size.width * w, w) } }) {
            val w = size.width; val h = size.height
            fun px(v: Double) = ((t(v) - t(from)) / (t(to) - t(from)) * w).toFloat()
            fun py(v: Double) = (h - (v - lo) / (hi - lo) * h).toFloat()
            clipRect {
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
                        if (y.isNaN() || y.isInfinite()) continue
                        val c = px(l.x[i]).toInt().coerceIn(0, columns - 1); val v = py(y)
                        if (c != column) { flush(); column = c; mn = v; mx = v } else { mn = min(mn, v); mx = max(mx, v) }
                    }
                    flush()
                    drawPath(path, l.color, style = Stroke(1.5.dp.toPx()))
                }
                cursor?.let { drawLine(Color.White, Offset(px(it), 0f), Offset(px(it), h), 1.dp.toPx()) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (k in 0..4) Text(label(back(t(from) + (t(to) - t(from)) * k / 4)), color = Muted, style = MaterialTheme.typography.labelSmall)
        }
        if (controls) Row {
            for ((name, factor) in listOf("Zoom +" to 0.5, "Zoom −" to 2.0)) TextButton({
                val w = t(to) - t(from); setView(t(from) + w * (1 - factor) / 2, w * factor) }) { Text(name) }
            TextButton({ view = fullLo to fullHi }) { Text("All") }
        }
    }
}

private val HEAT = listOf(Color(0xFF0D0887), Color(0xFF6A00A8), Color(0xFFB12A90), Color(0xFFE16462), Color(0xFFFCA636), Color(0xFFF0F921))

private fun heatColor(v: Double): Int {
    val x = v.coerceIn(0.0, 1.0) * (HEAT.size - 1)
    val i = x.toInt().coerceAtMost(HEAT.size - 2)
    return lerp(HEAT[i], HEAT[i + 1], (x - i).toFloat()).toArgb()
}

private class Image(val bitmap: ImageBitmap, val lo: Double, val hi: Double)

private fun render(s: Spectrogram): Image? {
    val columns = s.z.filterNotNull()
    if (columns.isEmpty() || s.time.size < 2) return null
    // Colour limits from a sample of the values, ignoring the extreme tails
    val sample = ArrayList<Double>()
    val step = max(1, columns.size * s.freq.size / 20000)
    var n = 0
    for (c in columns) for (v in c) { if (n % step == 0 && !v.isNaN() && !v.isInfinite()) sample += v; n++ }
    if (sample.isEmpty()) return null
    sample.sort()
    val lo = sample[(sample.size * 0.05).toInt()]; val hi = max(sample[((sample.size - 1) * 0.998).toInt()], lo + 1e-9)
    val width = 900; val height = min(s.freq.size, 512)
    val from = s.time.first(); val to = s.time.last()
    val pixels = IntArray(width * height)
    var i = 0
    for (x in 0 until width) {
        val at = from + (to - from) * x / (width - 1)
        while (i < s.time.size - 1 && abs(s.time[i + 1] - at) <= abs(s.time[i] - at)) i++
        val column = s.z[i] ?: continue
        for (y in 0 until height) {
            val a = y * column.size / height; val b = max(a + 1, (y + 1) * column.size / height)
            var v = Double.NEGATIVE_INFINITY
            for (k in a until b) if (column[k] > v) v = column[k]
            pixels[(height - 1 - y) * width + x] = heatColor((v - lo) / (hi - lo))
        }
    }
    return Image(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap(), lo, hi)
}

/** Spectrogram over the whole log, with tracked notch frequencies drawn on top. */
@Composable fun Heatmap(s: Spectrogram, unit: String, xScale: Double, frequencyUnit: String, overlays: List<Pair<Color, Line>>,
                        selection: Pair<Double, Double>, modifier: Modifier = Modifier) {
    val image = remember(s) { render(s) }
    if (image == null) { Text("Not enough data for a spectrogram", color = Muted); return }
    val from = s.time.first(); val to = s.time.last(); val top = s.freq.last()
    var zoom by remember(s) { mutableStateOf(1) }
    Column(modifier) {
        Text("${label(top * xScale / zoom)} $frequencyUnit at the top. Colour: ${label(image.lo)} to ${label(image.hi)} $unit",
            color = Muted, style = MaterialTheme.typography.labelSmall)
        Canvas(Modifier.fillMaxWidth().weight(1f).background(Panel)) {
            val w = size.width; val h = size.height
            fun px(t: Double) = ((t - from) / (to - from) * w).toFloat()
            fun py(f: Double) = (h - f / (top / zoom) * h).toFloat()
            clipRect {
                val source = image.bitmap.height / zoom
                drawImage(image.bitmap, srcOffset = IntOffset(0, image.bitmap.height - source),
                    srcSize = IntSize(image.bitmap.width, source), dstSize = IntSize(w.toInt(), h.toInt()))
                for ((color, line) in overlays) {
                    val path = Path(); var open = false; var last = -1
                    for (i in line.time.indices) {
                        val x = px(line.time[i]); val f = line.freq[i]
                        if (f.isNaN() || x.toInt() == last) continue
                        last = x.toInt()
                        if (!open) path.moveTo(x, py(f)) else path.lineTo(x, py(f)); open = true
                    }
                    drawPath(path, color, style = Stroke(1.5.dp.toPx()))
                }
                for (t in listOf(selection.first, selection.second)) drawLine(Color.White, Offset(px(t), 0f), Offset(px(t), h), 1.dp.toPx())
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (k in 0..4) Text("${label(from + (to - from) * k / 4)} s", color = Muted, style = MaterialTheme.typography.labelSmall)
        }
        Row {
            TextButton({ zoom = min(zoom * 2, 16) }) { Text("Zoom +") }
            TextButton({ zoom = max(zoom / 2, 1) }) { Text("Zoom −") }
        }
    }
}
