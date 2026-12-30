// SPDX-License-Identifier: GPL-3.0-only
package com.yottec.uavlog.filter.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yottec.uavlog.Blue
import com.yottec.uavlog.Cyan
import com.yottec.uavlog.Muted
import com.yottec.uavlog.Navy
import com.yottec.uavlog.Orange
import com.yottec.uavlog.filter.*
import java.io.File

private val NOTCH_COLORS = listOf(Color(0xFF00743A), Color(0xFF8A5300), Color(0xFFA3155C), Color(0xFF0B6FB0))
private val AXES = listOf("X (roll)", "Y (pitch)", "Z (yaw)")
private val SOURCE_COLORS get() = mapOf(Source.BASELINE to Muted, Source.PRE to Blue, Source.POST to Color(0xFF00743A), Source.UNKNOWN to Color(0xFFB8B8B8),
    Source.ESTIMATE to Orange)
private val TRACE_COLORS = listOf(Color(0xFF2F4DB0), Color(0xFF00743A), Color(0xFF8A5300), Color(0xFFA3155C), Color(0xFF0B6FB0),
    Color(0xFFB84300), Color(0xFF5B21B6), Color(0xFF374151), Color(0xFFB30012))
private val MODES = listOf(0 to "Static", 1 to "Throttle", 2 to "RPM1", 5 to "RPM2", 3 to "ESC", 4 to "FFT")
private val OPTIONS = listOf(0 to "Double", 4 to "Triple", 6 to "Quintuple", 1 to "Multi-source", 2 to "Loop rate", 3 to "All IMUs", 5 to "Min freq on RPM loss")

/** The Filter review flight tab. */
@Composable fun FilterReviewTab(vm: FilterViewModel, flight: File?) {
    if (flight == null) { Text("Open a flight first."); return }
    LaunchedEffect(flight) { vm.open(flight) }
    Orientation(vm.fullScreen != null)
    val session = vm.session
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        vm.loading?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth())
            Text("Reading gyro data from the log"); TextButton({ vm.cancelLoad() }) { Text("Cancel") } }
        if (vm.message.isNotEmpty()) Text(vm.message, color = Cyan)
        if (session == null) { if (vm.loading == null) Button({ vm.retry(flight) }) { Text("Load") } }
        else {
            session.log.warnings.forEach { Text("Log warning: $it", color = Muted, style = MaterialTheme.typography.labelSmall) }
            val s = vm.settings
            if (s == null) NoGyroData(session) else Review(vm, session, s)
        }
    }
}

/** Landscape while a graph is full screen; the previous behaviour otherwise. */
@Composable private fun Orientation(landscape: Boolean) {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(landscape) {
        if (landscape) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            if (landscape && !activity.isChangingConfigurations) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** A graph with a title, and the same graph full screen when asked for. */
@Composable private fun Graph(vm: FilterViewModel, id: String, title: String, content: @Composable (Modifier, Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        TextButton({ vm.fullScreen = id }) { Text("Full screen") }
    }
    if (vm.fullScreen != id) content(Modifier.fillMaxWidth(), false)
    else Dialog({ vm.fullScreen = null }, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Navy) {
            Column(Modifier.fillMaxSize().padding(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f))
                    TextButton({ vm.fullScreen = null }) { Text("Close") }
                }
                content(Modifier.fillMaxWidth().weight(1f), true)
            }
        }
    }
}

@Composable private fun NoGyroData(session: Session) {
    Text("This log has no raw IMU or batch sampler gyro data", style = MaterialTheme.typography.titleMedium)
    Text("Filter review needs high rate gyro samples. The IMU messages in a normal log are too slow and already filtered, so they are not used.")
    Text("To record them, use one method and then fly again:", color = Muted)
    Text("Raw IMU logging: set INS_RAW_LOG_OPT to 9 (first gyro, pre and post filter) and check the board can sustain the logging rate.")
    Text("Batch sampler: set INS_LOG_BAT_MASK to 1 and INS_LOG_BAT_OPT to 4 (pre and post filter).")
    Text("INS_RAW_LOG_OPT in this log: ${session.log.params["INS_RAW_LOG_OPT"]?.let(::paramToString) ?: "not recorded"}   " +
        "INS_LOG_BAT_MASK: ${session.log.params["INS_LOG_BAT_MASK"]?.let(::paramToString) ?: "not recorded"}", color = Muted)
}

