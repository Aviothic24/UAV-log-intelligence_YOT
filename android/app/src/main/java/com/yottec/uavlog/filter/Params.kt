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

/** Where a value on screen came from. Anything not in this map was not in the log and has not been accepted. */
enum class Origin(val label: String) { LOG("from log"), EDITED("edited"), IMPORTED("imported"), ACCEPTED("accepted default"), MISSING("not in log") }

fun originsOf(log: LogData): Map<String, Origin> =
    (FILTER_PARAMS + "SCHED_LOOP_RATE").filter { it in log.params }.associateWith { Origin.LOG } +
    (if (log.info["fv"] != null) mapOf("VERSION" to Origin.LOG) else emptyMap())

/** A notch set the log's firmware does not have: the first set is logged but this one is not at all. */
fun notInFirmware(log: LogData, prefix: String) =
    prefix != NOTCH_PREFIXES[0] && "INS_HNTCH_ENABLE" in log.params && prefix + "ENABLE" !in log.params

/** The parameters whose values matter to the filters as they are set now. */
fun neededParams(params: Map<String, Double>, version: Int, log: LogData): List<String> {
    val out = mutableListOf("INS_GYRO_FILTER")
    for (p in NOTCH_PREFIXES) {
        val on = (params[p + "ENABLE"] ?: 0.0) > 0
        if (!on) { if (!notInFirmware(log, p)) out += p + "ENABLE"; continue }
        out += listOf("ENABLE", "MODE", "FREQ", "BW", "ATT", "HMNCS", "OPTS").map { p + it }
        val mode = params[p + "MODE"]
        if (mode != 0.0) out += p + "REF"
        if (version >= 2) out += p + "FM_RAT"
        if (version >= 4 && mode == 3.0) out += p + "ESCMSK"
    }
    return out
}

/** Values that the flight controller would reject or that make the maths meaningless. */
fun invalidParams(params: Map<String, Double>): List<String> {
    val out = ArrayList<String>()
    fun check(name: String, ok: (Double) -> Boolean, rule: String) {
        val v = params[name] ?: return
        if (v.isNaN() || v.isInfinite() || !ok(v)) out += "$name $rule"
    }
    check("INS_GYRO_FILTER", { it >= 0 }, "must be 0 or more")
    check("SCHED_LOOP_RATE", { it >= 25 }, "must be 25 or more")
    for (p in NOTCH_PREFIXES) {
        if ((params[p + "ENABLE"] ?: 0.0) <= 0) continue
        check(p + "MODE", { it in listOf(0.0, 1.0, 2.0, 3.0, 4.0, 5.0) }, "is not a known mode")
        check(p + "FREQ", { it > 0 }, "must be above 0")
        check(p + "BW", { it > 0 && it < 2 * (params[p + "FREQ"] ?: 0.0) }, "must be above 0 and below twice the frequency")
        check(p + "ATT", { it >= 0 }, "must be 0 or more")
        check(p + "REF", { it >= 0 }, "must be 0 or more")
        check(p + "FM_RAT", { it in 0.0..1.0 }, "must be from 0 to 1")
        check(p + "HMNCS", { it >= 1 }, "needs at least one harmonic")
    }
    return out
}

/** Reads "NAME,value" (or space, tab, =) lines. Returns recognised values and the number of other lines. */
fun parseParams(text: String): Pair<Map<String, Double>, Int> {
    val known = (FILTER_PARAMS + "SCHED_LOOP_RATE").toSet()
    val out = LinkedHashMap<String, Double>(); var ignored = 0
    for (raw in text.lines()) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        val f = line.split(Regex("[\\s,=]+"))
        val v = f.getOrNull(1)?.toDoubleOrNull()
        if (f[0] in known && v != null && !v.isNaN() && !v.isInfinite()) out[f[0]] = v else ignored++
    }
    return out to ignored
}

class Export(val text: String?, val problems: List<String>)

/**
 * A file that matches the screen: the low pass, every setting of each enabled notch, and the enable flag of
 * sets that were switched off. Refuses to write values that are unconfirmed or invalid.
 */
fun buildExport(params: Map<String, Double>, origins: Map<String, Origin>, version: Int, log: LogData, all: Boolean = false): Export {
    val names = ArrayList<String>()
    if (all) names += FILTER_PARAMS.filter { version >= 4 || !it.endsWith("_ESCMSK") || it in log.params }
    else if ("INS_GYRO_FILTER" in origins) names += "INS_GYRO_FILTER"
    if (!all) for (p in NOTCH_PREFIXES) {
        if ((params[p + "ENABLE"] ?: 0.0) > 0)
            names += NOTCH_KEYS.filter { it != "ESCMSK" || version >= 4 || p + it in log.params }.map { p + it }
        else if (p + "ENABLE" in origins) names += p + "ENABLE"
    }
    val problems = invalidParams(params).toMutableList()
    val unconfirmed = names.filter { it !in origins }
    if (unconfirmed.isNotEmpty()) problems += "Not in the log and not confirmed: ${unconfirmed.joinToString()}"
    if (names.isEmpty()) problems += "There is nothing to save"
    val text = if (problems.isEmpty()) names.joinToString("") { "$it,${paramToString(params[it] ?: 0.0)}\n" } else null
    return Export(text, problems)
}
