// SPDX-License-Identifier: GPL-3.0-only
// Ported from ArduPilot WebTools FilterReview (commit 3e58f09). See NOTICE.md in this folder.
package com.yottec.uavlog.filter

import kotlin.math.*

/** Everything that changes an analysis result. */
data class Settings(val type: String, val params: Map<String, Double>, val version: Int, val start: Double, val end: Double,
                    val window: Int = 1024, val windowsPerBatch: Int = 1, val scale: Scale = Scale.DB, val aliasing: Aliasing = Aliasing.HIDE,
                    /** Where each value came from; names that are absent were neither logged nor confirmed. */
                    val origins: Map<String, Origin> = emptyMap(),
                    /** Model the flight controller's notch and low pass instead of matching the web tool. */
                    val firmware: Boolean = false,
                    /** Reproduce the web tool's handling of sample rate and time selection (for comparison tests). */
                    val webTool: Boolean = false)

class Spectrum(val freq: DoubleArray, val axes: List<DoubleArray>)
class Bode(val freq: DoubleArray, val amp: DoubleArray, val ampMax: DoubleArray, val ampMin: DoubleArray,
           val phase: DoubleArray, val phaseMax: DoubleArray, val phaseMin: DoubleArray)
/** z[column][bin]; a null column is a gap in the log. */
class Spectrogram(val time: DoubleArray, val freq: DoubleArray, val z: List<DoubleArray?>)
class NotchMark(val notch: Int, val harmonic: Int, val mean: Double, val min: Double, val max: Double)

/** Calculations for one log. Spectra are cached; filter results are recalculated on request. */
class Session(val log: LogData) {
    private val cache = HashMap<Triple<Int, Int, Boolean>, Spectra>()
    private var throttle: ThrottleTarget? = null
    private var others: List<Target> = emptyList()

    fun dataset(type: String, sensor: Int, post: Boolean) = log.datasets.lastOrNull { it.type == type && it.sensor == sensor && it.post == post }
    @Synchronized fun spectraOf(d: Dataset, s: Settings): Spectra {
        val w = windowSize(d, s.window, s.windowsPerBatch)
        val id = System.identityHashCode(d)
        return cache.getOrPut(Triple(id, w, s.webTool)) {
            cache.keys.removeAll { it.first == id }
            spectra(d, w, s.webTool)
        }
    }
    @Synchronized private fun targets(type: String): List<Target> {
        if (throttle == null) {
            throttle = ThrottleTarget(log)
            others = listOf(RpmTarget(log, 1, 2), EscTarget(log), FftTarget(log), RpmTarget(log, 2, 5))
        }
        val t = throttle!!
        return listOf<Target>(StaticTarget(log.startTime(type), log.endTime(type))) + listOfNotNull(t.takeIf { it.available }) + others
    }
    fun notches(s: Settings, rate: Double = 0.0): List<HarmonicNotch> {
        val t = targets(s.type)
        return NOTCH_PREFIXES.map { prefix ->
            val p = NotchParams(s.params, prefix)
            HarmonicNotch(p, s.version, t.firstOrNull { it.mode.toDouble() == p.mode }, s.firmware, rate)
        }
    }
    fun problems(s: Settings): List<String> = notches(s).mapIndexedNotNull { i, n ->
        when {
            n.p.enable <= 0 -> null
            n.target == null -> "Notch ${i + 1}: mode ${paramToString(n.p.mode)} is not available for this log"
            !n.enabled -> "Notch ${i + 1}: no ${n.target.name} tracking data${if (n.p.perSource) " for multi-source" else ""}"
            n.p.options and 64 != 0 && n.composite == 1 -> "Notch ${i + 1}: quintuple notch needs filter version 4"
            else -> null
        }
    }

