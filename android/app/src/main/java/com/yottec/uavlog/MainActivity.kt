package com.yottec.uavlog
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.background
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yottec.uavlog.filter.ui.FilterReviewTab
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
  override fun onCreate(b: Bundle?) {
    installSplashScreen()
    super.onCreate(b)
    if (!Python.isStarted()) Python.start(AndroidPlatform(applicationContext))
    setContent { Skin {
      var intro by rememberSaveable { mutableStateOf(true) }
      Surface(Modifier.fillMaxSize(), color = Navy) {
        if (intro) Intro { intro = false } else Box(Modifier.safeDrawingPadding().padding(horizontal = 4.dp, vertical = 8.dp)) { App(viewModel()) } } } }
  }
}
var dark by mutableStateOf(false)
private fun pick(d: Long, l: Long) = Color(if (dark) d else l)
val Navy: Color get() = Night
val Panel: Color get() = pick(0xFF1F2636, 0xFFE6EAF2)
val Cyan: Color get() = pick(0xFFFF9A6B, 0xFFB4430F)
val Blue: Color get() = pick(0xFFA9BEFF, 0xFF2F4DB0)
val Muted: Color get() = pick(0xFFA3ADC2, 0xFF525C70)
val Ink: Color get() = pick(0xFFFFFFFF, 0xFF141926)
fun dur(s: Double) = if (s <= 60) "%.1f s".format(s) else Math.round(s).let { "%d min %02d s".format(it / 60, it % 60) }

fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
@Composable fun Lines(l: List<String>) = LazyColumn { items(l) { Text(it, Modifier.padding(vertical = 4.dp)) } }

@Composable fun Timeline(s: Store, j: JSONObject) {
  val ev = remember(j) { j.getJSONArray("timeline").objects() }
  LazyColumn { items(ev) { e -> val t = e.getDouble("t").toFloat()
    Text("%s  %s".format(dur(t.toDouble()), e.getString("text")), Modifier.fillMaxWidth().clickable {
      s.from = maxOf(0f, t - 10); s.to = minOf(s.end, t + 10); s.cursor = t; s.go(6) }.padding(vertical = 10.dp)) } }
}

@Composable fun Data(j: JSONObject) {
  val r = j.getJSONObject("report")
  val l = remember(j) {
    val p = r.getJSONObject("parameters").getJSONObject("values"); val m = r.getJSONObject("messages")
    listOf("MESSAGE TYPES") + m.keys().asSequence().sorted().map { "$it: ${m.get(it)}" } +
      "RECORDED PARAMETERS" + p.keys().asSequence().sorted().map { "$it = ${p.get(it)}" }
  }
  Lines(l)
}

@Composable fun Graphs(s: Store, ch: JSONObject, missing: JSONObject?) {
  val groups = remember(ch) { ch.keys().asSequence().toList() }
  val chosen = s.selected ?: (if (s.focus.isNotEmpty()) groups.filter { it in s.focus } else groups.take(3)).toSet()
  fun window(a: Float, width: Float) { val w = width.coerceIn(minOf(0.5f, s.end), s.end)
    s.from = a.coerceIn(0f, s.end - w); s.to = s.from + w }
  Column {
    Row(Modifier.horizontalScroll(rememberScrollState())) { groups.forEach { g ->
      FilterChip(g in chosen, { s.selected = if (g in chosen) chosen - g else chosen + g }, { Text(g) }) } }
    if (missing != null && missing.length() > 0) Text("Not available in this log: " + missing.keys().asSequence().joinToString(", "), color = Muted, style = MaterialTheme.typography.labelSmall)
    Row(Modifier.horizontalScroll(rememberScrollState())) { listOf("Zoom +" to 0.5f, "Zoom −" to 2f).forEach { (n, k) -> TextButton({
        val w = (s.to - s.from) * k; window((s.from + s.to) / 2 - w / 2, w) }) { Text(n) } }
      TextButton({ window(0f, s.end) }) { Text("All") }
      OutlinedButton({ s.panMode = !s.panMode }) { Text(if (s.panMode) "Mode: Pan" else "Mode: Cursor") }
      TextButton({ s.loadFull(chosen) }, enabled = !s.fullBusy) { Text("Full-rate data") } }
    if (s.status.isNotEmpty()) Text(s.status, color = Muted, style = MaterialTheme.typography.labelSmall)
    Text("${dur(s.from.toDouble())} – ${dur(s.to.toDouble())}" + (s.cursor?.let { "  cursor %.2f s".format(it) } ?: ""))
    LazyColumn { items(groups.filter { it in chosen }) { g -> Chart(s, g, ch.getJSONArray(g), ::window) } }
  }
}

