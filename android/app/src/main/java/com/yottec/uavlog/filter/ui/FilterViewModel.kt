// SPDX-License-Identifier: GPL-3.0-only
package com.yottec.uavlog.filter.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import com.yottec.uavlog.Listener
import com.yottec.uavlog.filter.*
import kotlinx.coroutines.*
import java.io.File

enum class Section(val label: String) { SPECTRUM("Spectrum"), SPECTROGRAM("Spectrogram"), RESPONSE("Response"), TUNE("Tune") }
enum class Source(val label: String) {
    PRE("Logged pre-filter"), POST("Logged post-filter"), UNKNOWN("Logged, stage not confirmed"), BASELINE("Before (log values)"), ESTIMATE("SIMULATED estimate")
}

class Trace(val gyro: Int, val source: Source, val spectrum: Spectrum)
class Tracked(val notch: Int, val harmonic: Int, val line: Line)

/** What is on screen for the current settings. */
class Results(
    val traces: List<Trace> = emptyList(), val marks: List<NotchMark> = emptyList(),
    val info: List<String> = emptyList(), val notes: List<String> = emptyList(),
    /** Why there is no estimate, per selected gyro. */
    val blocked: List<String> = emptyList(),
    val responseBlocked: List<String> = emptyList(),
    val bode: Bode? = null, val spectrogram: Spectrogram? = null, val spectrogramNote: String? = null,
    val tracking: List<Tracked> = emptyList(), val logged: List<Tracked> = emptyList(),
)

/** Zoom, pan and cursor of one graph. Kept here so that rotating the phone does not reset them. */
class PlotState {
    var view by mutableStateOf<Pair<Double, Double>?>(null)
    var cursor by mutableStateOf<Double?>(null)
    var viewY by mutableStateOf<Pair<Double, Double>?>(null)
    var cursorY by mutableStateOf<Double?>(null)
}

class ImportPreview(val values: Map<String, Double>, val ignored: Int)

class FilterViewModel(app: Application) : AndroidViewModel(app) {
    var session by mutableStateOf<Session?>(null); private set
    var settings by mutableStateOf<Settings?>(null); private set
    var results by mutableStateOf(Results()); private set
    var message by mutableStateOf(""); private set
    var loading by mutableStateOf<Float?>(null); private set
    var busy by mutableStateOf(false); private set
    var importPreview by mutableStateOf<ImportPreview?>(null); private set
    var gyros by mutableStateOf(setOf(0)); private set
    var axes by mutableStateOf(setOf(0)); private set
    var section by mutableStateOf(Section.SPECTRUM); private set
    var spectrogramSource by mutableStateOf(Source.PRE); private set
    var original: Map<String, Double> = emptyMap(); private set

    // View choices
    var rpm by mutableStateOf(false)
    var logX by mutableStateOf(false)
    var wrapPhase by mutableStateOf(false)
    var hiddenSources by mutableStateOf(setOf<Source>())
    var hiddenNotches by mutableStateOf(setOf<Int>())
    var hiddenHarmonics by mutableStateOf(setOf<Int>())
    var showLogged by mutableStateOf(false)
    var expandedNotch by mutableStateOf(0)
    var timeOpen by mutableStateOf(false)
    var fullScreen by mutableStateOf<String?>(null)
    private val plots = HashMap<String, PlotState>()
    fun plot(key: String) = plots.getOrPut(key) { PlotState() }

    private var dir: File? = null
    private var listener: Listener? = null
    private var loadJob: Job? = null
    private var calcJob: Job? = null
    private val worker = Dispatchers.Default.limitedParallelism(1)