    /** Returns a function that evaluates the whole filter chain for FFT window j. Not thread safe: make one per thread. */
    private fun chain(s: Settings, z: ZGrid, times: DoubleArray, notches: List<HarmonicNotch>): (Int) -> Response {
        val fixed = Response(z.n)
        lowPass(fixed, z, s.params["INS_GYRO_FILTER"] ?: 0.0, s.firmware)
        val live = ArrayList<Pair<HarmonicNotch, (Int, NotchParams, Int) -> DoubleArray?>>()
        for (n in notches) if (n.enabled) {
            val bound = n.target!!.bind(times)
            if (n.isStatic) bound(0, n.p, s.version)?.let { n.apply(fixed, z, it) } else live += n to bound
        }
        val out = Response(z.n); var previous: List<DoubleArray?>? = null
        return { j ->
            val centres = live.map { (n, b) -> b(j, n.p, s.version) }
            val same = previous?.let { p -> p.indices.all { p[it].contentEquals(centres[it]) } } == true
            if (!same) {
                out.copyFrom(fixed)
                live.forEachIndexed { i, (n, _) -> centres[i]?.let { n.apply(out, z, it) } }
                previous = centres
            }
            out
        }
    }

    /** Transfer function at the FFT bins for window j (used by tests and the estimate). */
    fun transfer(s: Settings, sp: Spectra): (Int) -> Response = chain(s, ZGrid(sp.bins, sp.rate), sp.time, notches(s, sp.rate))

    private fun selected(time: DoubleArray, s: Settings) =
        if (s.webTool) windowRange(time, s.start, s.end) else windowsWithin(time, s.start, s.end)

    /** Time averaged spectrum. With `estimate`, the chosen filters are applied to this (pre filter) data. */
    fun spectrum(s: Settings, d: Dataset, estimate: Boolean = false): Spectrum? {
        val sp = spectraOf(d, s)
        val range = selected(sp.time, s)
        if (range.isEmpty()) return null
        val wc = s.scale.windowCorrection(sp)
        val quantisation = (if (d.type == "batch") 1 / (sqrt(3.0) * 2.0.pow(16 - 0.5)) else 0.0) * s.scale.quantisationCorrection(wc)
        val h = if (estimate) transfer(s, sp) else null
        val sum = Array(3) { DoubleArray(sp.bins.size) }
        for (j in range) {
            val r = h?.invoke(j)
            val gain = r?.let { x -> DoubleArray(x.n) { x.abs(it) } }
            for (a in 0..2) {
                val m = sp.mag[a][j]
                for (k in m.indices) {
                    val x = if (gain == null) m[k].toDouble() else (m[k] - quantisation) * gain[k] + quantisation
                    sum[a][k] += s.scale.value(x)
                }
            }
        }
        val alias = Alias(sp, s.aliasing, s.params["SCHED_LOOP_RATE"] ?: 400.0)
        val count = range.last - range.first + 1
        return Spectrum(alias.bins, sum.map { a ->
            val y = alias(DoubleArray(a.size) { a[it] * (wc / count) })
            DoubleArray(y.size) { s.scale.display(y[it]) }
        })
    }