// Graph colours are fixed: the same in Light and Dark mode, on an always-dark plot area.
// Order: red, green, yellow, blue, then further colours so that one graph never repeats a colour.
val palette: List<Color> = listOf(0xFFFF3B30, 0xFF00C853, 0xFFFFD600, 0xFF2979FF, 0xFFFF9100, 0xFFB04CFF, 0xFF00E5FF, 0xFFFF80AB,
  0xFFC6FF00, 0xFFA9745B, 0xFF00A38C, 0xFFFF00E5, 0xFF90CAF9, 0xFFB0BEC5, 0xFFC2185B, 0xFF8D8E20).map { Color(it) }
/** Colour of trace i. Beyond the listed colours, hues are spread by the golden angle. */
fun seriesColor(i: Int): Color = palette.getOrNull(i) ?: Color.hsv((i * 137.508f) % 360f, .55f, 1f)
val PlotBg = Color(0xFF141926); val PlotText = Color(0xFFA3ADC2)

fun JSONArray.strs() = (0 until length()).map { getString(it) }

@Composable fun Findings(s: Store, j: JSONObject) {
  val t0 = j.getDouble("t0_s")
  val mods = remember(j) { j.getJSONObject("report").getJSONArray("diagnostics").objects() }
  val order = listOf("critical", "high", "medium", "low", "informational", "insufficient_data")
  val items = remember(j) { mods.flatMap { it.getJSONArray("findings").objects() }.sortedWith(compareBy({ order.indexOf(it.getString("severity")) }, { it.getDouble("start_us") })) }
  LazyColumn {
    item { Text("Total ${items.size}: " + items.groupingBy { it.getString("severity") }.eachCount().entries.joinToString { "${it.key} ${it.value}" } +
      "\nBy category: " + items.groupingBy { it.getString("category") }.eachCount().entries.joinToString { "${it.key} ${it.value}" } +
      "\nBy phase: " + items.groupingBy { it.getString("phase") }.eachCount().entries.joinToString { "${it.key} ${it.value}" }) }
    item { Text("Data availability", style = MaterialTheme.typography.titleSmall)
      mods.forEach { m -> Text("${m.getString("module")}: ${m.getString("status")}" +
        (if (m.isNull("reason")) "" else " (${m.getString("reason")})")) }
      if (items.isEmpty()) Text("No findings were raised by the implemented rules. This is not a statement that the aircraft is healthy.") }
    items(items) { f ->
      val t = (f.getDouble("start_us") / 1e6 - t0).toFloat()
      Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { s.go(s.tab, f) }, colors = CardDefaults.cardColors(containerColor = Panel)) {
        Column(Modifier.padding(12.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) { SevChip(f.getString("severity")); Spacer(Modifier.width(8.dp)); Text(f.getString("title"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall) }
          Text("%.1f s, phase %s, confidence %s".format(t, f.getString("phase"), f.getJSONObject("confidence").getString("level")))
          Text(f.getString("explanation"))
          Text("Evidence: " + f.getJSONArray("evidence").objects().joinToString { "${it.getString("message")}.${it.getString("field")}=${it.get("value")} ${it.getString("unit")}" })
          Text("Criterion: ${f.getString("criterion")}")
          Text("Other explanations: " + f.getJSONArray("alternative_explanations").strs().joinToString("; "))
          Text("Action: ${f.getString("recommended_action")}")
        } } }
  }
}

