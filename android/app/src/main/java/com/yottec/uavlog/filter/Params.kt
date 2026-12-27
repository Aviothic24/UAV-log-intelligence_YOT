// SPDX-License-Identifier: GPL-3.0-only
// Ported from ArduPilot WebTools FilterReview (commit 3e58f09). See NOTICE.md in this folder.
package com.yottec.uavlog.filter

import java.math.BigDecimal
import java.math.MathContext

val NOTCH_PREFIXES = listOf("INS_HNTCH_", "INS_HNTC2_", "INS_HNTC3_", "INS_HNTC4_")
val NOTCH_KEYS = listOf("ENABLE", "MODE", "FREQ", "BW", "ATT", "REF", "FM_RAT", "HMNCS", "OPTS", "ESCMSK")
/** Editable parameters, in the order the official tool saves them. */
val FILTER_PARAMS: List<String> = listOf("INS_GYRO_FILTER") + NOTCH_PREFIXES.flatMap { p -> NOTCH_KEYS.map { p + it } }

/** Values the official page starts from when the log does not have a parameter. */
private val NOTCH_DEFAULTS = mapOf("MODE" to 1.0, "FREQ" to 80.0, "BW" to 40.0, "ATT" to 40.0, "HMNCS" to 3.0, "FM_RAT" to 1.0)

fun initialParams(log: LogData): Map<String, Double> = (FILTER_PARAMS + "SCHED_LOOP_RATE").associateWith { name ->
    log.params[name] ?: when (name) {
        "INS_GYRO_FILTER" -> 20.0
        "SCHED_LOOP_RATE" -> 400.0
        else -> NOTCH_PREFIXES.firstOrNull { name.startsWith(it) }?.let { NOTCH_DEFAULTS[name.removePrefix(it)] } ?: 0.0
    }
}

/** Shortest decimal that gives the same 32-bit float (7 to 9 significant figures). */
fun paramToString(v: Double): String {
    val f = v.toFloat()
    for (digits in 7..9) {
        val s = BigDecimal(f.toDouble()).round(MathContext(digits))
        if (s.toDouble().toFloat() == f) return if (s.signum() == 0) "0" else s.stripTrailingZeros().toPlainString()
    }
    return f.toString()
}

/** `only` limits the file to the named parameters; null writes every one, as the web tool does. */
fun exportParams(params: Map<String, Double>, version: Int, only: Set<String>? = null): String =
    FILTER_PARAMS.filter { only == null || it in only }.joinToString("") {
        val v = if (version < 4 && it.endsWith("_ESCMSK")) 0.0 else params[it] ?: 0.0
        "$it,${paramToString(v)}\n"
    }
