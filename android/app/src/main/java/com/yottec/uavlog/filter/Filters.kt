// SPDX-License-Identifier: GPL-3.0-only
// Ported from ArduPilot WebTools FilterReview (commit 3e58f09). See NOTICE.md in this folder.
package com.yottec.uavlog.filter

import kotlin.math.*

/** z^-1 and z^-2 at each frequency. */
class ZGrid(val freq: DoubleArray, val rate: Double) {
    val n = freq.size
    val r1 = DoubleArray(n); val i1 = DoubleArray(n); val r2 = DoubleArray(n); val i2 = DoubleArray(n)
    init {
        val scale = 2 * PI / rate
        for (k in 0 until n) {
            val c = cos(freq[k] * scale); val s = sin(freq[k] * scale)
            var d = 1 / (c * c + s * s); r1[k] = c * d; i1[k] = s * -d
            val qr = c * c - s * s; val qi = c * s * 2
            d = 1 / (qr * qr + qi * qi); r2[k] = qr * d; i2[k] = qi * -d
        }
    }
}

/** A transfer function kept as numerator and denominator until the end. */
class Response(val n: Int) {
    val nr = DoubleArray(n) { 1.0 }; val ni = DoubleArray(n); val dr = DoubleArray(n) { 1.0 }; val di = DoubleArray(n)
    fun copyFrom(o: Response) { o.nr.copyInto(nr); o.ni.copyInto(ni); o.dr.copyInto(dr); o.di.copyInto(di) }
    /** Multiply by (b0 + b1 z^-1 + b2 z^-2) / (a0 + a1 z^-1 + a2 z^-2). */
    fun apply(z: ZGrid, b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        for (k in 0 until n) {
            val br = b0 + b1 * z.r1[k] + b2 * z.r2[k]; val bi = b1 * z.i1[k] + b2 * z.i2[k]
            val ar = a0 + a1 * z.r1[k] + a2 * z.r2[k]; val ai = a1 * z.i1[k] + a2 * z.i2[k]
            val x = nr[k]; val y = ni[k]; nr[k] = x * br - y * bi; ni[k] = x * bi + y * br
            val u = dr[k]; val v = di[k]; dr[k] = u * ar - v * ai; di[k] = u * ai + v * ar
        }
    }
    fun re(k: Int) = (nr[k] * dr[k] + ni[k] * di[k]) * (1 / (dr[k] * dr[k] + di[k] * di[k]))
    fun im(k: Int) = (ni[k] * dr[k] - nr[k] * di[k]) * (1 / (dr[k] * dr[k] + di[k] * di[k]))
    fun abs(k: Int): Double { val a = re(k); val b = im(k); return sqrt(a * a + b * b) }
}

/** INS_GYRO_FILTER: two pole Butterworth low pass. */
fun lowPass(h: Response, z: ZGrid, requested: Double, firmware: Boolean = false) {
    // The flight controller caps the cutoff at 0.4 of the sample rate; the web tool does not
    val cutoff = if (firmware) min(requested, z.rate * 0.4) else requested
    if (!(cutoff > 0)) return
    val ohm = tan(PI / (z.rate / cutoff)); val c = 1.0 + 2.0 * cos(PI / 4.0) * ohm + ohm * ohm
    val b0 = ohm * ohm / c
    h.apply(z, b0, 2.0 * b0, b0, 1.0, 2.0 * (ohm * ohm - 1.0) / c, (1.0 - 2.0 * cos(PI / 4.0) * ohm + ohm * ohm) / c)
}

class NotchParams(private val p: Map<String, Double>, private val prefix: String) {
    private fun v(k: String) = p[prefix + k] ?: 0.0
    val enable = v("ENABLE"); val mode = v("MODE"); val freq = v("FREQ"); val bandwidth = v("BW"); val attenuation = v("ATT")
    val ref = v("REF"); val minRatio = v("FM_RAT")
    val harmonics = v("HMNCS").toLong().toInt(); val options = v("OPTS").toLong().toInt(); val escMask = v("ESCMSK").toLong().toInt()
    val perSource get() = options and 2 != 0
}