@Composable fun RootCause(j: JSONObject) {
  val inv = j.getJSONObject("report").optJSONArray("investigations")
  if (inv == null) { Text("Investigation data is not available for this stored analysis. Re-import the log."); return }
  val t0 = j.getDouble("t0_s")
  LazyColumn {
    if (inv.length() == 0) item { Text("No investigation was triggered. This is not a statement that the flight was healthy.") }
    items(inv.objects()) { i -> Column(Modifier.padding(vertical = 8.dp)) {
      Text(i.getString("title"), style = MaterialTheme.typography.titleMedium)
      Text("Observed: " + i.getString("primary_observation"))
      i.getJSONArray("hypotheses").objects().forEach { h ->
        Text("[${h.getString("label")}] ${h.getString("hypothesis")}", style = MaterialTheme.typography.titleSmall)
        Text("Supporting: " + h.getJSONArray("supporting").objects().joinToString("; ") { it.getString("observation") }.ifEmpty { "none" })
        Text("Contradicting: " + h.getJSONArray("contradicting").objects().joinToString("; ") { it.getString("observation") }.ifEmpty { "none" })
        Text("Missing: " + h.getJSONArray("missing_information").strs().joinToString("; ").ifEmpty { "none" }) }
      Text("Timeline: " + i.getJSONArray("timeline").objects().joinToString("; ") { "%.1f s %s".format(it.getDouble("time_us") / 1e6 - t0, it.getString("text")) })
      Text("Inspect: " + i.getJSONArray("inspections_and_tests").strs().joinToString("; "))
      Text("Next: " + i.getString("recommended_next_investigation"))
      Text("Labels grade the evidence; none is a confirmed fault.") } }
  }
}

@Composable fun Actions(j: JSONObject) {
  val r = j.getJSONObject("report"); val recs = r.optJSONArray("recommendations"); val ps = r.optJSONArray("parameter_observations")
  if (recs == null || ps == null) { Text("Recommendations are not available for this stored analysis. Re-import the log."); return }
  LazyColumn {
    item { Text("Recommendations need human engineering review. Nothing is written to the flight controller.") }
    items(recs.objects()) { c -> Column(Modifier.padding(vertical = 6.dp)) {
      Text("[${c.getString("category")}] ${c.getString("title")}", style = MaterialTheme.typography.titleSmall)
      Text("Addresses: " + c.getJSONArray("addresses").strs().joinToString())
      Text("Reason: ${c.getString("reason")}\nExpected: ${c.getString("expected_result")}\nRisk: ${c.getString("risk_or_limitation")}\nVerify: ${c.getString("verification")}\nSpecialist inspection: ${if (c.getBoolean("specialist_inspection")) "yes" else "no"}") } }
    item { Text("Parameter observations (no values proposed)", style = MaterialTheme.typography.titleSmall) }
    items(ps.objects()) { p -> Text("${p.getString("name")}: " + (if (p.isNull("recorded_value")) "not recorded in this log" else "recorded ${p.get("recorded_value")}") +
      ". ${p.getString("relevance")}. Metadata: ${p.getJSONObject("metadata").getString("status")}", Modifier.padding(vertical = 4.dp)) }
  }
}

@Composable fun ExportButtons(s: Store) {
  val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { it?.let { u -> s.export(u, "pdf") } }
  val word = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")) { it?.let { u -> s.export(u, "docx") } }
  Row {
    Button({ pdf.launch(s.reportName("pdf")) }) { Text("PDF (.pdf)") }
    Spacer(Modifier.width(12.dp))
    Button({ word.launch(s.reportName("docx")) }) { Text("Word (.docx)") }
  }
}

