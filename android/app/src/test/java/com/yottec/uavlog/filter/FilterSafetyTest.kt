// SPDX-License-Identifier: GPL-3.0-only
package com.yottec.uavlog.filter

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

/** One test for each defect found in the engineering audit. */
class FilterSafetyTest {
    private class Seg(val start: Double, val count: Int, val rate: Double = 1000.0, val bad: Int = -1)

    /** Writes a cache like uavlog.filterdata does: one raw gyro with a 100 Hz sine. */
    private fun session(params: Map<String, Double> = emptyMap(), segs: List<Seg> = listOf(Seg(100.0, 5000)), known: Boolean = true,
                        fv: Int? = 2, extra: List<String> = emptyList()): Session {
        val dir = Files.createTempDirectory("filter").toFile().apply { deleteOnExit() }
        val lines = mutableListOf("cache\t2")
        params.forEach { (k, v) -> lines += "param\t$k\t$v\t$v" }
        if (fv != null) lines += "info\tfv\t$fv"
        lines += "data\traw\t0\t0\t0\t1000.0\t${if (known) 1 else 0}"
        val total = segs.sumOf { it.count }
        val x = ByteBuffer.allocate(total * 4).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 0
        for (s in segs) {
            // The extractor reports count samples over count-1 intervals, so the logged rate reads high
            lines += "seg\traw\t0\t${s.start}\t${s.rate * s.count / (s.count - 1)}\t$offset\t${s.count}\t1.0"
            for (i in 0 until s.count) x.putFloat((offset + i) * 4, if (i == s.bad) Float.NaN else sin(2 * PI * 100 * i / s.rate).toFloat())
            offset += s.count
        }
        for (a in "xyz") File(dir, "raw_0.$a").writeBytes(x.array())
        File(dir, "index.tsv").writeText((lines + extra).joinToString("\n") + "\n")
        return Session(LogData(dir))
    }

    private fun settings(s: Session, start: Double = 100.0, end: Double = 105.0) = Settings("raw", initialParams(s.log),
        s.log.filterVersion, start, end, window = 1024, origins = originsOf(s.log))
    private fun Session.gyro() = dataset("raw", 0, false)!!

    private val allOff = mapOf("INS_GYRO_FILTER" to 0.0, "INS_HNTCH_ENABLE" to 0.0, "INS_HNTC2_ENABLE" to 0.0,
        "INS_HNTC3_ENABLE" to 0.0, "INS_HNTC4_ENABLE" to 0.0)
    private val lowPassOnly = allOff + ("INS_GYRO_FILTER" to 40.0)

    @Test fun noEstimateWithoutAnActiveFilter() {
        val s = session(allOff)
        assertTrue(s.blockers(settings(s), s.gyro()).any { "No filter" in it })
    }

    @Test fun noEstimateWhenAnEnabledNotchHasNoTrackingData() {
        val s = session(lowPassOnly + mapOf("INS_HNTCH_ENABLE" to 1.0, "INS_HNTCH_MODE" to 2.0, "INS_HNTCH_FREQ" to 100.0,
            "INS_HNTCH_BW" to 40.0, "INS_HNTCH_ATT" to 40.0, "INS_HNTCH_HMNCS" to 1.0, "INS_HNTCH_OPTS" to 0.0,
            "INS_HNTCH_REF" to 1.0, "INS_HNTCH_FM_RAT" to 1.0))
        assertTrue(s.blockers(settings(s), s.gyro()).any { "tracking data" in it })
    }

    @Test fun missingParametersBlockUntilAccepted() {
        val s = session()
        val start = settings(s)
        assertTrue(s.blockers(start, s.gyro()).any { "INS_GYRO_FILTER" in it })
        val needed = neededParams(start.params, start.version, s.log)
        val accepted = start.copy(origins = start.origins + needed.associateWith { Origin.ACCEPTED })
        assertEquals(emptyList<String>(), s.blockers(accepted, s.gyro()))
    }

    @Test fun missingFilterVersionMustBeConfirmed() {
        val s = session(lowPassOnly, fv = null)
        assertTrue(s.blockers(settings(s), s.gyro()).any { "version" in it })
        val ok = settings(s).let { it.copy(origins = it.origins + ("VERSION" to Origin.ACCEPTED)) }
        assertEquals(emptyList<String>(), s.blockers(ok, s.gyro()))
    }

    @Test fun setsTheFirmwareDoesNotHaveDoNotBlock() {
        val s = session(mapOf("INS_GYRO_FILTER" to 40.0, "INS_HNTCH_ENABLE" to 0.0))
        assertEquals(emptyList<String>(), s.blockers(settings(s), s.gyro()))
    }

    @Test fun unknownStageBlocksTheEstimate() {
        val s = session(lowPassOnly, known = false)
        assertTrue(s.blockers(settings(s), s.gyro()).any { "before or after" in it })
    }

    @Test fun exportRefusesUnconfirmedValuesAndOtherwiseMatchesTheScreen() {
        val s = session()
        val c = settings(s)
        val params = c.params + ("INS_HNTCH_ENABLE" to 1.0)
        val origins = c.origins + ("INS_HNTCH_ENABLE" to Origin.EDITED)
        assertNull(buildExport(params, origins, 2, s.log).text)
        val confirmed = origins + neededParams(params, 2, s.log).associateWith { Origin.ACCEPTED } +
            NOTCH_KEYS.associate { "INS_HNTCH_$it" to Origin.ACCEPTED }
        val text = buildExport(params, confirmed, 2, s.log).text!!
        val back = parseParams(text).first
        for (key in listOf("ENABLE", "MODE", "FREQ", "BW", "ATT", "REF", "FM_RAT", "HMNCS", "OPTS"))
            assertEquals(params.getValue("INS_HNTCH_$key"), back.getValue("INS_HNTCH_$key"), 1e-6)
    }

