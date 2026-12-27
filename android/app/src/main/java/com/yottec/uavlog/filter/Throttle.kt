// SPDX-License-Identifier: GPL-3.0-only
// Ported from ArduPilot WebTools FilterReview (commit 3e58f09), including its copy of the
// 1976 atmosphere model from AP_Baro. See NOTICE.md in this folder.
package com.yottec.uavlog.filter

import kotlin.math.*

/** sqrt(sea level density / density) at a geometric altitude. */
fun eas2tas(altitude: Double): Double {
    val alt = doubleArrayOf(-5000.0, 11000.0, 20000.0, 32000.0, 47000.0, 51000.0, 71000.0, 84852.0)
    val temp = doubleArrayOf(320.650, 216.650, 216.650, 228.650, 270.650, 270.650, 214.650, 186.946)
    val rho = doubleArrayOf(1.930467, 0.363918, 8.80349e-2, 1.32250e-2, 1.42753e-3, 8.61606e-4, 6.42110e-5, 6.95788e-6)
    val lapse = doubleArrayOf(-6.5e-3, 0.0, 1e-3, 2.8e-3, 0.0, -2.8e-3, -2.0e-3, 0.0)
    val h = (6356.766e3 * altitude) / (6356.766e3 + altitude)
    var i = alt.size - 1
    for (k in 1 until alt.size) if (h < alt[k]) { i = k - 1; break }
    val t = if (lapse[i] == 0.0) temp[i] else temp[i] + lapse[i] * (h - alt[i])
    var d = if (lapse[i] == 0.0) rho[i] * exp(-9.80665 / (t * 287.053072) * (h - alt[i]))
            else rho[i] * (t / temp[i]).pow(-(9.80665 / (lapse[i] * 287.053072) + 1))
    if (d <= 0) d = rho.last()
    return sqrt(1.225 / d)
}

/** Throttle based tracking: average throttle, or one value per motor rebuilt from the outputs. */
class ThrottleTarget(log: LogData) : Target(1, "Throttle") {
    private val time: DoubleArray?; private val value: DoubleArray?
    val motors: List<Line>   // freq holds thrust here
    init {
        val rate = log.series("rate.t")
        if (rate != null) { time = rate; value = log.series("rate.aout") }
        else if (log.info["build"] == "2") { time = log.series("ctun.t"); value = log.series("ctun.tho") }
        else { time = null; value = null }
        motors = runCatching { perMotor(log) }.getOrDefault(emptyList())
    }
    val available get() = time != null && value != null