private const val EXPORT_PASSWORD = "UAV189"

@Composable fun Reports(s: Store) {
  var typed by remember { mutableStateOf("") }
  var unlocked by remember { mutableStateOf(false) }
  Column(Modifier.padding(top = 12.dp).verticalScroll(rememberScrollState())) {
    if (!unlocked) {
      Text("Enter the password to export the report.")
      OutlinedTextField(typed, { typed = it }, label = { Text("Password") }, singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
      Button({ unlocked = typed == EXPORT_PASSWORD; if (!unlocked) typed = "" }) { Text("Unlock export") }
    } else {
      Text("For satellite maps, enter your Google Maps Static API key. The flight coordinates are then sent to Google and internet is needed.")
      OutlinedTextField(s.mapKey, s::saveMapKey, label = { Text("Google Maps API key (optional)") }, singleLine = true)
      Text("Choose the report format.")
      ExportButtons(s)
      Text(s.status)
    }
  }
}

@Composable fun SettingsScreen(s: Store) {
  var sure by remember { mutableStateOf(false) }
  LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    item { TextButton({ s.screen = "home" }) { Text("< Back") }
      Image(painterResource(R.drawable.logo), "Office logo", Modifier.height(72.dp))
      Text("UAV Log Intelligence", style = MaterialTheme.typography.headlineSmall)
      Text("Version 0.7.1 (analysis engine 0.6.0, ruleset 1.0)", color = Muted)
      Text("About and credits", style = MaterialTheme.typography.titleMedium)
      Text("Author: Rohit Kumar Rathore\nEmail: RohitRathore.uavision@gmail.com\nOrganisation: YOTTEC SYSTEMS PVT LTD.")
      Text("Privacy and data handling", style = MaterialTheme.typography.titleMedium)
      Text("All decoding, diagnostics, graphs and PDF reports run on this device. Flight logs are copied into private app storage and are never uploaded. If you enter a Google Maps API key, exporting a report sends the flight path coordinates to Google. Cloud AI explanations are not part of this app version.")
      Text("Stored data", style = MaterialTheme.typography.titleMedium)
      Button({ if (sure) { s.deleteAll(); sure = false } else sure = true }, enabled = s.progress == null) { Text(if (sure) "Confirm: delete ALL stored flights" else "Delete all stored flights") } }
  }
}

@Composable fun Summary(j: JSONObject) {
  val sm = j.getJSONObject("report").optJSONObject("engineering_summary")
  if (sm == null) { Text("Summary is not available for this stored analysis. Re-import the log."); return }
  val t0 = j.getDouble("t0_s"); val c = sm.getJSONObject("counts"); val total = sm.getInt("total")
  var technical by rememberSaveable { mutableStateOf(false) }
  val names = mapOf("imu" to "Vibration and motion sensors", "ekf" to "Position estimator", "gps" to "GPS", "compass" to "Compass",
    "attitude" to "Attitude control", "control" to "Flight control", "rc" to "Radio link", "events" to "Failsafe events", "power" to "Battery and power")
  val block: @Composable (String, List<String>, String) -> Unit = { title, lines, empty ->
    Column(Modifier.fillMaxWidth().background(Panel.copy(alpha = .92f)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = Cyan)
      if (lines.isEmpty()) Text(empty, color = Muted) else lines.forEach { Text("•  $it") } } }
  val causes: (String) -> List<String> = { k -> sm.getJSONArray(k).objects().map { "${it.getString("hypothesis")} (evidence: ${it.getString("label")})" } }
  val missing = sm.getJSONArray("missing_data").strs().toList()
  LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    item { block(if (total == 0) "No problems flagged by the automatic checks" else "$total item(s) need your attention",
      listOf("Log data quality: ${sm.getString("data_quality")}") + c.keys().asSequence().map { "${it.replaceFirstChar(Char::uppercase)} severity: ${c.getInt(it)}" }.toList(), "") }
    item { block("What we noticed", sm.getJSONArray("primary_anomalies").objects().map { "${it.getString("title")}, at %.0f s (${it.getString("severity")})".format(it.getDouble("start_us")/1e6 - t0) }, "Nothing unusual was flagged.") }
    item { block("Possible reasons (not confirmed)", causes("strongest_explanations"), "No explanation needed.") }
    item { block("Other possible reasons", causes("alternative_explanations"), "None.") }
    item { block("What to inspect", sm.getJSONArray("required_inspections").strs().toList(), "No specific inspection suggested.") }
    item { block("How to confirm", sm.getJSONArray("verification_steps").strs().toList(), "No extra steps suggested.") }
    item { block("Not fully checked", missing.map { val key = it.substringBefore('.'); names[key] ?: key.replaceFirstChar(Char::uppercase) }.distinct(), "Nothing listed.")
      TextButton({ technical = !technical }) { Text(if (technical) "Hide technical detail" else "Show technical detail") }
      if (technical) block("Missing data and limitations", missing, "None.") }
    item { Text(sm.getString("safety_statement"), fontWeight = FontWeight.Bold) }
  }
}

