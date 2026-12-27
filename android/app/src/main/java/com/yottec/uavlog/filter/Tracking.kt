// SPDX-License-Identifier: GPL-3.0-only
// Ported from ArduPilot WebTools FilterReview (commit 3e58f09). See NOTICE.md in this folder.
package com.yottec.uavlog.filter

import kotlin.math.*

/** Tracked centre frequency over time, one line per source. */
class Line(val time: DoubleArray, val freq: DoubleArray)

/** Source of a notch centre frequency. `bind` lines the source up with the FFT window times. */
abstract class Target(val mode: Int, val name: String) {
    abstract fun hasData(p: NotchParams, version: Int): Boolean
    abstract fun bind(times: DoubleArray): (index: Int, p: NotchParams, version: Int) -> DoubleArray?
    abstract fun lines(p: NotchParams, version: Int): List<Line>
}

fun linearInterp(values: DoubleArray, index: DoubleArray, query: DoubleArray): DoubleArray {
    val last = index.size - 1; var k = 0
    return DoubleArray(query.size) { i ->
        val q = query[i]
        var out = Double.NaN
        if (last < 0) Unit else if (q <= index[0]) out = values[0] else if (q >= index[last]) out = values[last] else {
            while (k < last) {
                if (q < index[k + 1]) { out = values[k] + (values[k + 1] - values[k]) * ((q - index[k]) / (index[k + 1] - index[k])); break }
                k++
            }
        }
        out
    }
}

private fun flat(f: Double, from: Double, to: Double) = listOf(Line(doubleArrayOf(from, to), doubleArrayOf(f, f)))

class StaticTarget(private val from: Double, private val to: Double) : Target(0, "Static") {
    private fun value(p: NotchParams, v: Int) = if (v >= 2) abs(p.freq) else p.freq
    override fun hasData(p: NotchParams, version: Int) = true
    override fun bind(times: DoubleArray): (Int, NotchParams, Int) -> DoubleArray? = { _, p, v -> doubleArrayOf(value(p, v)) }
    override fun lines(p: NotchParams, version: Int) = flat(value(p, version), from, to)
}

class RpmTarget(log: LogData, number: Int, mode: Int) : Target(mode, "RPM$number") {
    private val time = log.series("rpm${number - 1}.t")
    private val rpm = log.series("rpm${number - 1}.v")?.copyOf()?.also { v ->
        log.series("rpm${number - 1}.h")?.let { h -> for (i in h.indices) if (h[i] == 0.0) v[i] = -1.0 } }
    private fun value(p: NotchParams, version: Int, r: Double): Double {
        if (p.ref == 0.0) return p.freq
        val f = r * p.ref * (1.0 / 60.0)
        return if (version >= 2) (if (r > 0) abs(f) else 0.0) else (if (r > 0) max(p.freq, f) else p.freq)
    }
    override fun hasData(p: NotchParams, version: Int) = time != null && rpm != null
    override fun bind(times: DoubleArray): (Int, NotchParams, Int) -> DoubleArray? {
        val x = if (time != null && rpm != null) linearInterp(rpm, time, times) else null
        return { i, p, v -> x?.let { doubleArrayOf(value(p, v, it[i])) } }
    }
    override fun lines(p: NotchParams, version: Int): List<Line> {
        if (time == null || rpm == null) return emptyList()
        if (p.ref == 0.0) return flat(p.freq, time.first(), time.last())
        return listOf(Line(time, DoubleArray(rpm.size) { value(p, version, rpm[it]) }))
    }
}

private fun masked(mask: Int, i: Int) = mask != 0 && mask and (1 shl i) == 0