    private fun perMotor(log: LogData): List<Line> {
        val p = log.params
        val functions = IntArray(32) { p["SERVO${it + 1}_FUNCTION"]?.toInt() ?: -1 }
        fun motorFunction(ch: Int) = if (ch < 8) 33 + ch else 82 + ch - 8
        val count = functions.count { it in 33..40 || it in 82..85 }
        val frame = (p["FRAME_CLASS"] ?: p["Q_FRAME_CLASS"])?.toInt() ?: return emptyList()
        val expected = mapOf(1 to 4, 2 to 6, 3 to 8, 4 to 8, 5 to 6, 7 to 4, 8 to 6, 9 to 6, 12 to 12, 14 to 10, 15 to count, 16 to count, 17 to count)
        var wanted = emptyList<Int>()
        expected[frame]?.let { n -> if (count != n) return emptyList(); wanted = List(n) { motorFunction(it) } }
        if (frame == 7) wanted = listOf(motorFunction(0), motorFunction(1), motorFunction(3))
        else if (frame == 8 || frame == 9) wanted = listOf(motorFunction(5), motorFunction(6))
        else if (frame == 10) wanted = listOf(73, 74)
        if (wanted.isEmpty() || wanted.any { it !in functions }) return emptyList()

        val mot = HashMap<String, Double>(); mot["OPTIONS"] = 0.0
        for (name in listOf("THST_EXPO", "SPIN_MAX", "SPIN_MIN", "PWM_MIN", "PWM_MAX", "BAT_VOLT_MIN", "BAT_VOLT_MAX", "BAT_IDX", "OPTIONS")) {
            for (prefix in listOf("MOT_", "Q_M_")) p[prefix + name]?.let { mot[name] = it }
            if (name !in mot) return emptyList()
        }
        val expo = mot.getValue("THST_EXPO").coerceIn(-1.0, 1.0)
        val vMin = mot.getValue("BAT_VOLT_MIN"); val vMax = mot.getValue("BAT_VOLT_MAX")
        val noComp = vMax <= 0 || vMin >= vMax
        var battT: DoubleArray? = null; var battV = DoubleArray(0); var liftMax = DoubleArray(0)
        if (!noComp) {
            val i = mot.getValue("BAT_IDX").toInt()
            battT = log.series("bat$i.t") ?: return emptyList()
            val raw = log.series("bat$i.volt")!!; val rest = log.series("bat$i.voltr")!!
            val useRaw = mot.getValue("OPTIONS").toInt() and 1 != 0
            battV = DoubleArray(raw.size) { 1.0 }; liftMax = DoubleArray(raw.size) { 1.0 }
            for (k in raw.indices) {
                val v = if (useRaw) raw[k] else max(raw[k], rest[k])
                if (v < 0.25 * vMin) continue
                battV[k] = min(max(v, vMin), vMax) / vMax
                liftMax[k] = battV[k] * (1 - expo) + expo * battV[k] * battV[k]
            }
        }
        val baro = p["BARO_PRIMARY"]?.toInt() ?: return emptyList()
        val baroT = log.series("baro$baro.t") ?: return emptyList(); val baroAlt = log.series("baro$baro.alt")!!
        val density = DoubleArray(baroT.size) { k ->
            val r = 1.0 / eas2tas(baroAlt[k]).pow(2.0)
            if (r > 0.3 && r < 1.5) 1.0 / min(max(r, 0.5), 1.25) else 1.0
        }
        val pwmMin = mot.getValue("PWM_MIN"); val pwmMax = mot.getValue("PWM_MAX")
        val spinMin = mot.getValue("SPIN_MIN"); val spinMax = mot.getValue("SPIN_MAX")
        return wanted.map { motor ->
            val ch = functions.indexOf(motor)
            val msg = if (ch < 14) "rcou" else if (ch < 18) "rco2" else "rco3"
            val pwm = log.series("$msg.C${ch + 1}") ?: return emptyList()
            val t = log.series("$msg.t")!!
            val air = linearInterp(density, baroT, t)
            val batt = if (noComp) null else linearInterp(battV, battT!!, t)
            val lift = if (noComp) null else linearInterp(liftMax, battT!!, t)
            Line(t, DoubleArray(pwm.size) { k ->
                var th = (pwm[k] - pwmMin) / (pwmMax - pwmMin)
                th = ((th - spinMin) / (spinMax - spinMin)).coerceIn(0.0, 1.0)
                val bv = batt?.get(k) ?: 1.0; val lm = lift?.get(k) ?: 1.0
                val scale = if (bv > 0) 1.0 / bv else 1.0
                val thrust = if (expo == 0.0) th / (lm * scale) else {
                    var x = ((th / scale) * (2.0 * expo)) - (expo - 1.0)
                    x = x * x - (1.0 - expo) * (1.0 - expo)
                    (x / (4.0 * expo * lm)).coerceIn(0.0, 1.0)
                }
                thrust / (if (lm <= 0) 1.0 else (1.0 / lm) * air[k])
            })
        }
    }

    private fun target(p: NotchParams, version: Int, thrust: Double): Double {
        if (p.ref == 0.0) return p.freq
        val norm = sqrt(max(0.0, thrust) / p.ref)
        return if (version >= 2) abs(p.freq * norm) else p.freq * max(p.minRatio, norm)
    }
    override fun hasData(p: NotchParams, version: Int) = available && !(p.perSource && (motors.isEmpty() || version < 2))
    override fun bind(times: DoubleArray): (Int, NotchParams, Int) -> DoubleArray? {
        if (!available) return { _, _, _ -> null }
        val mean = linearInterp(value!!, time!!, times)
        val each = motors.map { linearInterp(it.freq, it.time, times) }
        return { i, p, v -> if (p.perSource) DoubleArray(each.size) { target(p, v, each[it][i]) } else doubleArrayOf(target(p, v, mean[i])) }
    }
    override fun lines(p: NotchParams, version: Int): List<Line> {
        if (!hasData(p, version)) return emptyList()
        val src = if (p.perSource) motors else listOf(Line(time!!, value!!))
        return src.map { s -> Line(s.time, DoubleArray(s.freq.size) { target(p, version, s.freq[it]) }) }
    }
}
