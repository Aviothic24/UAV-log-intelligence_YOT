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
enum class Source(val label: String) { PRE("Pre-filter"), POST("Post-filter"), ESTIMATE("Estimated") }

/** What is on screen for the current settings. */
class Results(
    val spectra: Map<Source, Spectrum> = emptyMap(), val marks: List<NotchMark> = emptyList(),
    val problems: List<String> = emptyList(), val usable: Double? = null, val bode: Bode? = null,
    val spectrogram: Spectrogram? = null, val tracking: List<Pair<Int, Line>> = emptyList(), val logged: List<Pair<Int, Line>> = emptyList(),
)

class FilterViewModel(app: Application) : AndroidViewModel(app) {
    var session by mutableStateOf<Session?>(null); private set
    var settings by mutableStateOf<Settings?>(null); private set
    var results by mutableStateOf(Results()); private set
    var message by mutableStateOf(""); private set
    var loading by mutableStateOf<Float?>(null); private set
    var busy by mutableStateOf(false); private set
    var gyro by mutableStateOf(0); private set
    var section by mutableStateOf(Section.SPECTRUM); private set
    var spectrogramSource by mutableStateOf(Source.PRE); private set
    var axis by mutableStateOf(0); private set
    var original: Map<String, Double> = emptyMap(); private set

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
                    gyro = log.primaryGyro?.takeIf { p -> log.datasets(type).any { it.sensor == p } } ?: log.datasets(type).first().sensor
                    settings = Settings(type, original, log.filterVersion, window.first.toDouble(), window.last.toDouble())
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
    fun setParam(name: String, value: Double) = change { it.copy(params = it.params + (name to value)) }
    fun resetParams() = change { it.copy(params = original, version = session!!.log.filterVersion) }
    fun selectType(type: String) {
        val log = session?.log ?: return
        val window = log.range(type).second
        if (log.datasets(type).none { it.sensor == gyro }) gyro = log.datasets(type).first().sensor
        change { it.copy(type = type, start = window.first.toDouble(), end = window.last.toDouble()) }
    }
    fun selectGyro(g: Int) { gyro = g; recalculate() }
    fun selectAxis(a: Int) { axis = a; if (section == Section.SPECTROGRAM) recalculate() }
    fun show(s: Section) { section = s; recalculate() }
    fun showSpectrogram(s: Source) { spectrogramSource = s; recalculate() }

    private fun recalculate() {
        val session = session ?: return
        val s = settings ?: return
        val g = gyro; val view = section; val source = spectrogramSource; val a = axis
        calcJob?.cancel()
        calcJob = viewModelScope.launch {
            busy = true
            delay(150)   // collect quick successive edits
            try {
                results = withContext(worker) {
                    val pre = session.dataset(s.type, g, false); val post = session.dataset(s.type, g, true)
                    val spectra = LinkedHashMap<Source, Spectrum>()
                    pre?.let { d -> session.spectrum(s, d)?.let { spectra[Source.PRE] = it } }
                    post?.let { d -> session.spectrum(s, d)?.let { spectra[Source.POST] = it } }
                    ensureActive()
                    pre?.let { d -> session.spectrum(s, d, estimate = true)?.let { spectra[Source.ESTIMATE] = it } }
                    ensureActive()
                    val d = pre ?: post
                    val bode = if (view == Section.RESPONSE && d != null) session.bode(s, d) { !isActive } else null
                    var spectrogram: Spectrogram? = null
                    val tracking = ArrayList<Pair<Int, Line>>(); val logged = ArrayList<Pair<Int, Line>>()
                    if (view == Section.SPECTROGRAM && d != null) {
                        val wanted = if (source == Source.POST) post ?: d else pre ?: d
                        spectrogram = session.spectrogram(s, wanted, a, source == Source.ESTIMATE && pre != null)
                        val notches = session.notches(s)
                        for (n in notches.indices) {
                            for (h in notches[n].harmonics) session.tracking(s, n, h).forEach { tracking += n to it }
                            session.logged(n).forEach { logged += n to it }
                        }
                    }
                    Results(spectra, session.marks(s), session.problems(s), session.usable(s, g), bode, spectrogram, tracking, logged)
                }
                message = ""
            } catch (e: CancellationException) { throw e
            } catch (e: OutOfMemoryError) { results = Results(); message = "Not enough memory. Try a larger FFT window or a shorter log."
            } catch (e: Exception) { results = Results(); message = e.message ?: "Calculation failed" }
            busy = false
        }
    }

    fun export(uri: Uri, everything: Boolean) {
        val s = settings ?: return
        val log = session?.log ?: return
        val only = if (everything) null else FILTER_PARAMS.filter { it in log.params || s.params[it] != original[it] }.toSet()
        val text = exportParams(s.params, s.version, only)
        viewModelScope.launch {
            message = try {
                withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }
                "Parameter file saved. Nothing was sent to the flight controller."
            } catch (e: Exception) { "Could not save: ${e.message}" }
        }
    }
}
