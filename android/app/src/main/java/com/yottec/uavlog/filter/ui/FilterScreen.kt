// SPDX-License-Identifier: GPL-3.0-only
package com.yottec.uavlog.filter.ui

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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yottec.uavlog.Blue
import com.yottec.uavlog.Cyan
import com.yottec.uavlog.Muted
import com.yottec.uavlog.Orange
import com.yottec.uavlog.filter.*
import java.io.File

private val NOTCH_COLORS = listOf(Color(0xFF5CE1A1), Color(0xFFFFD166), Color(0xFFEF6FA8), Color(0xFF4CC9F0))
private val AXES = listOf("X (roll)", "Y (pitch)", "Z (yaw)")
private val SOURCE_COLORS = mapOf(Source.PRE to Blue, Source.POST to Color(0xFF5CE1A1), Source.ESTIMATE to Orange)
private val MODES = listOf(0 to "Static", 1 to "Throttle", 2 to "RPM1", 5 to "RPM2", 3 to "ESC", 4 to "FFT")
private val OPTIONS = listOf(0 to "Double", 4 to "Triple", 6 to "Quintuple", 1 to "Multi-source", 2 to "Loop rate", 3 to "All IMUs", 5 to "Min freq on RPM loss")

/** The Filter review flight tab. */
@Composable fun FilterReviewTab(vm: FilterViewModel, flight: File?) {
    if (flight == null) { Text("Open a flight first."); return }
    LaunchedEffect(flight) { vm.open(flight) }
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

@Composable private fun NumberField(name: String, value: Double, modifier: Modifier = Modifier, set: (Double) -> Unit) {
    var text by remember { mutableStateOf(paramToString(value)) }
    var seen by remember { mutableStateOf(value) }
    if (value != seen) { seen = value; if (text.toDoubleOrNull() != value) text = paramToString(value) }
    OutlinedTextField(text, { typed ->
        text = typed
        typed.toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() && it != value }?.let(set)
    }, label = { Text(name) }, singleLine = true, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable private fun Review(vm: FilterViewModel, session: Session, s: Settings) {
    val log = session.log
    var rpm by remember { mutableStateOf(false) }
    var logX by remember { mutableStateOf(false) }
    TimeSelection(vm, session, s)
    if (log.types.size > 1) Chips("Log", log.types.map { it to if (it == "raw") "Raw IMU" else "Batch" }, { it == s.type }) { vm.selectType(it) }
    Chips("Gyro", log.datasets(s.type).map { it.sensor }.distinct().sorted().map { it to "${it + 1}" }, { it == vm.gyro }) { vm.selectGyro(it) }
    Chips("Axis", AXES.indices.map { it to AXES[it] }, { it == vm.axis }) { vm.selectAxis(it) }
    Chips("", Section.entries.map { it to it.label }, { it == vm.section }) { vm.show(it) }
    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    vm.results.problems.forEach { Text(it, color = Cyan) }
    vm.results.usable?.let { if (it < 0.95) Text("Only ${(it * 100).toInt()}% of the selected time has usable samples (logging gaps).", color = Cyan) }
    val k = if (rpm) 60.0 else 1.0
    val unit = if (rpm) "RPM" else "Hz"
    if (vm.section != Section.TUNE) Chips("Frequency", listOf(false to "Hz", true to "RPM"), { it == rpm }) { rpm = it }
    when (vm.section) {
        Section.SPECTRUM -> SpectrumSection(vm, s, k, unit, logX) { logX = it }
        Section.SPECTROGRAM -> {
            Chips("Data", Source.entries.map { it to it.label }, { it == vm.spectrogramSource }) { vm.showSpectrogram(it) }
            Chips("Amplitude", Scale.entries.map { it to it.label }, { it == s.scale }) { x -> vm.change { it.copy(scale = x) } }
            var logged by remember { mutableStateOf(false) }
            val hasLogged = vm.results.logged.isNotEmpty()
            if (hasLogged) Chips("Overlay", listOf(false to "Calculated", true to "Logged"), { it == logged }) { logged = it }
            val overlays = (if (logged && hasLogged) vm.results.logged else vm.results.tracking).map { NOTCH_COLORS[it.first] to it.second }
            vm.results.spectrogram?.let { Heatmap(it, s.scale.unit, k, unit, overlays, s.start to s.end, Modifier.fillMaxWidth().height(380.dp)) }
        }
        Section.RESPONSE -> {
            Chips("Amplitude", Scale.entries.map { it to it.label }, { it == s.scale }) { x -> vm.change { it.copy(scale = x) } }
            Chips("Axis scale", listOf(false to "Linear", true to "Log"), { it == logX }) { logX = it }
            vm.results.bode?.let { b ->
                val x = DoubleArray(b.freq.size) { b.freq[it] * k }
                Text("Filter magnitude (mean, with minimum and maximum over the selected time)")
                LinePlot(listOf(PlotLine("max", Muted, x, b.ampMax), PlotLine("min", Muted, x, b.ampMin), PlotLine("mean", Orange, x, b.amp)),
                    if (s.scale == Scale.LINEAR) "gain" else "dB", unit, Modifier.fillMaxWidth().height(260.dp), logX)
                Text("Filter phase")
                LinePlot(listOf(PlotLine("max", Muted, x, b.phaseMax), PlotLine("min", Muted, x, b.phaseMin), PlotLine("mean", Blue, x, b.phase)),
                    "degrees", unit, Modifier.fillMaxWidth().height(260.dp), logX)
            }
        }
        Section.TUNE -> TuneSection(vm, session, s)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun TimeSelection(vm: FilterViewModel, session: Session, s: Settings) {
    val log = session.log
    val limits = remember(s.type) { log.range(s.type).first }
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Analysis time ${s.start.toInt()}–${s.end.toInt()} s (log time)", Modifier.weight(1f))
        TextButton({ open = !open }) { Text(if (open) "Hide flight data" else "Change") }
    }
    if (!open) return
    for ((title, names) in listOf("Throttle" to listOf("rate" to "aout"), "Altitude (m)" to listOf("pos" to "alt"),
                                  "Roll and pitch (deg)" to listOf("att" to "roll", "att" to "pitch"))) {
        val lines = remember(log) { names.mapNotNull { (message, field) ->
            val t = log.series("$message.t"); val v = log.series("$message.$field")
            if (t != null && v != null) PlotLine(field, if (field == "pitch") Cyan else Blue, t, v) else null } }
        if (lines.isNotEmpty()) LinePlot(lines, title, "s", Modifier.fillMaxWidth().height(110.dp), selection = s.start to s.end, controls = false)
    }
    val lo = limits.first.toFloat(); val hi = maxOf(limits.last.toFloat(), lo + 1f)
    var range by remember(s.start, s.end) { mutableStateOf(s.start.toFloat()..s.end.toFloat()) }
    RangeSlider(range, { range = it }, valueRange = lo..hi, onValueChangeFinished = {
        val a = kotlin.math.floor(range.start).toDouble(); val b = maxOf(kotlin.math.ceil(range.endInclusive).toDouble(), a + 1)
        vm.change { it.copy(start = a, end = b) }
    })
}

@Composable private fun SpectrumSection(vm: FilterViewModel, s: Settings, k: Double, unit: String, logX: Boolean, setLogX: (Boolean) -> Unit) {
    Chips("Amplitude", Scale.entries.map { it to it.label }, { it == s.scale }) { x -> vm.change { it.copy(scale = x) } }
    Chips("Axis scale", listOf(false to "Linear", true to "Log"), { it == logX }) { setLogX(it) }
    var hidden by remember { mutableStateOf(setOf<Source>()) }
    val available = vm.results.spectra
    Chips("Show", available.keys.map { it to it.label }, { it !in hidden }) { hidden = if (it in hidden) hidden - it else hidden + it }
    val lines = available.filterKeys { it !in hidden }.map { (source, sp) ->
        PlotLine(source.label, SOURCE_COLORS.getValue(source), DoubleArray(sp.freq.size) { sp.freq[it] * k }, sp.axes[vm.axis])
    }
    var shown by remember { mutableStateOf(setOf(0, 1, 2, 3)) }
    val notches = vm.results.marks.map { it.notch }.distinct()
    if (notches.isNotEmpty()) Chips("Notches", notches.map { it to "${it + 1}" }, { it in shown }) { shown = if (it in shown) shown - it else shown + it }
    val marks = vm.results.marks.filter { it.notch in shown }.map { PlotMark(it.mean * k, it.min * k, it.max * k, NOTCH_COLORS[it.notch]) }
    if (lines.isEmpty()) Text("No spectrum for this gyro and time range.", color = Muted)
    else LinePlot(lines, s.scale.unit, unit, Modifier.fillMaxWidth().height(340.dp), logX, marks)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { available.keys.forEach { Text("■ ${it.label}", color = SOURCE_COLORS.getValue(it)) } }
    vm.results.marks.filter { it.notch in shown }.forEach {
        Text("Notch ${it.notch + 1}, harmonic ${it.harmonic}: mean %.1f $unit (%.1f to %.1f)".format(it.mean * k, it.min * k, it.max * k),
            color = NOTCH_COLORS[it.notch], style = MaterialTheme.typography.labelMedium)
    }
    if (Source.PRE !in available) Text("An estimate needs pre-filter data; this log only has post-filter data for this gyro.", color = Muted)
    Text("The estimate applies only the gyro low pass and harmonic notches to the logged pre-filter data. It does not predict flight stability.",
        color = Muted, style = MaterialTheme.typography.labelSmall)
}

@Composable private fun TuneSection(vm: FilterViewModel, session: Session, s: Settings) {
    fun value(name: String) = s.params[name] ?: 0.0
    fun toggle(name: String, bit: Int) = vm.setParam(name, (value(name).toLong() xor (1L shl bit)).toDouble())
    Text("Changes here only affect this analysis and the exported file.", color = Muted)
    NumberField("INS_GYRO_FILTER (low pass, Hz; 0 is off)", value("INS_GYRO_FILTER"), Modifier.fillMaxWidth()) { vm.setParam("INS_GYRO_FILTER", it) }
    var open by remember { mutableStateOf(0) }
    NOTCH_PREFIXES.forEachIndexed { i, prefix ->
        val on = value(prefix + "ENABLE") > 0
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Notch ${i + 1}", Modifier.weight(1f), color = NOTCH_COLORS[i], style = MaterialTheme.typography.titleMedium)
                    TextButton({ open = if (open == i) -1 else i }) { Text(if (open == i) "Collapse" else "Edit") }
                    Switch(on, { vm.setParam(prefix + "ENABLE", if (it) 1.0 else 0.0) })
                }
                if (open != i) return@Column
                Chips("Mode", MODES, { value(prefix + "MODE") == it.toDouble() }) { vm.setParam(prefix + "MODE", it.toDouble()) }
                for (pair in listOf(listOf("FREQ" to "Frequency (Hz)", "BW" to "Bandwidth (Hz)"), listOf("ATT" to "Attenuation (dB)", "REF" to "Reference"),
                                    listOf("FM_RAT" to "Min frequency ratio"))) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (key, name) -> NumberField(name, value(prefix + key), Modifier.weight(1f)) { vm.setParam(prefix + key, it) } }
                    }
                }
                val harmonics = value(prefix + "HMNCS").toLong()
                Chips("Harmonics", (0 until 16).map { it to "${it + 1}" }, { harmonics and (1L shl it) != 0L }) { toggle(prefix + "HMNCS", it) }
                val options = value(prefix + "OPTS").toLong()
                Chips("Options", OPTIONS, { options and (1L shl it) != 0L }) { toggle(prefix + "OPTS", it) }
                if (s.version >= 4 && value(prefix + "MODE") == 3.0) {
                    val mask = value(prefix + "ESCMSK").toLong()
                    Chips("ESC mask (none means all)", (0 until 32).map { it to "${it + 1}" }, { mask and (1L shl it) != 0L }) { toggle(prefix + "ESCMSK", it) }
                }
            }
        }
    }
    OutlinedButton({ vm.resetParams() }) { Text("Reset to values from the log") }

    Text("Analysis settings", style = MaterialTheme.typography.titleMedium)
    if (s.type == "raw") Chips("FFT window", listOf(256, 512, 1024, 2048, 4096, 8192).map { it to "$it" }, { it == s.window }) { w -> vm.change { it.copy(window = w) } }
    else Chips("Windows per batch", listOf(1, 3, 7, 15).map { it to "$it" }, { it == s.windowsPerBatch }) { w -> vm.change { it.copy(windowsPerBatch = w) } }
    Chips("Aliasing", listOf(Aliasing.HIDE to "Off", Aliasing.SHOW to "Include", Aliasing.ONLY to "Only"), { it == s.aliasing }) { a -> vm.change { it.copy(aliasing = a) } }
    NumberField("SCHED_LOOP_RATE (used for aliasing only)", value("SCHED_LOOP_RATE"), Modifier.fillMaxWidth()) { if (it >= 25) vm.setParam("SCHED_LOOP_RATE", it) }
    Chips("Filter version", (1..4).map { it to "$it" }, { it == s.version }) { v -> vm.change { it.copy(version = v) } }
    Text(if (session.log.info["fv"] == null) "The log records no filter version, so version 1 is assumed." else "The log records filter version ${session.log.info["fv"]}.",
        color = Muted, style = MaterialTheme.typography.labelSmall)

    Text("Export", style = MaterialTheme.typography.titleMedium)
    val changed = FILTER_PARAMS.filter { s.params[it] != vm.original[it] }
    if (changed.isEmpty()) Text("No values changed.", color = Muted)
    else changed.forEach { Text("$it: ${paramToString(vm.original[it] ?: 0.0)} → ${paramToString(value(it))}") }
    var everything by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(everything, { everything = it })
        Text("Include all filter parameters, as the web tool does")
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> uri?.let { vm.export(it, everything) } }
    Button({ save.launch("filter.param") }) { Text("Save .param file") }
}
