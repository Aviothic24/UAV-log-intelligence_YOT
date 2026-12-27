// SPDX-License-Identifier: GPL-3.0-only
// Ported from ArduPilot WebTools FilterReview (commit 3e58f09). See NOTICE.md in this folder.
package com.yottec.uavlog.filter

import kotlin.math.*

/** Iterative radix-2 complex FFT; only the magnitudes of the first n/2+1 bins of a real input are needed. */
class Fft(val n: Int) {
    private val c = DoubleArray(n / 2) { cos(-2 * PI * it / n) }; private val s = DoubleArray(n / 2) { sin(-2 * PI * it / n) }
    private val re = DoubleArray(n); private val im = DoubleArray(n)
    fun magnitudes(x: DoubleArray, out: FloatArray) {
        var j = 0
        for (i in 0 until n) {
            re[j] = x[i]; im[j] = 0.0
            var bit = n shr 1
            while (bit > 0 && j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
        }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            for (start in 0 until n step len) for (k in 0 until half) {
                val a = start + k; val b = a + half
                val tr = re[b] * c[k * step] - im[b] * s[k * step]; val ti = re[b] * s[k * step] + im[b] * c[k * step]
                re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
            }
            len *= 2
        }
        val last = n / 2
        for (k in 0..last) {
            val g = if (k == 0 || k == last) 1.0 / n else 2.0 / n
            val a = re[k] * g; val b = im[k] * g
            out[k] = sqrt(a * a + b * b).toFloat()
        }
    }
}

/** Short time spectra of one dataset. mag[axis][window][bin], before window correction. */
class Spectra(val bins: DoubleArray, val time: DoubleArray, val rate: Double, val window: Int,
              val linearCorrection: Double, val energyCorrection: Double, val mag: Array<List<FloatArray>>) {
    val count get() = time.size
    val resolution get() = rate / window
}

fun isPowerOfTwo(n: Int) = n > 1 && n and (n - 1) == 0

/** Window length for a dataset: fixed for raw logs, derived from windows per batch for batch logs. */
fun windowSize(d: Dataset, rawWindow: Int, windowsPerBatch: Int) =
    if (d.type == "batch") floor(d.segments.first().count / (1 + (max(windowsPerBatch, 1) - 1) * 0.5)).toInt() else rawWindow

fun spectra(d: Dataset, window: Int): Spectra {
    require(isPowerOfTwo(window)) { "Window size must be a power of two (got $window)" }
    // As in the official tool, the first segment's sample rate is used for the whole dataset
    var sum = 0.0; repeat(d.segments.size) { sum += d.segments.first().rate }
    val dt = d.segments.size / sum
    val hann = DoubleArray(window) { 0.5 - 0.5 * cos((2 * PI / (window - 1)) * it) }
    var mean = 0.0; var energy = 0.0
    for (w in hann) { mean += w; energy += w * w }
    val spacing = (window * 0.5).roundToInt()
    val time = ArrayList<Double>(); val mag = Array(3) { ArrayList<FloatArray>() }
    val fft = Fft(window); val buf = DoubleArray(window)
    for (seg in d.segments) {
        if (seg.count < window) continue
        val n = (seg.count - window) / spacing + 1
        for (i in 0 until n) time += (i * spacing + window * 0.5) * dt + seg.sampleTime
        for (axis in 0..2) {
            val x = d.read(axis, seg)
            for (i in 0 until n) {
                for (k in 0 until window) buf[k] = x[i * spacing + k] * hann[k]
                mag[axis] += FloatArray(window / 2 + 1).also { fft.magnitudes(buf, it) }
            }
        }
    }
    return Spectra(DoubleArray(window / 2 + 1) { it / (window * dt) }, time.toDoubleArray(), 1 / dt, window,
        1 / (mean / window), 1 / sqrt(energy / window), arrayOf(mag[0], mag[1], mag[2]))
}

/** Index range of the windows averaged for [start, end]; includes one window just outside, as the official tool does. */
fun windowRange(time: DoubleArray, start: Double, end: Double): IntRange {
    if (time.isEmpty()) return IntRange.EMPTY
    var a = 0; var b = 0
    for (j in time.indices) if (time[j] < start) a = j
    for (j in 0 until time.size - 1) if (time[j] <= end) b = j + 1
    return a..b
}

enum class Scale(val label: String, val unit: String) {
    LINEAR("Linear", "rad/s"), DB("dB", "dB"), PSD("PSD", "dB/Hz");
    fun value(x: Double) = if (this == PSD) x * x else x
    fun display(x: Double) = when (this) { LINEAR -> x; DB -> log10(x) * 20.0; PSD -> log10(x) * 10.0 }
    fun windowCorrection(s: Spectra) = if (this == PSD) (s.energyCorrection.pow(2.0) * 0.5) / s.resolution else s.linearCorrection
    fun quantisationCorrection(wc: Double) = if (this == PSD) 1 / sqrt(wc) else 1 / wc
}

enum class Aliasing { HIDE, SHOW, ONLY }

/** Folds spectra about half the loop rate, to show what the control loop sees. */
class Alias(s: Spectra, mode: Aliasing, loopRate: Double) {
    val bins: DoubleArray
    private val apply: (DoubleArray) -> DoubleArray
    init {
        if (mode == Aliasing.HIDE) { bins = s.bins; apply = { it } } else {
            val nyquist = loopRate * 0.5
            val len = ceil(nyquist / (0.1 * (s.rate / s.window))).toInt() + 1
            val dt = nyquist / (len - 1)
            bins = DoubleArray(len) { it * dt }
            val total = floor(s.bins.last() / dt).toInt()
            val index = IntArray(total); val part = DoubleArray(total); var k = 0
            for (i in 0 until total) {
                val f = i * dt
                if (f > s.bins[k + 1]) k++
                index[i] = k; part[i] = (f - s.bins[k]) / (s.bins[k + 1] - s.bins[k])
            }
            val from = if (mode == Aliasing.ONLY) len else 0
            val reflect = (len - 1) * 2
            apply = { amp ->
                val out = DoubleArray(len)
                for (i in from until total) {
                    val a = amp[index[i]]; val v = a + (amp[index[i] + 1] - a) * part[i]
                    out[abs(i - reflect * floor(i.toDouble() / reflect + 0.5).toInt())] += v
                }
                out
            }
        }
    }
    operator fun invoke(a: DoubleArray) = apply(a)
}