    @Test fun importReadsCommonFileFormats() {
        val (values, ignored) = parseParams("# comment\nINS_GYRO_FILTER,40\nINS_HNTCH_FREQ 82.5\nINS_HNTCH_BW=40\nATC_RAT_RLL_P,0.1\nbroken")
        assertEquals(mapOf("INS_GYRO_FILTER" to 40.0, "INS_HNTCH_FREQ" to 82.5, "INS_HNTCH_BW" to 40.0), values)
        assertEquals(2, ignored)
    }

    @Test fun invalidValuesAreReported() {
        val p = mapOf("INS_HNTCH_ENABLE" to 1.0, "INS_HNTCH_MODE" to 0.0, "INS_HNTCH_FREQ" to 0.0, "INS_HNTCH_BW" to -10.0,
            "INS_HNTCH_ATT" to -20.0, "INS_HNTCH_HMNCS" to 1.0, "INS_GYRO_FILTER" to -1.0)
        val text = invalidParams(p).joinToString()
        for (name in listOf("INS_GYRO_FILTER", "FREQ", "BW", "ATT")) assertTrue(name, name in text)
    }

    @Test fun aSelectionInsideAGapHasNoSpectrum() {
        val s = session(lowPassOnly, listOf(Seg(100.0, 3000), Seg(120.0, 3000)))
        val c = settings(s, 108.0, 112.0)
        assertNull(s.spectrum(c, s.gyro()))
        assertTrue("no gyro samples" in s.whyEmpty(c, s.gyro())!!)
        assertNotNull(s.spectrum(c.copy(webTool = true), s.gyro()))   // what the web tool does
    }

    @Test fun aShortFirstSegmentDoesNotSetTheSampleRate() {
        val s = session(lowPassOnly, listOf(Seg(99.0, 65), Seg(100.0, 5000)))
        assertEquals(1000.0, s.spectraOf(s.gyro(), settings(s)).rate, 1e-6)
    }

    @Test fun anInvalidSampleOnlyRemovesItsWindows() {
        val s = session(lowPassOnly, listOf(Seg(100.0, 5000, bad = 2500)))
        val c = settings(s)
        assertTrue(s.spectraOf(s.gyro(), c).skipped in 1..2)
        assertTrue(s.spectrum(c, s.gyro())!!.axes[0].all { it.isFinite() })
    }

    @Test fun aTooLongWindowSaysWhy() {
        val s = session(lowPassOnly, listOf(Seg(100.0, 900)))
        assertTrue("smaller window" in s.whyEmpty(settings(s), s.gyro())!!)
    }

    @Test fun defaultTimeRangeStaysInsideTheGyroData() {
        // Flying time starts long after the gyro data ends
        val dir = session(lowPassOnly).log
        val s = session(lowPassOnly, extra = listOf("series\trate.t\t3", "series\trate.aout\t3"))
        assertNotNull(dir)
        val folder = s.log.javaClass.getDeclaredField("dir").apply { isAccessible = true }.get(s.log) as File
        fun put(name: String, v: DoubleArray) = ByteBuffer.allocate(v.size * 8).order(ByteOrder.LITTLE_ENDIAN)
            .also { b -> v.forEach { b.putDouble(it) } }.let { File(folder, "s_$name.f64").writeBytes(it.array()) }
        put("rate.t", doubleArrayOf(50.0, 200.0, 220.0)); put("rate.aout", doubleArrayOf(0.0, 0.3, 0.3))
        val (whole, chosen) = s.log.range("raw")
        assertEquals(whole, chosen)
    }

    @Test fun parameterChangesDuringTheLogAreReported() {
        val s = session(lowPassOnly, extra = listOf("change\tINS_GYRO_FILTER\t40.0\t80.0\t152.0"))
        assertTrue(s.caveats(settings(s)).any { "40" in it && "80" in it && "152" in it })
    }

    @Test fun firmwareModeKeepsNotchWidthFixedAndCapsTheLowPass() {
        fun notch(firmware: Boolean, at: Double): Double {
            val p = mapOf("INS_HNTCH_ENABLE" to 1.0, "INS_HNTCH_FREQ" to 80.0, "INS_HNTCH_BW" to 40.0, "INS_HNTCH_ATT" to 40.0,
                "INS_HNTCH_HMNCS" to 1.0, "INS_HNTCH_FM_RAT" to 1.0)
            val z = ZGrid(doubleArrayOf(at), 2000.0); val h = Response(1)
            HarmonicNotch(NotchParams(p, "INS_HNTCH_"), 2, StaticTarget(0.0, 1.0), firmware, 2000.0).apply(h, z, doubleArrayOf(160.0))
            return 20 * log10(h.abs(0))
        }
        // Expected values come from a separate reference calculation
        assertEquals(-7.4, notch(false, 170.0), 0.1)
        assertEquals(-13.4, notch(true, 170.0), 0.1)
        assertEquals(notch(false, 160.0), notch(true, 160.0), 0.01)
        val z = ZGrid(doubleArrayOf(170.0), 400.0)
        fun gain(firmware: Boolean) = Response(1).also { lowPass(it, z, 190.0, firmware) }.abs(0)
        assertTrue(abs(gain(true) - gain(false)) > 0.01)
        assertEquals(Response(1).also { lowPass(it, z, 160.0) }.abs(0), gain(true), 1e-12)
    }
}