    /** Loads the stored flight in [flight]; does nothing if it is already loaded. */
    fun open(flight: File) {
        if (flight == dir && (session != null || loading != null)) return
        loadJob?.cancel(); calcJob?.cancel(); listener?.stop = true
        dir = flight; session = null; settings = null; results = Results(); message = ""; loading = 0f
        plots.clear(); fullScreen = null; importPreview = null; hiddenSources = emptySet(); hiddenNotches = emptySet(); hiddenHarmonics = emptySet()
        val l = Listener { loading = it }; listener = l
        loadJob = viewModelScope.launch {
            try {
                val s = withContext(Dispatchers.IO) {
                    val cache = File(flight, "filter")
                    Python.getInstance().getModule("uavlog.filterdata").callAttr("extract", File(flight, "log.bin").path, cache.path, l)
                    Session(LogData(cache))
                }
                ensureActive()
                session = s
                val log = s.log
                original = initialParams(log)
                if (log.datasets.isNotEmpty()) {
                    val type = if ("raw" in log.types) "raw" else log.types.first()
                    val window = log.range(type).second
                    val first = log.primaryGyro?.takeIf { p -> log.datasets(type).any { it.sensor == p } } ?: log.datasets(type).first().sensor
                    gyros = setOf(first); axes = setOf(0)
                    settings = Settings(type, original, log.filterVersion, window.first.toDouble(), window.last.toDouble(), origins = originsOf(log))
                    recalculate()
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { message = if (l.stop) "Cancelled" else "Could not read gyro data: ${e.message}"; dir = null
            } finally { if (listener === l) loading = null }
        }
    }
    fun cancelLoad() { listener?.stop = true }
    fun retry(flight: File) { dir = null; open(flight) }

    fun change(update: (Settings) -> Settings) { settings = settings?.let(update); recalculate() }
    fun setParam(name: String, value: Double) = change { it.copy(params = it.params + (name to value), origins = it.origins + (name to Origin.EDITED)) }
    fun accept(names: List<String>) = change { s -> s.copy(origins = s.origins + names.associateWith { Origin.ACCEPTED }) }
    fun setVersion(v: Int) = change { it.copy(version = v, origins = it.origins + ("VERSION" to Origin.EDITED)) }
    fun confirmVersion() = accept(listOf("VERSION"))
    fun confirmStage(d: Dataset, post: Boolean) { d.post = post; d.known = true; recalculate() }
    fun resetParams() = change { it.copy(params = original, version = session!!.log.filterVersion, origins = originsOf(session!!.log)) }
    fun selectType(type: String) {
        val log = session?.log ?: return
        val window = log.range(type).second
        val present = log.datasets(type).map { it.sensor }.toSet()
        gyros = gyros.intersect(present).ifEmpty { setOf(present.min()) }
        change { it.copy(type = type, start = window.first.toDouble(), end = window.last.toDouble()) }
    }
    fun toggleGyro(g: Int) { gyros = if (g in gyros) (gyros - g).ifEmpty { gyros } else gyros + g; recalculate() }
    fun toggleAxis(a: Int) { axes = if (a in axes) (axes - a).ifEmpty { axes } else axes + a; if (section == Section.SPECTROGRAM) recalculate() }
    fun show(s: Section) { section = s; recalculate() }
    fun showSpectrogram(s: Source) { spectrogramSource = s; recalculate() }

    private fun recalculate() {
        val session = session ?: return
        val chosen = settings ?: return
        val selected = gyros.sorted(); val view = section; val source = spectrogramSource; val axis = axes.min()
        calcJob?.cancel()
        calcJob = viewModelScope.launch {
            busy = true
            delay(120)   // collect quick successive edits
            try {
                results = withContext(worker) {
                    val log = session.log
                    val notes = ArrayList<String>()
                    // Folding needs the loop rate; never assume one
                    val s = if (chosen.aliasing != Aliasing.HIDE && "SCHED_LOOP_RATE" !in chosen.origins) {
                        notes += "Aliasing is off: the loop rate is not in the log. Enter it under Tune."
                        chosen.copy(aliasing = Aliasing.HIDE)
                    } else chosen
                    val traces = ArrayList<Trace>(); val info = ArrayList<String>(); val blocked = ArrayList<String>()
                    for (g in selected) {
                        val of = log.datasets(s.type).filter { it.sensor == g }
                        for (d in of) {
                            ensureActive()
                            val from = if (!d.known) Source.UNKNOWN else if (d.post) Source.POST else Source.PRE
                            val why = session.whyEmpty(s, d)
                            if (why != null) { notes += "Gyro ${g + 1}, ${from.label.lowercase()}: $why"; continue }
                            session.spectrum(s, d)?.let { traces += Trace(g, from, it) }
                        }
                        val pre = session.dataset(s.type, g, false)
                        val reasons = if (pre == null) listOf("There is no pre-filter data.") else session.blockers(s, pre)
                        if (reasons.isEmpty()) {
                            if (session.whyEmpty(s, pre!!) == null) session.spectrum(s, pre, estimate = true)?.let { traces += Trace(g, Source.ESTIMATE, it) }
                            if (s.params != original && session.whyEmpty(s, pre) == null)
                                session.spectrum(s.copy(params = original), pre, estimate = true)?.let { traces += Trace(g, Source.BASELINE, it) }
                        } else blocked += reasons.map { "Gyro ${g + 1}: $it" }
                        (pre ?: of.firstOrNull())?.let { d ->
                            val sp = session.spectraOf(d, s)
                            val used = session.usable(s, g)
                            info += "Gyro ${g + 1}: %.0f Hz sample rate, %.2f Hz resolution, %d windows".format(sp.rate, sp.resolution, sp.count) +
                                (used?.let { ", %.0f%% of the selection usable".format(it * 100) } ?: "") +
                                (if (sp.skipped > 0) ", ${sp.skipped} windows skipped for invalid samples" else "")
                        }
                    }
                    ensureActive()
                    val main = selected.first()
                    val pre = session.dataset(s.type, main, false); val post = session.dataset(s.type, main, true)
                    val data = pre ?: post
                    var bode: Bode? = null
                    val responseBlocked = session.blockers(s, null)
                    if (view == Section.RESPONSE && data != null && responseBlocked.isEmpty()) bode = session.bode(s, data) { !isActive }
                    var spectrogram: Spectrogram? = null; var spectrogramNote: String? = null
                    val tracking = ArrayList<Tracked>(); val logged = ArrayList<Tracked>()
                    // Notch markers are only drawn from values that are logged or confirmed
                    fun confirmed(notch: Int) = neededParams(s.params, s.version, log).none { it.startsWith(NOTCH_PREFIXES[notch]) && it !in s.origins }
                    if (view == Section.SPECTROGRAM && data != null) {
                        val wanted = when (source) { Source.POST -> post; else -> pre }
                        val reasons = if (source == Source.ESTIMATE && wanted != null) session.blockers(s, wanted) else emptyList()
                        when {
                            wanted == null -> spectrogramNote = "This gyro has no ${if (source == Source.POST) "post" else "pre"}-filter data."
                            reasons.isNotEmpty() -> spectrogramNote = "No simulated spectrogram: ${reasons.joinToString(" ")}"
                            session.whyEmpty(s.copy(start = -1e18, end = 1e18), wanted) != null ->
                                spectrogramNote = session.whyEmpty(s.copy(start = -1e18, end = 1e18), wanted)
                            else -> spectrogram = session.spectrogram(s, wanted, axis, source == Source.ESTIMATE)
                        }
                        val notches = session.notches(s)
                        for (n in notches.indices) {
                            if (confirmed(n)) for (h in notches[n].harmonics) session.tracking(s, n, h).forEach { tracking += Tracked(n, h, it) }
                            session.logged(n).forEachIndexed { i, line -> logged += Tracked(n, i + 1, line) }
                        }
                    }
                    Results(traces, session.marks(s).filter { confirmed(it.notch) }, info, notes + session.caveats(s), blocked, responseBlocked,
                        bode, spectrogram, spectrogramNote, tracking, logged)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: OutOfMemoryError) { results = Results(); message = "Not enough memory. Try a larger FFT window or a shorter log."
            } catch (e: Exception) { results = Results(); message = e.message ?: "Calculation failed" }
            busy = false
        }
    }

    /** Reads a parameter file and shows what it would change; nothing is applied yet. */
    fun readImport(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.bufferedReader().use { r ->
                        val buffer = CharArray(1_000_000); var n = 0
                        while (n < buffer.size) { val read = r.read(buffer, n, buffer.size - n); if (read < 0) break; n += read }
                        String(buffer, 0, n)
                    }
                }
                val (values, ignored) = parseParams(text)
                if (values.isEmpty()) message = "That file has no filter parameters." else importPreview = ImportPreview(values, ignored)
            } catch (e: Exception) { message = "Could not read the file: ${e.message}" }
        }
    }
    fun applyImport() {
        val p = importPreview ?: return
        importPreview = null
        change { s -> s.copy(params = s.params + p.values, origins = s.origins + p.values.keys.associateWith { Origin.IMPORTED }) }
    }
    fun cancelImport() { importPreview = null }

    fun export(uri: Uri, all: Boolean) {
        val s = settings ?: return
        val log = session?.log ?: return
        val text = buildExport(s.params, s.origins, s.version, log, all).text ?: return
        viewModelScope.launch {
            message = try {
                withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }
                "Parameter file saved. Nothing was sent to the flight controller."
            } catch (e: Exception) { "Could not save: ${e.message}" }
        }
    }
}
