package com.owis.diag.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.owis.diag.Link
import com.owis.diag.MainViewModel
import com.owis.diag.UiState
import com.owis.diag.data.Fault
import com.owis.diag.data.Fn
import com.owis.diag.data.InputDef
import com.owis.diag.ui.*
import com.owis.diag.ui.theme.SeriesColors
import com.owis.diag.ui.theme.Status

enum class UnitTab(val label: String, val icon: ImageVector) {
    Problems("Problems", Icons.Rounded.ReportProblem),
    Live("Live data", Icons.Rounded.Speed),
    Service("Service", Icons.Rounded.Handyman),
    Tests("Tests", Icons.Rounded.PlayCircleOutline),
    Coding("Coding", Icons.Rounded.Code),
    Info("Info", Icons.Rounded.Info),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnitScreen(ui: UiState, vm: MainViewModel, initial: UnitTab?, onBack: () -> Unit, onConnect: () -> Unit, onShareCsv: () -> Unit) {
    val m = ui.modules.firstOrNull { it.index == ui.unitIndex }
    val name = Names.system(m?.name ?: ui.unit?.name ?: "Control unit")
    val tabs = buildList {
        add(UnitTab.Problems)
        if (m == null || m.live > 0) add(UnitTab.Live)
        if (m != null && m.routines > 0) add(UnitTab.Service)
        if (m != null && m.tests > 0) add(UnitTab.Tests)
        if (m != null && m.coding > 0) add(UnitTab.Coding)
        add(UnitTab.Info)
    }
    var tab by remember(ui.unitIndex) { mutableStateOf(initial?.takeIf { it in tabs } ?: tabs.first()) }
    val connected = ui.link != Link.None
    LaunchedEffect(ui.unitIndex, connected) {
        if (connected && !ui.unitRead && tab == UnitTab.Problems) vm.readUnit()      // open = look at it
    }
    BackHandlerStop(ui, vm)

    Column(Modifier.fillMaxSize()) {
        TopBar(name.name, name.hint, onBack = { if (ui.liveOn || ui.busy) vm.stop(); onBack() })
        val tabStyle = MaterialTheme.typography.titleSmall
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val density = androidx.compose.ui.platform.LocalDensity.current
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val widest = with(density) { tabs.maxOf { measurer.measure(it.label, tabStyle).size.width.toDp().value } }
            val fits = widest + 10f <= maxWidth.value / tabs.size
            val content: @Composable () -> Unit = {
                tabs.forEach { t ->
                    Tab(selected = tab == t, onClick = { if (ui.liveOn) vm.stop(); vm.clearRun(); tab = t }, modifier = Modifier.height(72.dp),
                        selectedContentColor = MaterialTheme.colorScheme.primary, unselectedContentColor = MaterialTheme.colorScheme.primary) {
                        Column(Modifier.padding(horizontal = if (fits) 4.dp else 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(t.icon, null); Spacer(Modifier.height(4.dp))
                            Text(t.label, style = tabStyle, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            if (fits) PrimaryTabRow(selectedTabIndex = tabs.indexOf(tab), containerColor = MaterialTheme.colorScheme.background, tabs = content)
            else PrimaryScrollableTabRow(selectedTabIndex = tabs.indexOf(tab), containerColor = MaterialTheme.colorScheme.background, edgePadding = 8.dp, tabs = content)
        }
        Box(Modifier.weight(1f)) {
            when {
                !connected && tab != UnitTab.Info -> EmptyState(Icons.Rounded.UsbOff, "Connect the adapter",
                    "Plug the adapter into the phone and the car, turn the ignition on, then connect.") {
                    BigButton("Connect", Icons.Rounded.Usb, onConnect)
                }
                ui.unitRead && ui.unit?.present == false && !ui.busy && tab == UnitTab.Problems -> EmptyState(Icons.Rounded.LinkOff,
                    "${name.name} did not answer", "This car may not have this unit, or the ignition is off. Turn the ignition on and try again.",
                    tint = Status.muted, bg = Status.mutedBg) { SoftButton("Try again", Icons.Rounded.Refresh, vm::readUnit) }
                else -> when (tab) {
                    UnitTab.Problems -> ProblemsTab(ui, vm)
                    UnitTab.Live -> LiveTab(ui, vm, onShareCsv)
                    UnitTab.Service -> FunctionsTab(ui, vm, listOf("R"),
                        "Basic settings, adaptations and routines. Follow the workshop manual: the car must meet the conditions each one asks for.")
                    UnitTab.Tests -> FunctionsTab(ui, vm, listOf("A"),
                        "Make a part work for a moment to check it. Engine off, car standing still. A test runs until you tap Stop.")
                    UnitTab.Coding -> FunctionsTab(ui, vm, listOf("C", "W"),
                        "Read coding and adaptation values. Writing changes the control unit: it unlocks with the unit's own key (owis.keys).")
                    UnitTab.Info -> InfoTab(ui, vm, connected)
                }
            }
        }
    }
}

@Composable
private fun BackHandlerStop(ui: UiState, vm: MainViewModel) {
    androidx.activity.compose.BackHandler(enabled = ui.liveOn) { vm.stop() }
}

// ---- Problems ----------------------------------------------------------------------------------------------------

@Composable
private fun ProblemsTab(ui: UiState, vm: MainViewModel) {
    var confirmClear by remember { mutableStateOf(false) }
    var open by remember(ui.unitIndex) { mutableStateOf(-1) }
    val faults = ui.unit?.faults ?: emptyList()
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                !ui.unitRead && ui.busy -> item { Loading("Reading problems…") }
                !ui.unitRead -> item {
                    EmptyState(Icons.Rounded.ReportProblem, "Look for problems", "Reads the faults this unit has stored, with their freeze-frame data.") {
                        BigButton("Read problems", Icons.Rounded.Search, vm::readUnit)
                    }
                }
                faults.isEmpty() -> item {
                    EmptyState(Icons.Rounded.CheckCircle, "No problems", "This unit has nothing stored. All good.", tint = Status.good, bg = Status.goodBg)
                }
                else -> items(faults.size) { i -> FaultCard(faults[i], open == i) { open = if (open == i) -1 else i } }
            }
        }
        if (ui.unitRead) BottomBar {
            if (faults.isNotEmpty()) SoftButton("Clear problems", Icons.Rounded.DeleteSweep, { confirmClear = true }, Modifier.weight(1f), enabled = !ui.busy)
            SoftButton("Read again", Icons.Rounded.Refresh, vm::readUnit, Modifier.weight(1f), enabled = !ui.busy)
        }
    }
    if (confirmClear) ConfirmDialog("Clear problems?",
        "This erases the stored faults in this unit. It does not repair anything: if the cause is still there, the fault comes back.",
        "Clear", vm::clearUnit, { confirmClear = false }, Icons.Rounded.DeleteSweep)
}

@Composable
private fun FaultCard(f: Fault, open: Boolean, onToggle: () -> Unit) {
    val (fg, bg) = severityColors(if (f.sev >= 2) 2 else 1)
    Panel {
        Text(f.text.ifBlank { "Fault ${f.code}" }, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Pill(Names.faultState(f.sev), fg, bg)
            Spacer(Modifier.width(10.dp))
            Text(f.code, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = onToggle) { Text(if (open) "Hide" else "Details") }
        }
        if (open) {
            Spacer(Modifier.height(6.dp))
            if (f.detail.isNotBlank()) {
                Text("Status", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(f.detail, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(10.dp))
            }
            Text("When it happened", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val parts = f.env.split(" | ").map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("more data") }
            if (parts.isEmpty()) Text("No details were saved with this fault.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            parts.forEach { raw ->
                val snap = raw.startsWith("snapshot:")
                val p = raw.removePrefix("snapshot:").trim()
                val (label, value) = when {
                    Regex("""^\d{4}-\d{2}-\d{2}""").containsMatchIn(p) -> "Date" to p
                    p.endsWith("not recorded") -> p.removeSuffix("not recorded").trim() to "not recorded"
                    else -> { val k = valueStart(p); if (k > 0) p.substring(0, k).trim() to p.substring(k).trim() else p to "" }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(label + if (snap) " (snapshot)" else "", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Where the value starts in "Mileage 123456 km": the first number (a minus sign only right before a digit, after a space). */
private fun valueStart(p: String): Int {
    for (i in p.indices) {
        if (p[i].isDigit() && (i == 0 || p[i - 1] == ' ' || p[i - 1] == '-')) return if (i > 0 && p[i - 1] == '-') i - 1 else i
    }
    return -1
}

// ---- Live data ---------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveTab(ui: UiState, vm: MainViewModel, onShareCsv: () -> Unit) {
    val reads = ui.functions.filter { it.cat == "L" }
    var selected by remember(ui.unitIndex, reads.size) { mutableStateOf(reads.take(4).map { it.index }.toSet()) }
    var picking by remember { mutableStateOf(false) }
    val tiles = ui.live.entries.toList()
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (ui.liveOn) "Live" else "${selected.size} of ${reads.size} selected", style = MaterialTheme.typography.titleSmall,
                        color = if (ui.liveOn) Status.good else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    TextButton(onClick = { picking = true }, enabled = !ui.liveOn) {
                        Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Choose")
                    }
                    IconButton(onClick = onShareCsv, enabled = !ui.liveOn && ui.liveHistory.isNotEmpty()) { Icon(Icons.Rounded.IosShare, "Share CSV") }
                }
            }
            if (reads.isEmpty()) item { EmptyState(Icons.Rounded.Speed, "No live values", "This unit has no live data in its database.") }
            else if (tiles.isEmpty()) item {
                if (ui.liveOn && ui.liveRefused >= 6) Surface(shape = CardShape, color = Status.warnBg, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Info, null, tint = Status.warn); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("The unit does not give these values", style = MaterialTheme.typography.titleSmall)
                            Text("It turned the requests down. Choose other values, or try with the engine running.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                else Text(if (ui.liveOn) "Waiting for the first values…" else "Tap Start to watch the selected values. Every reading is also kept for a CSV.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(tiles.chunked(2)) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (label, value) ->
                        val idx = tiles.indexOfFirst { it.key == label }
                        GaugeTile(label, value, ui.liveHistory[label] ?: emptyList(), SeriesColors[idx.coerceAtLeast(0) % SeriesColors.size], Modifier.weight(1f))
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        BottomBar {
            if (ui.liveOn) BigButton("Stop", Icons.Rounded.Stop, vm::stop, color = Status.bad, contentColor = MaterialTheme.colorScheme.surface)
            else BigButton("Start live data", Icons.Rounded.PlayArrow, { vm.startLive(selected.sorted().toIntArray()) },
                enabled = !ui.busy && selected.isNotEmpty())
        }
    }
    if (picking) {
        var q by remember { mutableStateOf("") }
        ModalBottomSheet(onDismissRequest = { picking = false }, containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Choose values", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    if (selected.isNotEmpty()) TextButton(onClick = { selected = emptySet() }) { Text("Clear") }
                    Button(onClick = { picking = false }, shape = RoundedCornerShape(14.dp)) { Text("Done (${selected.size})") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Search ${reads.size} values") }, leadingIcon = { Icon(Icons.Rounded.Search, null) })
            }
            val list = reads.filter { q.isBlank() || it.name.contains(q, true) }
            LazyColumn(Modifier.fillMaxHeight(0.75f).navigationBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(list, key = { it.index }) { f ->
                    Row(Modifier.fillMaxWidth().clickable { selected = if (f.index in selected) selected - f.index else selected + f.index }
                        .padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = f.index in selected, onCheckedChange = { selected = if (it) selected + f.index else selected - f.index })
                        Text(f.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun GaugeTile(key: String, value: Float, history: List<Float>, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val label = key.substringBefore('\u001F'); val unit = key.substringAfter('\u001F', "")
    Surface(modifier, shape = CardShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis, minLines = 2)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(if (value == value.toLong().toFloat() && kotlin.math.abs(value) < 1e9) value.toLong().toString() else "%.2f".format(value),
                    style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (unit.isNotEmpty()) { Spacer(Modifier.width(4.dp))
                    Text(unit, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp)) }
            }
            Spacer(Modifier.height(8.dp))
            Sparkline(history, color, Modifier.fillMaxWidth().height(34.dp))
        }
    }
}

// ---- Service / Tests / Coding: run a function ------------------------------------------------------------------

@Composable
private fun FunctionsTab(ui: UiState, vm: MainViewModel, cats: List<String>, intro: String) {
    val fns = ui.functions.filter { it.cat in cats }
    var q by remember(ui.unitIndex) { mutableStateOf("") }
    var ask by remember { mutableStateOf<Pair<Fn, List<InputDef>>?>(null) }
    var confirm by remember { mutableStateOf<Triple<Fn, DoubleArray?, Array<String>?>?>(null) }
    val start: (Fn) -> Unit = { f ->
        vm.loadInputs(f.index) { ins ->
            when {
                ins.isNotEmpty() -> ask = f to ins
                f.cat in listOf("R", "A", "W") -> confirm = Triple(f, null, null)
                else -> vm.runFunction(f.index, f.name)
            }
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(intro, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (ui.running != null) item { RunCard(ui, vm) }
        if (fns.size > 8) item {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
                placeholder = { Text("Search ${fns.size} functions") }, leadingIcon = { Icon(Icons.Rounded.Search, null) })
        }
        if (fns.isEmpty()) item {
            if (ui.functions.isEmpty()) Loading("Loading functions…")
            else EmptyState(Icons.Rounded.Bolt, "Nothing here", "This unit has no functions of this kind.")
        }
        item {
            val shown = fns.filter { q.isBlank() || it.name.contains(q, true) }
            if (shown.isNotEmpty()) Panel(padding = 0.dp) {
                Spacer(Modifier.height(6.dp))
                shown.forEach { f ->
                    val (kind, icon) = Names.category(f.cat)
                    val write = f.cat == "W"
                    ListRow(icon, f.name, kind, onClick = { if (!ui.busy) start(f) },
                        iconTint = if (write) Status.warn else MaterialTheme.colorScheme.primary,
                        iconBg = if (write) Status.warnBg else MaterialTheme.colorScheme.primaryContainer,
                        trailing = { Icon(Icons.Rounded.PlayArrow, "Run", tint = MaterialTheme.colorScheme.primary) })
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
    ask?.let { (f, ins) ->
        InputDialog(f.name, ins, onDismiss = { ask = null }) { nums, texts ->
            ask = null
            if (f.cat in listOf("R", "A", "W")) confirm = Triple(f, nums, texts) else vm.runFunction(f.index, f.name, nums, texts)
        }
    }
    confirm?.let { (f, nums, texts) ->
        val (title, text) = when (f.cat) {
            "W" -> "Write to the control unit?" to "\"${f.name}\" changes this unit's coding or adaptation. It unlocks with the unit's own key. " +
                "Only write values you know are right for this car — a wrong value can make parts misbehave."
            "A" -> "Run this test?" to "\"${f.name}\" makes a part move or switch. Engine off, car standing still, hands and tools clear. It runs until you tap Stop."
            else -> "Start this routine?" to "\"${f.name}\" runs a procedure in the control unit. Make sure the car meets its conditions (see the workshop manual)."
        }
        ConfirmDialog(title, text, if (f.cat == "W") "Write" else "Start", { vm.runFunction(f.index, f.name, nums, texts) }, { confirm = null },
            if (f.cat == "W") Icons.Rounded.EditNote else Icons.Rounded.Warning)
    }
}

/** The function or job that runs / ran: what it said, and how it ended. */
@Composable
fun RunCard(ui: UiState, vm: MainViewModel) {
    val running = ui.busy && ui.runOk == null
    val (fg, bg) = when { running -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        ui.runOk == true -> Status.good to Status.goodBg; else -> Status.bad to Status.badBg }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (running) Box(Modifier.size(42.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp) }
            else IconBadge(if (ui.runOk == true) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, fg, bg, 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(ui.running ?: "", style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(when { running -> "Running…"; ui.runOk == true -> "Done"; else -> "Did not complete" },
                    style = MaterialTheme.typography.bodyMedium, color = fg)
            }
            if (running) TextButton(onClick = vm::stop) { Text("Stop", color = Status.bad) }
            else IconButton(onClick = vm::clearRun) { Icon(Icons.Rounded.Close, "Close") }
        }
        val all = ui.out.filter { it.isNotBlank() }
        var raw by remember(ui.running) { mutableStateOf(false) }
        val friendly = all.filterNot { it.startsWith("> ") || it.startsWith("< ") || it.startsWith("===") || it.startsWith("[SEED]") }
        val lines = if (raw) all else friendly
        if (lines.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp).heightIn(max = 320.dp).verticalScrollable()) {
                    lines.takeLast(120).forEach { l ->
                        Text(if (raw) l.trim() else l.trim().replace(Regex("""\s*\(([^()]+?)\s*\([^()\s]+\)\)"""), " ($1)").replace(Regex("\\s{2,}"), " "), style = if (raw) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                            fontFamily = if (raw) FontFamily.Monospace else null,
                            color = when { l.contains("[OK]") || l.contains("[DONE]") || l.contains("[JOB DONE]") || l.contains("[UNLOCKED]") -> Status.good
                                l.contains("[FAIL") || l.contains("[ERROR]") || l.contains("[LOCKED]") || l.contains("[JOB FAILED]") -> Status.bad
                                else -> MaterialTheme.colorScheme.onSurface }, modifier = Modifier.padding(vertical = 1.dp))
                    }
                }
            }
        }
        if (all.size > friendly.size) TextButton(onClick = { raw = !raw }) { Text(if (raw) "Hide details" else "Show details (${all.size - friendly.size} lines)") }
    }
}

@Composable
private fun Modifier.verticalScrollable(): Modifier = this.then(Modifier.verticalScroll(rememberScrollState()))

@Composable
fun InputDialog(title: String, ins: List<InputDef>, onDismiss: () -> Unit, onRun: (DoubleArray, Array<String>) -> Unit) {
    val nums = remember { mutableStateListOf<String>().apply { ins.forEach { d -> add(d.choices.firstOrNull()?.first?.toString() ?: "") } } }
    val texts = remember { mutableStateListOf<String>().apply { ins.forEach { _ -> add("") } } }
    AlertDialog(onDismissRequest = onDismiss, shape = RoundedCornerShape(26.dp),
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ins.forEachIndexed { i, d ->
                    when (d.kind) {
                        "choice" -> Column {
                            Text(d.name, style = MaterialTheme.typography.titleSmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                d.choices.forEach { (v, label) -> FilterChip(selected = nums[i] == v.toString(), onClick = { nums[i] = v.toString() }, label = { Text(Names.choice(label)) }) }
                            }
                        }
                        "text", "bytes" -> OutlinedTextField(texts[i], { texts[i] = it }, label = { Text(d.name) }, singleLine = true,
                            supportingText = { if (d.kind == "bytes") Text("Hex bytes, e.g. 0A 1B 2C") }, shape = RoundedCornerShape(12.dp))
                        else -> OutlinedTextField(nums[i], { nums[i] = it.filter { c -> c.isDigit() || c == '.' || c == '-' } },
                            label = { Text(d.name + if (d.unit.isNotBlank()) " (${d.unit})" else "") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                            supportingText = { if (d.max > d.min) Text("%s … %s".format(fmt(d.min), fmt(d.max))) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                }
            }
        },
        confirmButton = {
            val ok = ins.indices.all { i -> ins[i].kind in listOf("text", "bytes") || nums[i].toDoubleOrNull() != null }
            Button(onClick = { onRun(DoubleArray(ins.size) { nums[it].toDoubleOrNull() ?: 0.0 }, texts.toTypedArray()) }, enabled = ok,
                shape = RoundedCornerShape(14.dp)) { Text("Continue") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

private fun fmt(v: Double) = if (v == kotlin.math.floor(v) && kotlin.math.abs(v) < 1e12) v.toLong().toString() else "%.3f".format(v)

// ---- Info ----------------------------------------------------------------------------------------------------------

@Composable
private fun InfoTab(ui: UiState, vm: MainViewModel, connected: Boolean) {
    val m = ui.modules.firstOrNull { it.index == ui.unitIndex }
    val ids = ui.functions.filter { it.cat == "I" || it.cat == "O" }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Panel {
                Text("Identification", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                val ident = ui.unit?.ident.orEmpty()
                if (ident.isNotBlank()) ident.split(" | ", "  ").filter { it.isNotBlank() }.forEach {
                    Text(it.trim(), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                } else Text(if (connected) "Not read yet." else "Connect to read it.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (m != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(listOfNotNull(when (m.link) { 1 -> "K-line"; 2 -> "VW TP 2.0 (behind the gateway)"; else -> "CAN" },
                        ui.unit?.proto?.takeIf { it.isNotBlank() }, "${m.dtcs} known fault codes").joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (connected) { Spacer(Modifier.height(12.dp)); SoftButton("Read again", Icons.Rounded.Refresh, vm::readUnit, Modifier.fillMaxWidth(), enabled = !ui.busy) }
            }
        }
        if (ui.running != null) item { RunCard(ui, vm) }
        if (ids.isNotEmpty() && connected) item {
            Panel(padding = 0.dp) {
                Spacer(Modifier.height(6.dp))
                ids.forEach { f ->
                    val (kind, icon) = Names.category(f.cat)
                    ListRow(icon, f.name, kind, onClick = { if (!ui.busy) vm.runFunction(f.index, f.name) },
                        trailing = { Icon(Icons.Rounded.PlayArrow, "Read", tint = MaterialTheme.colorScheme.primary) })
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}