    /** Mean, minimum and maximum response over the selected time, on a 0.05 Hz grid. */
    fun bode(s: Settings, d: Dataset, cancelled: () -> Boolean = { false }): Bode? {
        val sp = spectraOf(d, s)
        val range = selected(sp.time, s)
        if (range.isEmpty()) return null
        val top = sp.bins.last()
        var f = 0.0
        val freq = DoubleArray(floor(top / 0.05).toInt() + 1) { f.also { f += 0.05 } }
        val z = ZGrid(freq, sp.rate); val notches = notches(s, sp.rate)
        class Part {
            val amp = DoubleArray(z.n); val phase = DoubleArray(z.n)
            val ampMax = DoubleArray(z.n) { Double.NEGATIVE_INFINITY }; val ampMin = DoubleArray(z.n) { Double.POSITIVE_INFINITY }
            val phaseMax = DoubleArray(z.n) { Double.NEGATIVE_INFINITY }; val phaseMin = DoubleArray(z.n) { Double.POSITIVE_INFINITY }
        }
        val windows = range.toList()
        val threads = min(Runtime.getRuntime().availableProcessors(), windows.size).coerceIn(1, 6)
        val parts = List(threads) { Part() }
        val workers = parts.mapIndexed { t, part ->
            val eval = chain(s, z, sp.time, notches)
            Thread {
                for (i in windows.size * t / threads until windows.size * (t + 1) / threads) {
                    if (cancelled()) break
                    val h = eval(windows[i])
                    var last = 0.0; var unwrapped = 0.0
                    for (k in 0 until z.n) {
                        val re = h.re(k); val im = h.im(k)
                        val gain = sqrt(re * re + im * im); val deg = atan2(im, re) * (180 / PI)
                        if (k == 0) unwrapped = deg else {
                            var diff = deg - last
                            if (diff >= 315) diff -= 360 else if (diff <= -45) diff += 360
                            unwrapped += diff
                        }
                        last = deg
                        part.amp[k] += gain; part.phase[k] += unwrapped
                        part.ampMax[k] = max(part.ampMax[k], gain); part.ampMin[k] = min(part.ampMin[k], gain)
                        part.phaseMax[k] = max(part.phaseMax[k], unwrapped); part.phaseMin[k] = min(part.phaseMin[k], unwrapped)
                    }
                }
            }.also { it.start() }
        }
        workers.forEach { it.join() }
        if (cancelled()) return null
        val n = windows.size
        fun merge(pick: (Part) -> DoubleArray, f: (Double, Double) -> Double) = DoubleArray(z.n) { k -> parts.map { pick(it)[k] }.reduce(f) }
        fun shown(a: DoubleArray) = DoubleArray(a.size) { s.scale.display(a[it]) }
        return Bode(freq, shown(merge({ it.amp }, Double::plus).also { a -> for (k in a.indices) a[k] /= n.toDouble() }),
            shown(merge({ it.ampMax }, ::max)), shown(merge({ it.ampMin }, ::min)),
            merge({ it.phase }, Double::plus).also { a -> for (k in a.indices) a[k] /= n.toDouble() },
            merge({ it.phaseMax }, ::max), merge({ it.phaseMin }, ::min))
    }

    fun spectrogram(s: Settings, d: Dataset, axis: Int, estimate: Boolean): Spectrogram {
        val sp = spectraOf(d, s)
        val alias = Alias(sp, s.aliasing, s.params["SCHED_LOOP_RATE"] ?: 400.0)
        val time = ArrayList<Double>(); val gap = ArrayList<Boolean>()
        var count = 0; var last = sp.time.firstOrNull() ?: 0.0; var section = last
        for (t in sp.time) {
            count++
            val average = (t - section) / count
            if (t - last > average * 2.5) {
                count = 0
                time += last + average; gap += true
                time += t - average; gap += true
                section = t
            }
            time += t; gap += false; last = t
        }
        val wc = s.scale.windowCorrection(sp)
        val quantisation = if (d.type == "batch") 1 / (sqrt(3.0) * 2.0.pow(16 - 0.5)) else 0.0
        val h = if (estimate) transfer(s, sp) else null
        var j = 0
        val z = gap.map { isGap ->
            if (isGap) null else {
                val m = sp.mag[axis][j]; val r = h?.invoke(j); j++
                val amp = DoubleArray(m.size) { k ->
                    val x = m[k] * wc
                    if (r == null) x else (x - quantisation) * r.abs(k) + quantisation
                }
                val y = alias(amp)
                DoubleArray(y.size) { s.scale.display(s.scale.value(y[it])) }
            }
        }
        return Spectrogram(time.toDoubleArray(), alias.bins, z)
    }

    /** Mean and range of each tracked harmonic over the selected time. */
    fun marks(s: Settings): List<NotchMark> = notches(s).flatMapIndexed { i, n ->
        if (!n.enabled) return@flatMapIndexed emptyList<NotchMark>()
        val lines = n.target!!.lines(n.p, s.version)
        n.harmonics.mapNotNull { h ->
            val floorFreq = n.minFreq(h)
            var mean = 0.0; var lo = Double.POSITIVE_INFINITY; var hi = Double.NEGATIVE_INFINITY
            for (line in lines) {
                val range = selected(line.time, s)
                if (range.isEmpty()) return@mapNotNull null
                var sum = 0.0
                for (j in range) { val f = max(line.freq[j] * h, floorFreq); sum += f; lo = min(lo, f); hi = max(hi, f) }
                mean += sum / (range.last - range.first + 1)
            }
            if (lo > hi) null else NotchMark(i, h, mean / lines.size, lo, hi)
        }
    }