@Composable private fun <T> Chips(title: String, options: List<Pair<T, String>>, selected: (T) -> Boolean, pick: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotEmpty()) Text(title, color = Muted)
        options.forEach { (value, name) -> FilterChip(selected(value), { pick(value) }, { Text(name) }) }
    }
}

@Composable private fun NumberField(name: String, value: Double, modifier: Modifier = Modifier, error: Boolean = false, set: (Double) -> Unit) {
    var text by remember { mutableStateOf(paramToString(value)) }
    var seen by remember { mutableStateOf(value) }
    if (value != seen) { seen = value; if (text.toDoubleOrNull() != value) text = paramToString(value) }
    OutlinedTextField(text, { typed ->
        text = typed
        typed.toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() && it != value }?.let(set)
    }, label = { Text(name) }, singleLine = true, modifier = modifier, isError = error || text.toDoubleOrNull() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable private fun Review(vm: FilterViewModel, session: Session, s: Settings) {
    val log = session.log
    TimeSelection(vm, session, s)
    if (log.types.size > 1) Chips("Log", log.types.map { it to if (it == "raw") "Raw IMU" else "Batch" }, { it == s.type }) { vm.selectType(it) }
    Chips("Gyro", log.datasets(s.type).map { it.sensor }.distinct().sorted().map { it to "${it + 1}" }, { it in vm.gyros }) { vm.toggleGyro(it) }
    Chips("Axis", AXES.indices.map { it to AXES[it] }, { it in vm.axes }) { vm.toggleAxis(it) }
    Chips("", Section.entries.map { it to it.label }, { it == vm.section }) { vm.show(it) }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (log.info["fv"] == null && "VERSION" !in s.origins) {
        Text("The log records no filter version. Version ${s.version} is shown.", color = Cyan)
        OutlinedButton({ vm.confirmVersion() }) { Text("Confirm version ${s.version}") }
    }
    StageQuestions(vm, session, s)
    vm.results.notes.forEach { Text(it, color = Cyan, style = MaterialTheme.typography.labelMedium) }
    val k = if (vm.rpm) 60.0 else 1.0
    val unit = if (vm.rpm) "RPM" else "Hz"
    if (vm.section != Section.TUNE) Chips("Frequency", listOf(false to "Hz", true to "RPM"), { it == vm.rpm }) { vm.rpm = it }
    when (vm.section) {
        Section.SPECTRUM -> SpectrumSection(vm, session, s, k, unit)
        Section.SPECTROGRAM -> SpectrogramSection(vm, s, k, unit)
        Section.RESPONSE -> ResponseSection(vm, session, s, k, unit)
        Section.TUNE -> {
            val half = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * 0.45f
            Column(Modifier.height(half).verticalScroll(rememberScrollState())) { SpectrumSection(vm, session, s, k, unit, true) }
            HorizontalDivider()
            Column(Modifier.height(half).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { TuneSection(vm, session, s) }
        }
    }
}

@Composable private fun StageQuestions(vm: FilterViewModel, session: Session, s: Settings) {
    for (d in session.log.datasets(s.type).filter { !it.known }) {
        Text("The log does not say whether gyro ${d.sensor + 1} (instance ${d.instance}) was recorded before or after the filters.", color = Cyan)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ vm.confirmStage(d, false) }) { Text("Pre-filter") }
            OutlinedButton({ vm.confirmStage(d, true) }) { Text("Post-filter") }
        }
    }
}

/** Why there is no simulation, with the ways to resolve it. */
@Composable private fun Blocked(vm: FilterViewModel, session: Session, s: Settings, reasons: List<String>) {
    if (reasons.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("No simulated result yet", style = MaterialTheme.typography.titleMedium)
            reasons.distinct().forEach { Text(it) }
            val missing = neededParams(s.params, s.version, session.log).filter { it !in s.origins }
            if (missing.isNotEmpty()) {
                Text("These would be used, but are not in the log:", color = Muted)
                missing.forEach { Text("$it = ${paramToString(s.params[it] ?: 0.0)}", color = Muted, style = MaterialTheme.typography.labelSmall) }
                OutlinedButton({ vm.accept(missing) }) { Text("Use these values") }
            }
            TextButton({ vm.show(Section.TUNE) }) { Text("Edit or import parameters") }
        }
    }
}