class EscTarget(log: LogData) : Target(3, "ESC") {
    private val sources: List<Line?> = List(32) { i ->
        val t = log.series("esc$i.t"); val rpm = log.series("esc$i.v")
        if (t != null && rpm != null) Line(t, DoubleArray(rpm.size) { rpm[it] * (1.0 / 60.0) }) else null
    }.dropLastWhile { it == null }
    private fun value(p: NotchParams, version: Int, f: Double) = if (p.ref == 0.0) p.freq else if (version >= 2) abs(f) else max(f, p.freq)
    override fun hasData(p: NotchParams, version: Int) = sources.isNotEmpty()
    override fun bind(times: DoubleArray): (Int, NotchParams, Int) -> DoubleArray? {
        val x = sources.map { s -> s?.let { linearInterp(it.freq, it.time, times) } }
        return bound@{ i, p, v ->
            if (x.isEmpty()) return@bound null
            if (p.perSource) x.indices.filter { x[it] != null && !masked(p.escMask, it) }.map { value(p, v, x[it]!![i]) }.toDoubleArray()
            else {
                var sum = 0.0; var count = 0
                for (j in x.indices) { val s = x[j] ?: continue; if (!masked(p.escMask, j)) { sum += s[i]; count++ } }
                if (count == 0) null else doubleArrayOf(value(p, v, (sum / count) * p.ref))
            }
        }
    }
    /** Average over ESCs, emitted each time every live ESC has reported once. */
    private fun average(mask: Int): Line {
        class Msg(val t: Double, val f: Double, val i: Int)
        val all = ArrayList<Msg>()
        sources.forEachIndexed { i, s -> if (s != null) for (j in s.time.indices) all += Msg(s.time[j], s.freq[j], i) }
        all.sortBy { it.t }
        val n = sources.size; val freq = arrayOfNulls<Double>(n); val time = arrayOfNulls<Double>(n)
        val outT = ArrayList<Double>(); val outF = ArrayList<Double>()
        for (m in all) {
            if (masked(mask, m.i)) continue
            freq[m.i] = m.f; time[m.i] = m.t
            for (j in 0 until n) { val tj = time[j]; if (!masked(mask, j) && j != m.i && tj != null && m.t - tj > 1) { time[j] = null; freq[j] = null } }
            var expected = 0; var count = 0; var sum = 0.0
            for (j in 0 until n) { if (masked(mask, j)) continue; freq[j]?.let { count++; sum += it }; if (time[j] != null) expected++ }
            if (count > 0 && count == expected) { outF += sum / count; outT += m.t; for (j in 0 until n) if (!masked(mask, j)) freq[j] = null }
        }
        return Line(outT.toDoubleArray(), outF.toDoubleArray())
    }
    override fun lines(p: NotchParams, version: Int): List<Line> {
        if (sources.isEmpty()) return emptyList()
        if (p.perSource) return sources.indices.filter { sources[it] != null && !masked(p.escMask, it) }.map { i ->
            val s = sources[i]!!; Line(s.time, DoubleArray(s.freq.size) { value(p, version, s.freq[it]) }) }
        val a = average(p.escMask)
        return listOf(Line(a.time, DoubleArray(a.freq.size) { value(p, version, a.freq[it] * p.ref) }))
    }
}

class FftTarget(log: LogData) : Target(4, "FFT") {
    private val time = log.series("ftn1.t"); private val peak = log.series("ftn1.v")
    private val sources: List<Line> = List<Line?>(32) { i ->
        val t = log.series("ftn2$i.t") ?: return@List null
        val px = log.series("ftn2$i.px")!!; val py = log.series("ftn2$i.py")!!; val ex = log.series("ftn2$i.ex")!!; val ey = log.series("ftn2$i.ey")!!
        Line(t, DoubleArray(t.size) { if (ex[it] > 0 && ey[it] > 0) (px[it] * ex[it] + py[it] * ey[it]) / (ex[it] + ey[it]) else (px[it] + py[it]) * 0.5 })
    }.filterNotNull()
    private fun value(p: NotchParams, version: Int, f: Double) = if (p.ref == 0.0) p.freq else if (version >= 2) abs(f) else max(f, p.freq)
    override fun hasData(p: NotchParams, version: Int) = if (p.perSource) sources.isNotEmpty() || peak != null else peak != null
    override fun bind(times: DoubleArray): (Int, NotchParams, Int) -> DoubleArray? {
        val x = sources.map { linearInterp(it.freq, it.time, times) }
        val mean = if (time != null && peak != null) linearInterp(peak, time, times) else null
        return { i, p, v -> if (p.perSource) DoubleArray(x.size) { value(p, v, x[it][i]) } else mean?.let { doubleArrayOf(value(p, v, it[i])) } }
    }
    override fun lines(p: NotchParams, version: Int): List<Line> =
        if (p.perSource) sources.map { s -> Line(s.time, DoubleArray(s.freq.size) { value(p, version, s.freq[it]) }) }
        else if (time != null && peak != null) listOf(Line(time, DoubleArray(peak.size) { value(p, version, peak[it]) })) else emptyList()
}
