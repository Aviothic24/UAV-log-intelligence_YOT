// SPDX-License-Identifier: GPL-3.0-only
// Ported from ArduPilot WebTools FilterReview (commit 3e58f09). See NOTICE.md in this folder.
package com.yottec.uavlog.filter

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.ceil
import kotlin.math.floor

/** A parameter that was changed while the log was recording. */
class ParamChange(val name: String, val old: Double, val new: Double, val time: Double)

class Segment(val sampleTime: Double, val rate: Double, val offset: Int, val count: Int, val scale: Double)

/** One gyro stream: raw IMU (float32) or batch sampler (int16 with a per-batch scale). */
class Dataset(private val dir: File, val type: String, val instance: Int, val sensor: Int, var post: Boolean, val gyroRate: Double,
              /** False when the log does not say whether these samples are before or after the filters. */
              var known: Boolean = true) {
    val segments = ArrayList<Segment>()
    private val maps = HashMap<Char, ByteBuffer>()
    @Synchronized private fun map(axis: Char) = maps.getOrPut(axis) {
        RandomAccessFile(File(dir, "${type}_$instance.$axis"), "r").use { f ->
            f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length()).order(ByteOrder.LITTLE_ENDIAN) }
    }
    fun read(axis: Int, s: Segment): DoubleArray {
        val b = map("xyz"[axis]); val out = DoubleArray(s.count)
        if (type == "raw") for (i in out.indices) out[i] = b.getFloat((s.offset + i) * 4).toDouble()
        else for (i in out.indices) out[i] = b.getShort((s.offset + i) * 2) * s.scale
        return out
    }
}

/** The cache written by uavlog.filterdata. */
class LogData(private val dir: File) {
    val first = HashMap<String, Double>(); val params = HashMap<String, Double>()
    val info = HashMap<String, String>(); val warnings = ArrayList<String>(); val datasets = ArrayList<Dataset>()
    val changes = ArrayList<ParamChange>()
    private val seriesSize = HashMap<String, Int>(); private val loaded = HashMap<String, DoubleArray>()
    init {
        File(dir, "index.tsv").forEachLine { line ->
            val f = line.split('\t')
            when (f[0]) {
                "param" -> { first[f[1]] = num(f[2]); params[f[1]] = num(f[3]) }
                "info" -> info[f[1]] = f[2]
                "warn" -> warnings += f[1]
                "data" -> datasets += Dataset(dir, f[1], f[2].toInt(), f[3].toInt(), f[4] == "1", num(f[5]), f[6] == "1")
                "change" -> changes += ParamChange(f[1], num(f[2]), num(f[3]), num(f[4]))
                "seg" -> datasets.last { it.type == f[1] && it.instance == f[2].toInt() }.segments +=
                    Segment(num(f[3]), num(f[4]), f[5].toInt(), f[6].toInt(), num(f[7]))
                "series" -> seriesSize[f[1]] = f[2].toInt()
            }
        }
    }
    private fun num(s: String) = when (s) { "nan" -> Double.NaN; "inf" -> Double.POSITIVE_INFINITY; "-inf" -> Double.NEGATIVE_INFINITY; else -> s.toDouble() }
    @Synchronized fun series(name: String): DoubleArray? = loaded[name] ?: seriesSize[name]?.let { n ->
        val b = ByteBuffer.wrap(File(dir, "s_$name.f64").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        DoubleArray(n) { b.getDouble(it * 8) }.also { loaded[name] = it }
    }
    val types get() = datasets.map { it.type }.distinct()
    fun datasets(type: String) = datasets.filter { it.type == type }
    fun startTime(type: String) = datasets(type).minOf { it.segments.first().sampleTime }
    fun endTime(type: String) = datasets(type).maxOf { d -> d.segments.last().let { if (type == "raw") it.sampleTime + it.count / it.rate else it.sampleTime } }
    /** Filter version recorded in VER.FV; logs without it are version 1, unknown newer ones use the latest. */
    val filterVersion get() = info["fv"]?.toInt()?.let { if (it in 1..4) it else 4 } ?: 1
    /** Whole-second data limits and the default analysis window (cropped to the throttle-up time). */
    fun range(type: String): Pair<IntRange, IntRange> {
        val lo = floor(startTime(type)).toInt(); val hi = ceil(endTime(type)).toInt()
        var a = lo; var b = hi
        val t = series("rate.t"); val thr = series("rate.aout")
        if (t != null && thr != null) {
            // Same rule as the official tool, including ignoring a match at the very first sample
            val i = thr.indexOfFirst { it > 0 }; val j = thr.indexOfLast { it > 0 }
            if (i > 0 && j > 0) { a = maxOf(lo, ceil(t[i]).toInt() + 1); b = minOf(hi, floor(t[j]).toInt() - 1) }
        }
        // Use the whole log when the flying time does not overlap any gyro data
        val overlaps = b > a && datasets(type).any { d -> d.segments.any { it.sampleTime < b && it.sampleTime + it.count / it.rate > a } }
        if (!overlaps) { a = lo; b = hi }
        return (lo..hi) to (a..b)
    }
    val primaryGyro: Int? get() {
        val p = params["EK3_PRIMARY"]
        return if (params["AHRS_EKF_TYPE"] == 3.0 && p != null && p >= 0 && p <= 2) p.toInt() else 0
    }
}