@Composable private fun TimeSelection(vm: FilterViewModel, session: Session, s: Settings) {
    val log = session.log
    val limits = remember(s.type) { log.range(s.type).first }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Analysis time ${s.start.toInt()}–${s.end.toInt()} s (log time)", Modifier.weight(1f))
        TextButton({ vm.timeOpen = !vm.timeOpen }) { Text(if (vm.timeOpen) "Hide flight data" else "Change") }
    }
    if (!vm.timeOpen) return
    val cursor = vm.plot("flight")
    for ((title, names) in listOf("Throttle" to listOf("rate" to "aout"), "Altitude (m)" to listOf("pos" to "alt"),
                                  "Roll and pitch (deg)" to listOf("att" to "roll", "att" to "pitch"))) {
        val lines = remember(log) { names.mapNotNull { (message, field) ->
            val t = log.series("$message.t"); val v = log.series("$message.$field")
            if (t != null && v != null) PlotLine(field, if (field == "pitch") Cyan else Blue, t, v) else null } }
        if (lines.isNotEmpty()) Graph(vm, "flight-$title", title) { m, full ->
            LinePlot(cursor, lines, title, "s", m, full, selection = s.start to s.end) }
    }
    val at = cursor.cursor
    if (at != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ vm.change { it.copy(start = kotlin.math.floor(at), end = maxOf(it.end, kotlin.math.floor(at) + 1)) } }) { Text("Start at cursor") }
        OutlinedButton({ vm.change { it.copy(end = kotlin.math.ceil(at), start = minOf(it.start, kotlin.math.ceil(at) - 1)) } }) { Text("End at cursor") }
    }
    val lo = limits.first.toFloat(); val hi = maxOf(limits.last.toFloat(), lo + 1f)
    var range by remember(s.start, s.end) { mutableStateOf(s.start.toFloat()..s.end.toFloat()) }
    @OptIn(ExperimentalMaterial3Api::class)
    RangeSlider(range, { range = it }, valueRange = lo..hi, onValueChangeFinished = {
        val a = kotlin.math.floor(range.start).toDouble(); val b = maxOf(kotlin.math.ceil(range.endInclusive).toDouble(), a + 1)
        vm.change { it.copy(start = a, end = b) }
    })
}