    /** Tracked frequency lines of one harmonic for the spectrogram overlay. */
    fun tracking(s: Settings, notch: Int, harmonic: Int): List<Line> {
        val n = notches(s)[notch]
        if (!n.enabled) return emptyList()
        return n.target!!.lines(n.p, s.version).map { l -> Line(l.time, DoubleArray(l.freq.size) { max(l.freq[it] * harmonic, n.minFreq(harmonic)) }) }
    }
    /** Frequencies the flight controller logged for this notch (FTNS or FTN). */
    fun logged(notch: Int): List<Line> {
        log.series("ftns$notch.nf")?.let { return listOf(Line(log.series("ftns$notch.t")!!, it)) }
        val t = log.series("ftn$notch.t") ?: return emptyList()
        val count = log.series("ftn$notch.ndn")?.maxOrNull()?.toInt() ?: 0
        return (1..count).mapNotNull { i -> log.series("ftn$notch.nf$i")?.let { Line(t, it) } }
    }

    /** Why there is no spectrum for this dataset, or null when there is one. */
    fun whyEmpty(s: Settings, d: Dataset): String? {
        val w = windowSize(d, s.window, s.windowsPerBatch)
        val longest = d.segments.maxOfOrNull { it.count } ?: 0
        if (longest < w) return "The longest continuous run is $longest samples but the FFT window needs $w. Choose a smaller window."
        val sp = spectraOf(d, s)
        if (sp.count == 0) return "Every FFT window contains invalid samples."
        if (selected(sp.time, s).isEmpty()) return "There are no gyro samples in the selected time."
        return null
    }

    /**
     * What stops a simulated result from being shown. Empty means every value used is from the log or was
     * confirmed, and at least one filter really acts. `d` null checks the filter settings only.
     */
    fun blockers(s: Settings, d: Dataset?): List<String> {
        val out = ArrayList<String>()
        if (d != null) {
            if (!d.known) out += "Confirm whether this gyro data is before or after the filters."
            else if (d.post) out += "An estimate needs pre-filter data."
        }
        if ("VERSION" !in s.origins) out += "The log records no filter version. Confirm version ${s.version}."
        val missing = neededParams(s.params, s.version, log).filter { it !in s.origins }
        if (missing.isNotEmpty()) out += "Not in the log: ${missing.joinToString()}"
        out += invalidParams(s.params)
        val notches = notches(s)
        notches.forEachIndexed { i, n ->
            if (n.p.enable > 0 && !n.enabled) out += "Notch ${i + 1} is on but its tracking data is not in the log. Switch it off or change its mode."
        }
        if (!((s.params["INS_GYRO_FILTER"] ?: 0.0) > 0) && notches.none { it.enabled && it.harmonics.isNotEmpty() })
            out += "No filter is switched on, so there is nothing to estimate."
        return out
    }

    /** Cautions that do not block a result. */
    fun caveats(s: Settings): List<String> {
        val out = ArrayList<String>()
        if ((log.params["INS_NOTCH_ENABLE"] ?: 0.0) > 0) out += "The log has the older static notch (INS_NOTCH_) switched on. It is not included in the estimate."
        for (c in log.changes) if (c.name in FILTER_PARAMS || c.name == "SCHED_LOOP_RATE")
            out += "${c.name} changed from ${paramToString(c.old)} to ${paramToString(c.new)} at ${"%.0f".format(c.time)} s. The last value is shown."
        return out
    }

    /** Share of the analysis time covered by FFT windows (raw logs only). */
    fun usable(s: Settings, sensor: Int): Double? {
        if (s.type != "raw") return null
        val start = max(s.start, log.startTime("raw")); val end = min(s.end, log.endTime("raw"))
        if (!(end > start)) return null
        return log.datasets("raw").filter { it.sensor == sensor }.minOfOrNull { d ->
            val sp = spectraOf(d, s)
            val half = sp.window / sp.rate / 2
            var covered = 0.0; var to = start
            for (j in selected(sp.time, s)) {
                val a = max(sp.time[j] - half, to); val b = min(sp.time[j] + half, end)
                if (b > a) { covered += b - a; to = b }
            }
            covered / (end - start)
        }
    }
}
