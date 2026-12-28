// SPDX-License-Identifier: GPL-3.0-only
package com.yottec.uavlog.filter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * Compares this module with the output of ArduPilot's unmodified Filter Review scripts.
 * FILTER_FIXTURES holds one folder per case: config.tsv, cache/ (uavlog.filterdata) and expected.tsv
 * (tools/webtools_oracle). Without it the test is skipped.
 */
class ParityTest {
    private val failures = ArrayList<String>()
    private var values = 0L
    private val worst = HashMap<String, Double>()

    private fun same(label: String, kind: String, want: DoubleArray, got: DoubleArray, tolerance: Double, relative: Boolean = false) {
        if (want.size != got.size) { failures += "$label: ${want.size} values expected, got ${got.size}"; return }
        var bad = 0; var first = ""
        for (i in want.indices) {
            val a = want[i]; val b = got[i]; values++
            if (a == b || (a.isNaN() && b.isNaN())) continue
            val error = abs(a - b) / (if (relative) max(abs(a), 1e-12) else 1.0)
            if (!(error <= tolerance)) { if (bad++ == 0) first = "at $i expected $a got $b" }
            else worst[kind] = max(worst[kind] ?: 0.0, error)
        }
        if (bad > 0) failures += "$label: $bad of ${want.size} differ, first $first"
    }