@Composable private fun SpectrumSection(vm: FilterViewModel, session: Session, s: Settings, k: Double, unit: String, compact: Boolean = false) {
    if (!compact) {
    Chips("Amplitude", Scale.entries.map { it to it.label }, { it == s.scale }) { x -> vm.change { it.copy(scale = x) } }
    Chips("Axis scale", listOf(false to "Linear", true to "Log"), { it == vm.logX }) { vm.logX = it }
    }
    val traces = vm.results.traces
    Chips("Show", traces.map { it.source }.distinct().map { it to it.label }, { it !in vm.hiddenSources }) {
        vm.hiddenSources = if (it in vm.hiddenSources) vm.hiddenSources - it else vm.hiddenSources + it }
    val single = vm.gyros.size == 1 && vm.axes.size == 1
    val lines = traces.filter { it.source !in vm.hiddenSources }.flatMap { trace ->
        vm.axes.sorted().map { a ->
            val name = if (single) trace.source.label else "G${trace.gyro + 1} ${AXES[a].take(1)} ${trace.source.label}"
            val color = if (single) SOURCE_COLORS.getValue(trace.source) else {
                val base = TRACE_COLORS[(trace.gyro * 3 + a) % TRACE_COLORS.size]
                if (trace.source == Source.POST) base.copy(alpha = 0.55f) else base
            }
            PlotLine(name, color, DoubleArray(trace.spectrum.freq.size) { trace.spectrum.freq[it] * k }, trace.spectrum.axes[a],
                dashed = trace.source == Source.ESTIMATE || trace.source == Source.BASELINE)
        }
    }
    val notches = vm.results.marks.map { it.notch }.distinct()
    if (notches.isNotEmpty()) Chips("Notches", notches.map { it to "${it + 1}" }, { it !in vm.hiddenNotches }) {
        vm.hiddenNotches = if (it in vm.hiddenNotches) vm.hiddenNotches - it else vm.hiddenNotches + it }
    val shown = vm.results.marks.filter { it.notch !in vm.hiddenNotches }
    val marks = shown.map { PlotMark(it.mean * k, it.min * k, it.max * k, NOTCH_COLORS[it.notch]) }
    if (lines.isEmpty()) Text("No spectrum for this selection.", color = Muted)
    else Graph(vm, "spectrum", "Gyro spectrum") { m, full ->
        LinePlot(vm.plot("spectrum-$unit-${vm.logX}"), lines, s.scale.unit, unit, m, full, vm.logX, marks) }
    Blocked(vm, session, s, vm.results.blocked)
    vm.results.info.forEach { Text(it, color = Muted, style = MaterialTheme.typography.labelSmall) }
    shown.forEach {
        Text("Notch ${it.notch + 1}, harmonic ${it.harmonic} (calculated): mean %.1f $unit (%.1f to %.1f)".format(it.mean * k, it.min * k, it.max * k),
            color = NOTCH_COLORS[it.notch], style = MaterialTheme.typography.labelMedium)
    }
    Text("Solid lines are logged data. The dashed estimate applies only the gyro low pass and harmonic notches to the logged " +
        "pre-filter data. It does not predict flight stability.", color = Muted, style = MaterialTheme.typography.labelSmall)
}

@Composable private fun SpectrogramSection(vm: FilterViewModel, s: Settings, k: Double, unit: String) {
    Text("Shows gyro ${vm.gyros.min() + 1}, axis ${AXES[vm.axes.min()]}.", color = Muted)
    Chips("Data", listOf(Source.PRE, Source.POST, Source.ESTIMATE).map { it to it.label }, { it == vm.spectrogramSource }) { vm.showSpectrogram(it) }
    Chips("Amplitude", Scale.entries.map { it to it.label }, { it == s.scale }) { x -> vm.change { it.copy(scale = x) } }
    val hasLogged = vm.results.logged.isNotEmpty()
    if (hasLogged) Chips("Overlay", listOf(false to "Calculated", true to "Logged by vehicle"), { it == vm.showLogged }) { vm.showLogged = it }
    val source = if (vm.showLogged && hasLogged) vm.results.logged else vm.results.tracking
    if (source.isNotEmpty()) {
        Chips("Notches", source.map { it.notch }.distinct().sorted().map { it to "${it + 1}" }, { it !in vm.hiddenNotches }) {
            vm.hiddenNotches = if (it in vm.hiddenNotches) vm.hiddenNotches - it else vm.hiddenNotches + it }
        Chips("Harmonics", source.map { it.harmonic }.distinct().sorted().map { it to "$it" }, { it !in vm.hiddenHarmonics }) {
            vm.hiddenHarmonics = if (it in vm.hiddenHarmonics) vm.hiddenHarmonics - it else vm.hiddenHarmonics + it }
    }
    val overlays = source.filter { it.notch !in vm.hiddenNotches && it.harmonic !in vm.hiddenHarmonics }
        .map { NOTCH_COLORS[it.notch] to it.line }
    vm.results.spectrogramNote?.let { Text(it, color = Cyan) }
    vm.results.spectrogram?.let { picture ->
        val kind = if (vm.spectrogramSource == Source.ESTIMATE) "SIMULATED spectrogram" else "Logged spectrogram"
        Graph(vm, "spectrogram", kind) { m, full ->
            Heatmap(vm.plot("spectrogram-$unit"), picture, s.scale.unit, k, unit, overlays, s.start to s.end, m, full) }
    }
}

