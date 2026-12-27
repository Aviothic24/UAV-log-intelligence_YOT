// SPDX-License-Identifier: GPL-3.0-only
package com.yottec.uavlog.filter

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** Checks that need no reference tool. */
class FilterUnitTest {
    @Test fun fftFindsASineAtItsAmplitude() {
        val n = 1024
        val out = FloatArray(n / 2 + 1)
        Fft(n).magnitudes(DoubleArray(n) { 0.5 * sin(2 * PI * 32 * it / n) }, out)
        assertEquals(0.5, out[32].toDouble(), 1e-6)
        assertEquals(32, out.indices.maxByOrNull { out[it] })
    }

    @Test fun lowPassIsThreeDecibelsDownAtItsCutoff() {
        val z = ZGrid(doubleArrayOf(0.0, 40.0), 1000.0)
        val h = Response(z.n); lowPass(h, z, 40.0)
        assertEquals(1.0, h.abs(0), 1e-12)
        assertEquals(0.7071067811865476, h.abs(1), 1e-9)
    }

    @Test fun notchReachesItsAttenuationAtTheCentre() {
        val p = mapOf("INS_HNTCH_ENABLE" to 1.0, "INS_HNTCH_FREQ" to 80.0, "INS_HNTCH_BW" to 40.0, "INS_HNTCH_ATT" to 40.0,
            "INS_HNTCH_HMNCS" to 1.0)
        val z = ZGrid(doubleArrayOf(80.0), 2000.0); val h = Response(1)
        HarmonicNotch(NotchParams(p, "INS_HNTCH_"), 2, StaticTarget(0.0, 1.0)).apply(h, z, doubleArrayOf(80.0))
        assertEquals(0.01, h.abs(0), 1e-9)   // 40 dB
    }

    @Test fun parametersKeepTheirFloatValueWhenWritten() {
        assertEquals("47.17", paramToString(47.16999816894531))
        assertEquals("90.4", paramToString(90.4000015258789))
        assertEquals("40", paramToString(40.0))
        assertEquals("0", paramToString(0.0))
        assertEquals("0.18", paramToString(0.18f.toDouble()))
    }
}