    private fun check(dir: File) {
        val name = dir.name
        val expected = File(dir, "expected.tsv").readLines().associate { it.substringBefore('\t') to it.substringAfter('\t') }
        fun nums(key: String) = expected.getValue(key).split(' ').filter { it.isNotEmpty() }.map { it.toDouble() }.toDoubleArray()
        val cfg = File(dir, "config.tsv").readLines().filter { it.isNotEmpty() }.associate { it.substringBefore('\t') to it.substringAfter('\t') }
        val log = LogData(File(dir, "cache"))
        if ("nodata" in expected) { assertTrue("$name: official tool found no gyro data", log.datasets.isEmpty()); return }
        val type = log.types.first()
        val (_, window) = log.range(type)
        assertEquals("$name default time range", nums("default.range").map { it.toInt() }, listOf(window.first, window.last))
        assertEquals("$name filter version", nums("version")[0].toInt(), log.filterVersion)
        val session = Session(log)
        val base = Settings(type, initialParams(log), log.filterVersion,
            cfg["start"]?.toDouble() ?: window.first.toDouble(), cfg["end"]?.toDouble() ?: window.last.toDouble(),
            window = cfg["window"]?.toInt() ?: 1024, windowsPerBatch = cfg["perBatch"]?.toInt() ?: 1, webTool = true,
            aliasing = when (cfg["alias"]) { "on" -> Aliasing.SHOW; "only" -> Aliasing.ONLY; else -> Aliasing.HIDE })

        for ((scale, tag) in listOf(Scale.LINEAR to "Linear", Scale.DB to "Log", Scale.PSD to "PSD")) {
            val s = base.copy(scale = scale)
            val tol = if (scale == Scale.LINEAR) 1e-6 else 1e-5
            for (d in log.datasets) {
                val key = "g${d.sensor}.${if (d.post) "post" else "pre"}"
                if ("$key.meas.$tag.0" !in expected) { failures += "$name $key: not in the official output"; continue }
                val measured = session.spectrum(s, d)!!
                same("$name $key freq $tag", "frequency (relative)", nums("$key.freq.$tag"), measured.freq, 1e-9, true)
                for (a in 0..2) same("$name $key meas $tag axis $a", "measured $tag", nums("$key.meas.$tag.$a"), measured.axes[a], tol, scale == Scale.LINEAR)
                if ("$key.est.$tag.0" in expected) {
                    val est = session.spectrum(s, d, estimate = true)!!
                    for (a in 0..2) same("$name $key est $tag axis $a", "estimate $tag", nums("$key.est.$tag.$a"), est.axes[a], tol, scale == Scale.LINEAR)
                }
                if (scale == Scale.LINEAR) {
                    val sp = session.spectraOf(d, s)
                    same("$name $key window times", "window time (s)", nums("$key.time"), sp.time, 1e-9)
                    same("$name $key rate", "sample rate (relative)", nums("$key.info"), doubleArrayOf(sp.rate, sp.window.toDouble()), 1e-12, true)
                    if ("$key.H.0.re" in expected) {
                        val h = session.transfer(s, sp)
                        for (w in intArrayOf(0, sp.count shr 1, sp.count - 1)) {
                            val r = h(w)
                            same("$name $key H re $w", "transfer function", nums("$key.H.$w.re"), DoubleArray(r.n) { r.re(it) }, 1e-9)
                            same("$name $key H im $w", "transfer function", nums("$key.H.$w.im"), DoubleArray(r.n) { r.im(it) }, 1e-9)
                        }
                    }
                }
            }
            var bodes = 0
            for (sensor in 0..2) {
                if ("bode$sensor.$tag.amp" !in expected) continue
                // Same dataset choice as the official page: the last one of this gyro that carries a filter estimate
                val pre = log.datasets.any { it.sensor == sensor && !it.post }
                val d = log.datasets.last { it.sensor == sensor && (!it.post || !pre) }
                val b = session.bode(s, d)!!; bodes++
                fun thin(a: DoubleArray) = a.filterIndexed { i, _ -> i % 97 == 0 }.toDoubleArray()
                same("$name bode$sensor amp $tag", "bode amplitude $tag", nums("bode$sensor.$tag.amp"), thin(b.amp), tol)
                same("$name bode$sensor phase $tag", "bode phase (deg)", nums("bode$sensor.$tag.phase"), thin(b.phase), 1e-6)
                fun outline(max: DoubleArray, min: DoubleArray) = thin(max) to thin(min)
                for ((key, pair) in listOf("ampRange" to outline(b.ampMax, b.ampMin), "phaseRange" to outline(b.phaseMax, b.phaseMin))) {
                    // The page draws the range as one outline: the maximum forwards, then the minimum backwards
                    val all = nums("bode$sensor.$tag.$key")
                    val full = if (key == "ampRange") b.ampMax + b.ampMin.reversedArray() else b.phaseMax + b.phaseMin.reversedArray()
                    same("$name bode$sensor $key $tag", "bode range $tag", all, thin(full), if (key == "ampRange") tol else 1e-6)
                }
            }
            assertTrue("$name: no frequency response was compared", bodes > 0)
            for (estimate in listOf(false, true)) {
                val t = "spec.${if (estimate) "est" else "meas"}.$tag"
                if ("$t.t" !in expected) continue
                val pre = log.datasets.any { !it.post }
                val d = log.datasets.last { it.sensor == 0 && it.post != pre }
                val sg = session.spectrogram(s, d, 0, estimate)
                same("$name $t time", "window time (s)", nums("$t.t"), sg.time, 1e-9)
                for (w in intArrayOf(0, sg.z.size shr 1, sg.z.size - 1))
                    same("$name $t column $w", "spectrogram $tag", nums("$t.$w"), sg.z[w] ?: DoubleArray(0), tol, scale == Scale.LINEAR)
            }
        }

        val marks = session.marks(base).associateBy { "notch${it.notch}.${it.harmonic}" }
        val wantMarks = expected.keys.filter { it.startsWith("notch") }.toSet()
        assertEquals("$name tracked harmonics", wantMarks, marks.keys)
        for (k in wantMarks) marks.getValue(k).let { same("$name $k", "tracking (Hz)", nums(k), doubleArrayOf(it.mean, it.min, it.max), 1e-9) }
        for (sensor in 0..2) if (type == "raw" && "usable$sensor" in expected && log.datasets.any { it.sensor == sensor })
            same("$name usable$sensor", "usable data (%)", nums("usable$sensor"), doubleArrayOf(session.usable(base, sensor)!! * 100), 1.0)
        val saved = exportParams(base.params, base.version).trim().lines().associate { it.substringBefore(',') to it.substringAfter(',') }
        val wantParams = expected.filterKeys { it.startsWith("param.") }.mapKeys { it.key.removePrefix("param.") }
        assertEquals("$name exported parameters", wantParams, saved)
    }

    @Test fun matchesOfficialFilterReview() {
        val root = System.getenv("FILTER_FIXTURES")
        assumeTrue("FILTER_FIXTURES is not set", root != null)
        val cases = File(root!!).listFiles { f -> File(f, "expected.tsv").exists() }!!.sortedBy { it.name }
        assertTrue("no cases in $root", cases.isNotEmpty())
        cases.forEach { check(it) }
        println("Compared $values values in ${cases.size} cases")
        worst.toSortedMap().forEach { println("  largest difference, ${it.key}: ${it.value}") }
        assertTrue(failures.take(40).joinToString("\n", "${failures.size} comparisons failed:\n"), failures.isEmpty())
    }
}