@Composable private fun ResponseSection(vm: FilterViewModel, session: Session, s: Settings, k: Double, unit: String) {
    Chips("Amplitude", Scale.entries.map { it to it.label }, { it == s.scale }) { x -> vm.change { it.copy(scale = x) } }
    Chips("Axis scale", listOf(false to "Linear", true to "Log"), { it == vm.logX }) { vm.logX = it }
    Chips("Phase", listOf(false to "Unwrapped", true to "±180°"), { it == vm.wrapPhase }) { vm.wrapPhase = it }
    Blocked(vm, session, s, vm.results.responseBlocked)
    val b = vm.results.bode ?: return
    val x = DoubleArray(b.freq.size) { b.freq[it] * k }
    val grey = Color(0xFF8890A0)
    Text("Calculated from the parameters for gyro ${vm.gyros.min() + 1}; not measured.", color = Muted)
    Graph(vm, "magnitude", "SIMULATED filter magnitude") { m, full ->
        LinePlot(vm.plot("magnitude-$unit-${vm.logX}"), listOf(PlotLine("maximum", grey, x, b.ampMax, true),
            PlotLine("minimum", grey, x, b.ampMin, true), PlotLine("mean", Orange, x, b.amp, true)),
            if (s.scale == Scale.LINEAR) "gain" else "dB", unit, m, full, vm.logX) }
    val phase = if (vm.wrapPhase) listOf(PlotLine("mean", Blue, x, DoubleArray(x.size) { ((b.phase[it] + 180).mod(360.0)) - 180 }, true))
        else listOf(PlotLine("maximum", grey, x, b.phaseMax, true), PlotLine("minimum", grey, x, b.phaseMin, true), PlotLine("mean", Blue, x, b.phase, true))
    Graph(vm, "phase", "SIMULATED filter phase") { m, full ->
        LinePlot(vm.plot("phase-$unit-${vm.logX}"), phase, "degrees", unit, m, full, vm.logX) }
}