@Composable fun Analysis(s: Store, j: JSONObject) {
  val r = j.getJSONObject("report"); val sm = r.optJSONObject("engineering_summary")
  if (sm == null) { Text("Engineering analysis is not available for this stored analysis. Re-import the log."); return }
  val byId = remember(j) { r.getJSONArray("diagnostics").objects().flatMap { it.getJSONArray("findings").objects() }.associateBy { it.getString("id") } }
  LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    item { Text("Engineering Flight Analysis", style = MaterialTheme.typography.titleMedium)
      Text("Observations come from deterministic rules. A single threshold crossing is never treated as proof of a physical fault.", color = Muted) }
    items(sm.getJSONArray("categories").objects()) { c ->
      Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel)) { Column(Modifier.padding(12.dp)) {
        Text(c.getString("title"), style = MaterialTheme.typography.titleSmall)
        Text("Status: " + c.getString("status").replace('_', ' '), color = Blue)
        c.getJSONArray("findings").strs().forEach { id -> byId[id]?.let { f -> TextButton({ s.go(s.tab, f) }) { Text("${f.getString("severity")}: ${f.getString("title")}") } } }
        Text("Not implemented: " + c.getJSONArray("not_implemented").strs().joinToString("; "), color = Muted, style = MaterialTheme.typography.labelSmall) } } }
  }
}

@Composable fun App(s: Store) {
  val j = s.open; val d = s.detail
  val pages = rememberSaveableStateHolder()
  when {
    j != null && d != null -> { BackHandler { s.back() }; Box(Modifier.fillMaxSize()) { PenSketch("rc"); FindingDetail(s, j, d) } }
    j != null -> {
      BackHandler { s.back() }
      FlightShell(s.tab, { s.go(it) }) {
        if (s.tab != 6) PenSketch(listOf("airframe", "fc", "motor", "gps", "power", "rc", "gps", "rc", "fc", "motor", "airframe")[s.tab])
        // Keeps each page's scroll position and open sections while you move between pages.
        pages.SaveableStateProvider("${s.openDir?.name}:${s.tab}") { when (s.tab) { 0 -> Overview(j); 1 -> Summary(j); 2 -> Analysis(s, j); 3 -> Findings(s, j); 4 -> RootCause(j); 5 -> Actions(j)
          6 -> Graphs(s, j.getJSONObject("channels"), j.optJSONObject("missing")); 7 -> Timeline(s, j); 8 -> Data(j); 9 -> FilterReviewTab(viewModel(), s.openDir); else -> Reports(s) } }
      }
    }
    s.screen == "settings" -> { BackHandler { s.screen = "home" }; Box(Modifier.fillMaxSize()) { PenSketch("fc"); SettingsScreen(s) } }
    else -> Home(s)
  }
}