/** fixed: firmware behaviour, with Q set once from the configured values and not from the tracked frequency. */
private class Notch(attenuation: Double, val bandwidth: Double, val harmonic: Int, val spread: Double, val fixed: Fixed? = null) {
    val depth = 10.0.pow(-attenuation / 40.0)
    fun apply(h: Response, z: ZGrid, center: Double, minFreq: Double) {
        val limit = 0.48 * z.rate
        var f = if (fixed == null) center * harmonic else center.coerceIn(0.0, limit) * harmonic
        if (fixed == null) { if (f <= 0.5 * bandwidth || f >= 0.5 * z.rate) return }
        else if (f >= limit || f.isNaN()) return
        var a = depth
        if (f < minFreq) {
            val off = minFreq * 0.25
            if (f < off) return
            a = 1.0 + (a - 1.0) * ((f - off) / (minFreq - off))
        }
        f = max(f, minFreq) * spread
        if (fixed != null && !(f > 0 && f < 0.5 * z.rate)) return
        val q = if (fixed != null) fixed.q(z.rate) else notchQ(f, bandwidth)
        if (!(q > 0)) return
        val omega = 2.0 * PI * f / z.rate; val alpha = sin(omega) / (2 * q)
        val b1 = -2.0 * cos(omega)
        h.apply(z, 1.0 + alpha * a * a, b1, 1.0 - alpha * a * a, 1.0 + alpha, b1, 1.0 - alpha)
    }
}

private fun notchQ(center: Double, bandwidth: Double): Double {
    if (!(center > 0.5 * bandwidth)) return 0.0
    val octaves = log2(center / (center - bandwidth / 2.0)) * 2.0
    return sqrt(2.0.pow(octaves)) / (2.0.pow(octaves) - 1.0)
}

private class Fixed(val freq: Double, val bandwidth: Double, val composite: Int) {
    fun center(rate: Double) = min(max(freq, bandwidth * 0.52), 0.48 * rate)
    fun q(rate: Double) = notchQ(center(rate), bandwidth / composite)
}

/** One INS_HNTCx_ set: every enabled harmonic, as single, double, triple or quintuple notches. */
class HarmonicNotch(val p: NotchParams, val version: Int, val target: Target?, val firmware: Boolean = false,
                    /** Filter sample rate, needed for the spread in firmware mode. */ rate: Double = 0.0) {
    val enabled = p.enable > 0 && target != null && target.hasData(p, version)
    val isStatic get() = target?.mode == 0
    val harmonics = (1..16).filter { p.harmonics and (1 shl (it - 1)) != 0 }
    fun minFreq(harmonic: Int): Double {
        if (version == 1) return 0.0
        val m = p.freq * p.minRatio
        return if (p.options and 32 != 0) m * harmonic else m
    }
    val composite = when {
        p.options and 1 != 0 -> 2
        p.options and 16 != 0 -> 3
        p.options and 64 != 0 && version >= 4 -> 5
        else -> 1
    }
    private val fixed = if (firmware) Fixed(p.freq, p.bandwidth, composite) else null
    private val notches: List<Notch> = harmonics.flatMap { h ->
        if (composite == 1) listOf(Notch(p.attenuation, p.bandwidth * h, h, 1.0, fixed)) else {
            val spread = p.bandwidth / (32.0 * (fixed?.center(rate) ?: p.freq)); val bw = (p.bandwidth * h) / composite
            val at = mutableListOf(1.0 - spread, 1.0 + spread)
            if (composite >= 3) at += 1.0
            if (composite == 5) { at += 1.0 - 2.0 * spread; at += 1.0 + 2.0 * spread }
            at.map { Notch(p.attenuation, bw, h, it, fixed) }
        }
    }
    fun apply(h: Response, z: ZGrid, centers: DoubleArray) {
        for (n in notches) { val m = minFreq(n.harmonic); for (c in centers) n.apply(h, z, c, m) }
    }
}