@Composable private fun TuneSection(vm: FilterViewModel, session: Session, s: Settings) {
    fun value(name: String) = s.params[name] ?: 0.0
    fun origin(name: String) = (s.origins[name] ?: Origin.MISSING).label
    fun toggle(name: String, bit: Int) = vm.setParam(name, (value(name).toLong() xor (1L shl bit)).toDouble())
    val invalid = invalidParams(s.params)
    fun bad(name: String) = invalid.any { it.startsWith("$name ") }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.readImport(it) } }

    Text("Changes here only affect this analysis and the exported file.", color = Muted)
    OutlinedButton({ open.launch(arrayOf("*/*")) }) { Text("Load a parameter file") }
    vm.importPreview?.let { p ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text("${p.values.size} filter parameters found; ${p.ignored} other lines ignored.")
                val differ = p.values.filter { it.value != s.params[it.key] }
                if (differ.isEmpty()) Text("No value differs from the screen.", color = Muted)
                differ.forEach { Text("${it.key}: ${paramToString(value(it.key))} → ${paramToString(it.value)}") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ vm.applyImport() }) { Text("Apply") }
                    TextButton({ vm.cancelImport() }) { Text("Cancel") }
                }
            }
        }
    }
    invalid.forEach { Text(it, color = Cyan) }
    NumberField("Low pass, Hz (${origin("INS_GYRO_FILTER")})", value("INS_GYRO_FILTER"), Modifier.fillMaxWidth(), bad("INS_GYRO_FILTER")) {
        vm.setParam("INS_GYRO_FILTER", it) }
    NOTCH_PREFIXES.forEachIndexed { i, prefix ->
        val on = value(prefix + "ENABLE") > 0
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Notch ${i + 1}", color = NOTCH_COLORS[i], style = MaterialTheme.typography.titleMedium)
                        Text(if (notInFirmware(session.log, prefix) && prefix + "ENABLE" !in s.origins) "not in this firmware"
                             else origin(prefix + "ENABLE"), color = Muted, style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton({ vm.expandedNotch = if (vm.expandedNotch == i) -1 else i }) { Text(if (vm.expandedNotch == i) "Collapse" else "Edit") }
                    Switch(on, { vm.setParam(prefix + "ENABLE", if (it) 1.0 else 0.0) })
                }
                if (vm.expandedNotch == i) {
                    Chips("Mode (${origin(prefix + "MODE")})", MODES, { value(prefix + "MODE") == it.toDouble() }) { vm.setParam(prefix + "MODE", it.toDouble()) }
                    for (pair in listOf(listOf("FREQ" to "Freq Hz", "BW" to "Bandwidth Hz"), listOf("ATT" to "Atten. dB", "REF" to "Reference"),
                                        listOf("FM_RAT" to "Min ratio"))) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { (key, name) ->
                                NumberField("$name (${origin(prefix + key)})", value(prefix + key), Modifier.weight(1f), bad(prefix + key)) {
                                    vm.setParam(prefix + key, it) }
                            }
                        }
                    }
                    val harmonics = value(prefix + "HMNCS").toLong()
                    Chips("Harmonics (${origin(prefix + "HMNCS")})", (0 until 16).map { it to "${it + 1}" }, { harmonics and (1L shl it) != 0L }) {
                        toggle(prefix + "HMNCS", it) }
                    val options = value(prefix + "OPTS").toLong()
                    Chips("Options (${origin(prefix + "OPTS")})", OPTIONS, { options and (1L shl it) != 0L }) { toggle(prefix + "OPTS", it) }
                    if (s.version >= 4 && value(prefix + "MODE") == 3.0) {
                        val mask = value(prefix + "ESCMSK").toLong()
                        Chips("ESC mask, none means all (${origin(prefix + "ESCMSK")})", (0 until 32).map { it to "${it + 1}" },
                            { mask and (1L shl it) != 0L }) { toggle(prefix + "ESCMSK", it) }
                    }
                }
            }
        }
    }
    OutlinedButton({ vm.resetParams() }) { Text("Reset to values from the log") }

    Text("Analysis settings", style = MaterialTheme.typography.titleMedium)
    Chips("Model", listOf(false to "Match web tool", true to "Flight firmware"), { it == s.firmware }) { f -> vm.change { it.copy(firmware = f) } }
    Text(if (s.firmware) "Fixed notch width, 0.48 × rate notch limit and capped low pass, as in current ArduPilot source."
         else "Same calculation as the ArduPilot web tool.", color = Muted, style = MaterialTheme.typography.labelSmall)
    if (s.type == "raw") Chips("FFT window", listOf(256, 512, 1024, 2048, 4096, 8192).map { it to "$it" }, { it == s.window }) { w -> vm.change { it.copy(window = w) } }
    else Chips("Windows per batch", listOf(1, 3, 7, 15).map { it to "$it" }, { it == s.windowsPerBatch }) { w -> vm.change { it.copy(windowsPerBatch = w) } }
    Chips("Aliasing", listOf(Aliasing.HIDE to "Off", Aliasing.SHOW to "Include", Aliasing.ONLY to "Only"), { it == s.aliasing }) { a -> vm.change { it.copy(aliasing = a) } }
    NumberField("Loop rate, Hz, for aliasing (${origin("SCHED_LOOP_RATE")})", value("SCHED_LOOP_RATE"), Modifier.fillMaxWidth(), bad("SCHED_LOOP_RATE")) {
        vm.setParam("SCHED_LOOP_RATE", it) }
    Chips("Filter version (${origin("VERSION")})", (1..4).map { it to "$it" }, { it == s.version }) { vm.setVersion(it) }

    Text("Export", style = MaterialTheme.typography.titleMedium)
    val changed = FILTER_PARAMS.filter { s.params[it] != vm.original[it] }
    if (changed.isEmpty()) Text("No values changed.", color = Muted)
    else changed.forEach { Text("$it: ${paramToString(vm.original[it] ?: 0.0)} → ${paramToString(value(it))}") }
    var everything by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(everything, { everything = it })
        Text("Include all filter parameters, as the web tool does")
    }
    val export = buildExport(s.params, s.origins, s.version, session.log, everything)
    export.problems.forEach { Text("Cannot save yet: $it", color = Cyan) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> uri?.let { vm.export(it, everything) } }
    Button({ save.launch("filter.param") }, enabled = export.text != null) { Text("Save .param file") }
}
