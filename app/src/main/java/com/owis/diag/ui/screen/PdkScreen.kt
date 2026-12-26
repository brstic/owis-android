package com.owis.diag.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.owis.diag.Link
import com.owis.diag.MainViewModel
import com.owis.diag.UiState
import com.owis.diag.data.*
import com.owis.diag.ui.*
import com.owis.diag.ui.theme.Status
import java.util.Locale

private enum class Page(val title: String) { Menu("PDK gearbox"), Diagnose("Faults"), Live("Live data"), Learned("Learned data"), Teach("Teach-in"), Valves("Valve test"), Backup("Backup") }
private val VALVES = listOf("EDS1", "EDS2", "EDS3", "EDS4", "EDS5", "EDS6", "EDS7", "MV1", "MV2", "MV3")
private fun f(v: Double, d: Int = 2) = String.format(Locale.US, "%.${d}f", v)
private fun signed(v: Double) = String.format(Locale.US, "%+.2f", v)

/** The gearbox specialist: what PdkTool does on a PC, on the phone. One menu, one page per job. */
@Composable
fun PdkScreen(ui: UiState, vm: MainViewModel, onBack: () -> Unit, onConnect: () -> Unit, onShare: (List<String>) -> Unit, onOpenDump: () -> Unit, onEditor: (List<String>) -> Unit) {
    val pdk = vm.pdk.collectAsState().value
    var page by rememberSaveable { mutableStateOf(Page.Menu) }
    var confirm by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    val connected = ui.link == Link.Adapter || ui.link == Link.Demo
    val full = pdk.platform == 0
    val idle = !ui.busy
    val leave = { if (pdk.job != null) vm.stop() else { vm.pdkClearMessage(); if (page == Page.Menu) onBack() else page = Page.Menu } }
    BackHandler { leave() }

    Column(Modifier.fillMaxSize()) {
        TopBar(page.title, if (full) "PDK 3000 · Panamera 970" else ui.vehicle?.title, leave) {
            if (pdk.files.isNotEmpty() && pdk.job == null) IconButton(onClick = { onShare(pdk.files) }) { Icon(Icons.Rounded.IosShare, "Share the files") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (pdk.ignitionOff) item { IgnitionCard(vm) }
            pdk.error?.let { item { ErrorBox(it, Icons.Rounded.ErrorOutline) } }
            pdk.result?.let { item { DoneCard(it) } }
            if (!connected && page != Page.Menu && !(page == Page.Learned && pdk.learned != null)) {
                item { EmptyState(Icons.Rounded.UsbOff, "Connect the adapter", "Plug the adapter in, turn the ignition on, then connect.") { BigButton("Connect", Icons.Rounded.Usb, onConnect) } }
                return@LazyColumn
            }
            when (page) {
                Page.Menu -> menu(pdk, full, connected, onConnect, { onEditor(emptyList()) }, { page = Page.Learned; onOpenDump() }) { vm.pdkClearMessage(); page = it }
                Page.Diagnose -> diagnose(pdk, idle, vm) { t, x, go -> confirm = Triple(t, x, go) }
                Page.Live -> live(pdk, idle, vm)
                Page.Learned -> learned(pdk, idle && connected, vm, onEditor)
                Page.Teach -> teach(pdk, idle, full, vm) { t, x, go -> confirm = Triple(t, x, go) }
                Page.Valves -> valves(pdk, idle, vm) { t, x, go -> confirm = Triple(t, x, go) }
                Page.Backup -> backup(pdk, idle, vm) { t, x, go -> confirm = Triple(t, x, go) }
            }
        }
        if (pdk.job != null) BottomBar {
            if (pdk.job == "live") SoftButton("Mark  ${pdk.live?.mark ?: 0}", Icons.Rounded.Flag, vm::pdkMark, Modifier.weight(1f).height(60.dp))
            BigButton("Stop", Icons.Rounded.Stop, { vm.stop() }, Modifier.weight(1f), color = Status.bad, contentColor = Color.White)
        }
    }
    confirm?.let { (t, x, go) -> ConfirmDialog(t, x, "Start", go, { confirm = null }, Icons.Rounded.Engineering) }
}

private typealias Ask = (title: String, text: String, go: () -> Unit) -> Unit

// ---- menu ----------------------------------------------------------------------------------------------------------
private fun LazyListScope.menu(pdk: PdkState, full: Boolean, connected: Boolean, onConnect: () -> Unit, onEditor: () -> Unit, openDumpPage: () -> Unit, go: (Page) -> Unit) {
    if (!connected) item { BigButton("Connect adapter", Icons.Rounded.Usb, onConnect) }
    if (full && !pdk.key) item { ErrorBox("Without owis.keys only the faults and the teach-in work. Live data, learned data and backup need the key file.", Icons.Rounded.Key) }
    item { Panel(padding = 0.dp) {
        val rows = buildList {
            add(Triple(Page.Diagnose, Icons.Rounded.ReportProblem, "Faults with repair hints" + if (full) " and decoded freeze frames" else ""))
            if (full) { add(Triple(Page.Live, Icons.Rounded.Speed, "Shift-rod sensors, pressures, valve currents"))
                add(Triple(Page.Learned, Icons.Rounded.Psychology, "What the gearbox has learned, kilometres and hours")) }
            add(Triple(Page.Teach, Icons.Rounded.School, "Shift rods, then hydraulics, then clutches"))
            if (full) { add(Triple(Page.Valves, Icons.Rounded.Tune, "Move one valve at a time")); add(Triple(Page.Backup, Icons.Rounded.Save, "EEPROM and flash, read-only")) }
        }
        rows.forEachIndexed { i, (p, icon, text) -> if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
            ListRow(icon, p.title, text, { go(p) }) }
    } }
    if (full) item { SectionLabel("Without a car") }
    if (full) item { Panel(padding = 0.dp) {
        ListRow(Icons.AutoMirrored.Rounded.CompareArrows, "EEPROM editor", "Compare control units side by side, change learned values in a copy", onEditor)
        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
        ListRow(Icons.Rounded.FileOpen, "Open a dump", "A quick look at one EEPROM or flash file", openDumpPage)
    } }
    if (!full) item { Text("On this model OWIS knows the faults and the teach-in. The other functions need the memory layout of the Panamera 970's control unit.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

// ---- faults --------------------------------------------------------------------------------------------------------
private fun LazyListScope.diagnose(pdk: PdkState, idle: Boolean, vm: MainViewModel, ask: Ask) {
    if (pdk.job == "diagnose") { item { Loading("Reading the gearbox…") }; return }
    item { BigButton(if (pdk.faults == null) "Diagnose the gearbox" else "Diagnose again", Icons.Rounded.Search, { vm.pdk("diagnose", "", "Diagnosing the gearbox…") }, enabled = idle) }
    val faults = pdk.faults ?: return
    if (pdk.ident.isNotBlank()) item { Text(pdk.ident, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (faults.isEmpty()) { item { EmptyState(Icons.Rounded.CheckCircle, "No faults", "The gearbox has nothing stored.", tint = Status.good, bg = Status.goodBg) }; return }
    faults.forEach { x -> item(key = x.code) { FaultCard(x) } }
    item { SoftButton("Clear the gearbox faults", Icons.Rounded.DeleteSweep, { ask("Clear the gearbox faults?", "Their freeze frames are deleted too. The report of this diagnosis is already saved.") { vm.pdk("clear", "", "Clearing…") } },
        Modifier.fillMaxWidth(), enabled = idle) }
}

@Composable
private fun FaultCard(x: PdkFault) {
    var open by rememberSaveable(x.code) { mutableStateOf(false) }
    val (fg, bg) = severityColors(if (x.present) 2 else 1)
    Panel(onClick = { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) { Pill(x.code, fg, bg); Spacer(Modifier.width(10.dp))
            Text(x.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (x.frames.any { it.isNotEmpty() }) Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "Freeze frame") }
        Text(x.text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        if (x.hint.isNotBlank()) Text("Check: ${x.hint}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        if (open) x.frames.filter { it.isNotEmpty() }.forEach { items ->
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text("When it happened", style = MaterialTheme.typography.titleSmall)
            items.forEach { ValueRow(it.name, (it.value + " " + it.unit).trim()) }
        }
    }
}

@Composable
internal fun ValueRow(name: String, value: String, color: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(name.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (value.isNotBlank()) { Spacer(Modifier.width(12.dp)); Text(value, style = MaterialTheme.typography.titleSmall, color = color, textAlign = TextAlign.End) }
    }
}

// ---- live ----------------------------------------------------------------------------------------------------------
private fun LazyListScope.live(pdk: PdkState, idle: Boolean, vm: MainViewModel) {
    val l = pdk.live
    if (pdk.job != "live") {
        item { Text("Shift slowly P, R, N, D and through the gears, with your foot on the brake. Tap Mark in every position. Everything is recorded in a file you can share.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item { BigButton("Start recording", Icons.Rounded.FiberManualRecord, { vm.pdk("live", "0", "Gearbox live data…") }, enabled = idle) }
        if (pdk.ranges.isNotEmpty()) item { Panel { Text("Range seen", style = MaterialTheme.typography.titleMedium); pdk.ranges.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp)) } } }
    } else if (l == null) item { Loading("Opening the sensor data…") }
    if (l == null) return
    item { Panel {
        Text("Shift rods", style = MaterialTheme.typography.titleMedium)
        for (r in 0 until 4) RodBar(r + 1, l.pos.getOrElse(r) { 0.0 }, l.duty.getOrElse(r) { 0.0 }, (l.stat.getOrElse(r) { 0 } and 8) != 0, pdk.history.getOrElse(r) { emptyList() })
        if (!l.valid) Text("This sample failed its check and is not used.", style = MaterialTheme.typography.bodySmall, color = Status.bad)
    } }
    item { Panel {
        Text("Pressures and supply", style = MaterialTheme.typography.titleMedium)
        l.press.forEachIndexed { i, v -> ValueRow("Pressure sensor ${i + 1}", "${f(v)} bar") }
        l.supply.forEachIndexed { i, v -> val low = i == 0 && v > 0 && (v < 4.5 || v > 5.5) || i == 1 && v > 0 && (v < 7.0 || v > 9.5)
            ValueRow("Sensor supply ${i + 1} (${if (i == 0) "5" else "8.5"} V)", "${f(v)} V", if (low) Status.bad else Color.Unspecified) }
        l.kl30?.let { ValueRow("Battery supply", "${f(it)} V") }
        l.hss.forEachIndexed { i, v -> ValueRow("Actuator supply ${i + 1}", "${f(v)} V") }
    } }
    item { Panel { Text("Valve currents", style = MaterialTheme.typography.titleMedium); l.eds.forEachIndexed { i, v -> ValueRow("EDS${i + 1}", "${f(v, 0)} mA") } } }
    item { Panel {
        Text("Car", style = MaterialTheme.typography.titleMedium)
        l.rpm?.let { ValueRow("Engine speed", "$it rpm") }; l.kmh?.let { ValueRow("Vehicle speed", "${f(it, 1)} km/h") }; l.oil?.let { ValueRow("Gearbox oil", "$it °C") }
    } }
}

@Composable
private fun RodBar(n: Int, mm: Double, duty: Double, fault: Boolean, hist: List<Float>) {
    val color = if (fault) Status.bad else MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Row { Text("Rod $n", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("${signed(mm)} mm", style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace), color = color); Spacer(Modifier.width(12.dp))
            Text("${f(duty, 1)} %", style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp).height(20.dp)) {
            Box(Modifier.fillMaxWidth().height(6.dp).align(Alignment.Center).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant))
            Box(Modifier.width(2.dp).fillMaxHeight().align(Alignment.Center).background(MaterialTheme.colorScheme.outlineVariant))
            val x = ((mm.coerceIn(-12.0, 12.0) + 12) / 24).toFloat()
            Box(Modifier.offset(x = (maxWidth - 20.dp) * x).size(20.dp).clip(CircleShape).background(color))
        }
        if (hist.size > 5) Sparkline(hist, color, Modifier.fillMaxWidth().height(34.dp).padding(top = 6.dp))
        if (fault) Text("Sensor out of range (8…92 %): check the sensor and its wiring.", style = MaterialTheme.typography.bodySmall, color = Status.bad)
    }
}

// ---- learned data --------------------------------------------------------------------------------------------------
private fun LazyListScope.learned(pdk: PdkState, canRead: Boolean, vm: MainViewModel, onEditor: (List<String>) -> Unit) {
    if (pdk.job == "learned" || pdk.job == "analyze") { item { Working(pdk, "Reading learned data…") }; return }
    if (canRead) item { BigButton(if (pdk.learned == null) "Read learned data" else "Read again", Icons.Rounded.Psychology, { vm.pdk("learned", "", "Reading learned data…") }) }
    val d = pdk.learned ?: run { item { Text("Reads the control unit's memory only; nothing in the gearbox changes. The engine may be off or idling.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }; return }
    pdk.files.filter { it.endsWith("_eeprom_ram.bin") || it.endsWith("_EEprom.bin") }.takeIf { it.isNotEmpty() }?.let { f -> item { SoftButton("Compare in the EEPROM editor", Icons.AutoMirrored.Rounded.CompareArrows, { onEditor(f) }, Modifier.fillMaxWidth()) } }
    item { LearnedView(d) }
}

@Composable
private fun LearnedView(d: PdkLearned) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val all = d.need.isEmpty()
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) { IconBadge(if (all) Icons.Rounded.CheckCircle else Icons.Rounded.School, if (all) Status.good else Status.warn, if (all) Status.goodBg else Status.warnBg)
            Spacer(Modifier.width(14.dp)); Text(d.summary, style = MaterialTheme.typography.titleMedium) }
        Spacer(Modifier.height(10.dp))
        listOf("Shift rods" to d.rodsTaught, "Hydraulics" to d.hydraulics, "Clutches" to d.clutches).forEach { (n, ok) -> ValueRow(n, if (ok) "learned" else "not learned", if (ok) Status.good else Status.warn) }
    }
    Panel {
        Text("Control unit", style = MaterialTheme.typography.titleMedium)
        listOf("Software" to listOf(d.sw, d.variant).filter { it.isNotBlank() }.joinToString(" · "), "Market" to when (d.market) { "RW01" -> "RW01 (rest of the world)"; "US01" -> "US01 (USA)"; else -> d.market },
            "Part number" to d.part, "Hardware ID" to d.hardware, "Last programmed" to d.programmed, "VIN stored in it" to d.vin, "Race starts" to d.launch.joinToString(" / "), "Read from" to d.source)
            .filter { it.second.isNotBlank() }.forEach { ValueRow(it.first, it.second) }
    }
    if (d.rods.size == 4) Panel {
        Text("Shift-rod positions (mm)", style = MaterialTheme.typography.titleMedium)
        if (!d.rodsTaught) Text("Default values, not measured ones.", style = MaterialTheme.typography.bodySmall, color = Status.warn)
        Row(Modifier.padding(top = 10.dp)) { listOf("Rod", "Neutral", "End +", "Sync +", "End −", "Sync −").forEachIndexed { i, h -> Text(h, Modifier.weight(if (i == 0) 0.6f else 1f), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = if (i == 0) TextAlign.Start else TextAlign.End) } }
        d.rods.forEachIndexed { r, v -> Row(Modifier.padding(top = 8.dp)) { Text("${r + 1}", Modifier.weight(0.6f), style = MaterialTheme.typography.titleSmall)
            v.forEach { Text(signed(it), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), textAlign = TextAlign.End) } } }
    }
    listOf("Clutches and hydraulics" to d.clutchLines, "Use" to d.usageLines, "Checks" to d.checks).filter { it.second.isNotEmpty() }.forEach { (t, l) ->
        Panel { Text(t, style = MaterialTheme.typography.titleMedium); l.forEach { Text(it.trim().removePrefix("=> ").replaceFirstChar { c -> c.uppercase() }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp)) } }
    }
}

// ---- teach-in ------------------------------------------------------------------------------------------------------
private fun LazyListScope.teach(pdk: PdkState, idle: Boolean, full: Boolean, vm: MainViewModel, ask: Ask) {
    if (pdk.job == "teach") { item { Working(pdk, "Teach-in running…") }; item { Text("Leave the car alone: selector in P, foot off the pedals, engine idling.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }; return }
    val cond = "The gearbox learns new positions and pressures. Engine idling, selector in P, parking brake on, foot off the pedals, gearbox oil 60…100 °C, charger connected, nobody in front of or behind the car." +
        if (full) "" else "\n\nThis teach-in comes from the data of this model but has not been tried on one yet."
    item { Panel { Text("Before you start", style = MaterialTheme.typography.titleMedium)
        listOf("Engine idling, selector in P, parking brake on", "Gearbox oil 60…100 °C", "Foot off brake and accelerator", "Battery charger connected").forEach {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.CheckCircleOutline, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp)); Text(it, style = MaterialTheme.typography.bodyMedium) } } } }
    item { BigButton("Teach everything", Icons.Rounded.School, { ask("Start the full teach-in?", "$cond\n\nOrder: shift rods, hydraulics, clutches.") { vm.pdk("teach", "all", "Teach-in…") } }, enabled = idle) }
    pdk.teach?.forEach { s -> item { Panel {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(if (s.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel, null, tint = if (s.ok) Status.good else Status.bad); Spacer(Modifier.width(10.dp))
            Text("${s.name}: ${s.status}", style = MaterialTheme.typography.titleMedium) }
        s.conditions.sortedBy { it.ok }.forEach { c -> Row(Modifier.padding(top = 8.dp)) { Icon(if (c.ok) Icons.Rounded.Check else Icons.Rounded.Close, if (c.ok) "OK" else "Not met", Modifier.size(18.dp), tint = if (c.ok) Status.good else Status.bad)
            Spacer(Modifier.width(10.dp)); Text(c.text, style = MaterialTheme.typography.bodyMedium, color = if (c.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface) } }
    } } }
    item { SectionLabel("One part only") }
    item { Panel(padding = 0.dp) { listOf(Triple("Shift rods", "rods", "After work on the rods or their sensors"), Triple("Hydraulics", "hydraulics", "Before the clutches"), Triple("Clutches", "clutches", "Needs learned hydraulics")).forEach { (n, a, t) ->
        ListRow(Icons.Rounded.PlayArrow, n, t, { if (idle) ask("Teach the ${n.lowercase()}?", cond) { vm.pdk("teach", a, "Teach-in…") } }) } } }
}

// ---- valves and backup ---------------------------------------------------------------------------------------------
private fun LazyListScope.valves(pdk: PdkState, idle: Boolean, vm: MainViewModel, ask: Ask) {
    if (pdk.job == "valve") { item { Loading("Valve test running…") }; return }
    item { Text("Moves one valve so you can hear or measure it. Ignition on, engine off, selector in P.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    item { Panel(padding = 0.dp) { VALVES.forEachIndexed { i, n -> if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
        ListRow(Icons.Rounded.Tune, n, if (i < 7) "Pressure regulator" else "Solenoid valve", { if (idle) ask("Test $n?", "The control unit moves this valve. Ignition on, engine off, selector in P, parking brake on.") { vm.pdk("valve", "$i", "Testing $n…") } }) } } }
}
private fun LazyListScope.backup(pdk: PdkState, idle: Boolean, vm: MainViewModel, ask: Ask) {
    if (pdk.job == "donor" || pdk.job == "backup") { item { Working(pdk, "Reading the control unit…") }; item { Text("Do not switch the ignition off and do not unplug the adapter.", style = MaterialTheme.typography.bodyMedium, color = Status.bad) }; return }
    val warn = "Ignition on, engine off, car standing, charger connected. The control unit goes into its programming mode and is only read; nothing is written. Afterwards the ignition must be off for 10 seconds."
    item { Text("Reads the gearbox control unit into files. Nothing is written to it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (pdk.elm) item { ErrorBox("The backup needs an OpenPort 2.0. An ELM327 is too slow for it.", Icons.Rounded.Usb) }
    if (pdk.demo) item { ErrorBox("Not in demo mode: there is no real control unit to read.", Icons.Rounded.Science) }
    val on = idle && !pdk.elm && !pdk.demo
    item { Panel(padding = 0.dp) {
        ListRow(Icons.Rounded.Memory, "EEPROM and calibration block", "For a used control unit: everything it has learned", { if (on) ask("Read the EEPROM?", warn) { vm.pdk("donor", "", "Reading the EEPROM…") } })
        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
        ListRow(Icons.Rounded.Save, "Full backup", "The whole flash and the EEPROM; takes many minutes", { if (on) ask("Read everything?", "$warn\n\nThis takes many minutes. Keep the phone charged and close to the car.") { vm.pdk("backup", "", "Full backup…") } })
    } }
    pdk.learned?.let { item { LearnedView(it) } }
}

@Composable
internal fun Working(pdk: PdkState, text: String) = Panel {
    Text(text, style = MaterialTheme.typography.titleMedium)
    if (pdk.progressText.isNotBlank()) Text(pdk.progressText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    val p = pdk.progress; Spacer(Modifier.height(14.dp))
    if (p != null) { LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()); Text("${(p * 100).toInt()} %", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
    else LinearProgressIndicator(Modifier.fillMaxWidth())
}
@Composable
private fun DoneCard(text: String) = Panel { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.CheckCircle, null, tint = Status.good); Spacer(Modifier.width(12.dp)); Text(text, style = MaterialTheme.typography.titleSmall) } }
@Composable
private fun IgnitionCard(vm: MainViewModel) = Panel {
    Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.PowerSettingsNew, null, tint = Status.bad); Spacer(Modifier.width(12.dp)); Text("Switch the ignition OFF for 10 seconds", style = MaterialTheme.typography.titleMedium) }
    Text("The gearbox control unit is still in its programming mode. Until then the car does not drive.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 10.dp))
    SoftButton("Done", Icons.Rounded.Check, vm::pdkIgnitionDone, Modifier.fillMaxWidth())
}
