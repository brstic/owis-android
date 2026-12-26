package com.owis.diag.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.owis.diag.AdapterKind
import com.owis.diag.AdapterPrefs
import com.owis.diag.Link
import com.owis.diag.UiState
import com.owis.diag.ui.*
import com.owis.diag.ui.theme.Status

/** A Bluetooth device that could be the ELM327 / vLinker. */
data class PairedDevice(val name: String, val address: String, val ble: Boolean = false, val rssi: Int? = null,
                        val obd: Boolean = false, val paired: Boolean = true)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectSheet(ui: UiState, paired: List<PairedDevice>, nearby: List<PairedDevice>, scanning: Boolean,
                 onDismiss: () -> Unit, onAdapter: (AdapterPrefs) -> Unit, onConnect: () -> Unit, onDemo: () -> Unit,
                 onDisconnect: () -> Unit, onScan: () -> Unit, onBluetoothSettings: () -> Unit, onWifiSettings: () -> Unit) {
    // always fully open: the device list and the Connect button are below the fold, and a half-open sheet
    // fell back to half height whenever the list changed (search, permission dialog)
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            if (ui.link == Link.None) {
                val a = ui.adapter
                Text("Connect to your car", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(14.dp))
                val isElm = a.kind != AdapterKind.OpenPort
                var lastElm by rememberSaveable { mutableStateOf(if (isElm) a.kind else AdapterKind.ElmUsb) }
                LaunchedEffect(a.kind) { if (a.kind != AdapterKind.OpenPort) lastElm = a.kind }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdapterChoice(Icons.Rounded.Usb, "OpenPort 2.0", "Tactrix · USB", !isElm, Modifier.weight(1f)) { onAdapter(a.copy(kind = AdapterKind.OpenPort)) }
                    AdapterChoice(Icons.Rounded.Bolt, "vLinker", "Vgate", isElm && a.vlinker, Modifier.weight(1f)) {
                        onAdapter(a.copy(kind = if (isElm) a.kind else AdapterKind.ElmUsb, vlinker = true)) }
                    AdapterChoice(Icons.Rounded.Cable, "ELM327", "and compatible", isElm && !a.vlinker, Modifier.weight(1f)) {
                        onAdapter(a.copy(kind = if (isElm) a.kind else lastElm, vlinker = false)) }
                }
                val name = if (a.vlinker) "vLinker" else "ELM327"
                AnimatedVisibility(isElm) {
                    Column {
                        Text("How does it connect?", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinkChoice(Icons.Rounded.Usb, "USB", a.kind == AdapterKind.ElmUsb, Modifier.weight(1f)) { onAdapter(a.copy(kind = AdapterKind.ElmUsb)) }
                            LinkChoice(Icons.Rounded.Bluetooth, "Bluetooth", a.kind == AdapterKind.ElmBluetooth, Modifier.weight(1f)) { onAdapter(a.copy(kind = AdapterKind.ElmBluetooth)) }
                            LinkChoice(Icons.Rounded.Wifi, "Wi-Fi", a.kind == AdapterKind.ElmWifi, Modifier.weight(1f)) { onAdapter(a.copy(kind = AdapterKind.ElmWifi)) }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                when (a.kind) {
                    AdapterKind.OpenPort -> {
                        Step(1, Icons.Rounded.Usb, "Plug the OpenPort 2.0 into the phone", "Use a USB-OTG cable")
                        Step(2, Icons.Rounded.Cable, "Plug it into the car", "The diagnostic socket, under the dashboard on the driver's side")
                        Step(3, Icons.Rounded.Key, "Turn the ignition on", "Leave the engine off; a battery charger helps")
                    }
                    AdapterKind.ElmUsb -> {
                        Step(1, Icons.Rounded.Usb, "Plug the $name into the phone", "Use a USB-OTG cable; on a vLinker set the switch to USB")
                        Step(2, Icons.Rounded.Cable, "Plug it into the car", "The diagnostic socket, under the dashboard on the driver's side")
                        Step(3, Icons.Rounded.Key, "Turn the ignition on", "Leave the engine off")
                    }
                    AdapterKind.ElmBluetooth -> {
                        Step(1, Icons.Rounded.Cable, "Plug the $name into the car", "Then turn the ignition on, engine off")
                        Step(2, Icons.Rounded.Bluetooth, "Find it below", "Tap Search, then choose it. Some adapters ask for a PIN: 1234 or 0000")
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)) {
                            Text("Your adapter", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (scanning) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text("Searching…", style = MaterialTheme.typography.labelLarge) }
                            else TextButton(onClick = onScan) { Icon(Icons.Rounded.BluetoothSearching, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Search") }
                        }
                        val known = paired.map { it.address }.toSet()
                        val found = paired + nearby.filter { it.address !in known }
                        // the adapter used last time stays on the list (a BLE adapter is never "paired", so it would vanish)
                        val last = if (a.btAddress.isNotBlank() && found.none { it.address == a.btAddress })
                            listOf(PairedDevice(a.btName, a.btAddress, ble = a.btLe, obd = true, paired = false)) else emptyList()
                        val withLast = last + found
                        // phones, watches, beacons ... without a name are noise: shown only on request
                        var showAll by remember { mutableStateOf(false) }
                        val useful = withLast.filter { it.name.isNotBlank() || it.obd || it.address == a.btAddress }
                        val all = if (showAll) withLast else useful
                        if (all.isEmpty()) Text(if (scanning) "Looking for adapters nearby…" else "Tap Search with the adapter plugged in and the ignition on.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        all.forEach { d ->
                            val on = d.address == a.btAddress
                            val pick = { onAdapter(a.copy(btAddress = d.address, btName = d.name, btLe = d.ble)) }
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { pick() }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = on, onClick = { pick() })
                                Spacer(Modifier.width(6.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(d.name.ifBlank { "Unnamed device" }, style = MaterialTheme.typography.titleSmall)
                                    Text(listOfNotNull(if (d in last) "used last time" else if (d.obd) "OBD adapter" else null, if (d.paired) "paired" else null,
                                        d.rssi?.let { r -> when { r >= -65 -> "very close"; r >= -80 -> "nearby"; else -> "far" } },
                                        if (d.ble) "Bluetooth LE" else null, d.address).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        val hidden = withLast.size - useful.size
                        if (hidden > 0 && !showAll) TextButton(onClick = { showAll = true }) {
                            Icon(Icons.Rounded.ExpandMore, null); Spacer(Modifier.width(8.dp)); Text("Show $hidden unnamed device" + if (hidden == 1) "" else "s") }
                        TextButton(onClick = onBluetoothSettings) { Icon(Icons.Rounded.SettingsBluetooth, null); Spacer(Modifier.width(8.dp)); Text("Bluetooth settings") }
                    }
                    AdapterKind.ElmWifi -> {
                        Step(1, Icons.Rounded.Cable, "Plug the $name into the car", "Then turn the ignition on, engine off")
                        Step(2, Icons.Rounded.Wifi, "Join the adapter's Wi-Fi", "Often called \"WiFi_OBDII\" or \"V-LINK\". It has no internet; that is normal.")
                        TextButton(onClick = onWifiSettings) { Icon(Icons.Rounded.Wifi, null); Spacer(Modifier.width(8.dp)); Text("Open Wi-Fi settings") }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(a.wifiHost, { onAdapter(a.copy(wifiHost = it.trim())) }, Modifier.weight(2f), singleLine = true,
                                label = { Text("Address") }, shape = RoundedCornerShape(12.dp))
                            OutlinedTextField(a.wifiPort.toString(), { v -> v.filter(Char::isDigit).take(5).toIntOrNull()?.let { onAdapter(a.copy(wifiPort = it)) } },
                                Modifier.weight(1f), singleLine = true, label = { Text("Port") }, shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                    }
                }
                if (isElm) Text("An ELM327 reaches the units on the diagnostic CAN and the K-line. Doors, seats and other units behind the gateway " +
                    "(VW TP 2.0) need the OpenPort 2.0. Requests longer than 7 bytes need an STN chip (vLinker, OBDLink).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                ui.connectError?.let { Spacer(Modifier.height(10.dp)); ErrorBox(it, Icons.Rounded.ErrorOutline) }
                Spacer(Modifier.height(18.dp))
                val ready = a.kind != AdapterKind.ElmBluetooth || a.btAddress.isNotBlank()
                if (ui.connecting) Row(Modifier.fillMaxWidth().height(60.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(26.dp)); Spacer(Modifier.width(14.dp)); Text("Connecting…", style = MaterialTheme.typography.titleMedium)
                } else BigButton(if (ready) "Connect" else "Choose your adapter first",
                    when (a.kind) { AdapterKind.OpenPort, AdapterKind.ElmUsb -> Icons.Rounded.Usb; AdapterKind.ElmBluetooth -> Icons.Rounded.Bluetooth; else -> Icons.Rounded.Wifi },
                    onConnect, enabled = !ui.busy && ready)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onDemo, enabled = !ui.busy && ui.dataReady, modifier = Modifier.fillMaxWidth()) { Text("No car here? Try demo mode") }
            } else {
                val playback = ui.link != Link.Adapter
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    IconBadge(if (playback) Icons.Rounded.Science else Icons.Rounded.CheckCircle,
                        if (playback) MaterialTheme.colorScheme.primary else Status.good,
                        if (playback) MaterialTheme.colorScheme.primaryContainer else Status.goodBg, 76.dp)
                    Spacer(Modifier.height(14.dp))
                    Text(when (ui.link) { Link.Demo -> "Demo mode"; Link.Replay -> "Playing a recording"; else -> "Connected" }, style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(6.dp))
                    Text(when (ui.link) {
                        Link.Demo -> "A simulated Panamera answers, so you can try everything without a car."
                        Link.Replay -> ui.status
                        else -> "${ui.adapterName.ifBlank { "The adapter" }} is ready."
                    }, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    if (ui.recording) { Spacer(Modifier.height(8.dp)); Pill("Recording this session", Status.good, Status.goodBg, Icons.Rounded.FiberManualRecord) }
                    Spacer(Modifier.height(22.dp))
                    SoftButton(if (playback) "Stop" else "Disconnect", Icons.Rounded.LinkOff, onDisconnect, Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))   // the root consumed the insets; keep the last button above the bar
        }
    }
}

@Composable
private fun AdapterChoice(icon: ImageVector, title: String, sub: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null) {
        Column(Modifier.padding(vertical = 12.dp, horizontal = 6.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun LinkChoice(icon: ImageVector, title: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(11.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent, shadowElevation = if (selected) 1.dp else 0.dp) {
        Row(Modifier.padding(vertical = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Step(n: Int, icon: ImageVector, title: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("$n. $title", style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The ⋮ menu: data, recordings, logs, privacy, about. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreSheet(ui: UiState, onDismiss: () -> Unit, onPickVehicle: () -> Unit, onImport: () -> Unit, onReplay: () -> Unit, onLog: () -> Unit,
              onShareLogs: () -> Unit, onShareReport: () -> Unit, onRedact: (Boolean) -> Unit, version: String,
              aiOn: Boolean = false, onAi: () -> Unit = {}, onEeprom: () -> Unit = {}) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text("More", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 20.dp, bottom = 8.dp))
            ListRow(Icons.Rounded.DirectionsCar, "Choose the model line", ui.vehicle?.title ?: "${ui.packs.size} lines available", { onDismiss(); onPickVehicle() })
            ListRow(Icons.Rounded.FolderOpen, "Import vehicle data", "From a link, a .zip, files or a folder", { onDismiss(); onImport() })
            ListRow(Icons.Rounded.Memory, "Gearbox EEPROM editor", "Compare and change PDK 3000 files, without a car", { onDismiss(); onEeprom() })
            ListRow(Icons.Rounded.SmartToy, "AI access", if (aiOn) "On — an AI on this Wi-Fi can use OWIS" else "Let an AI on this Wi-Fi diagnose the car through OWIS",
                { onDismiss(); onAi() })
            ListRow(Icons.Rounded.History, "Play a recording", "Replay a saved session (.ptrace) without the car", { onDismiss(); onReplay() })
            ListRow(Icons.Rounded.Terminal, "Session log", if (ui.recording) "Recording this session" else "What OWIS said", { onDismiss(); onLog() })
            ListRow(Icons.Rounded.IosShare, "Share logs & recordings", "Send the saved session files off the phone", { onDismiss(); onShareLogs() })
            if (ui.reportHtml.isNotEmpty()) ListRow(Icons.Rounded.Description, "Share the check report", "HTML and text, printable", { onDismiss(); onShareReport() })
            ListRow(Icons.Rounded.VisibilityOff, "Hide the VIN in reports", "Masks the serial number in shared reports", { onRedact(!ui.redactVin) },
                trailing = { Switch(checked = ui.redactVin, onCheckedChange = onRedact) })
            HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 20.dp))
            ListRow(Icons.Rounded.Info, "OWIS $version", "${ui.packs.size} model lines · " +
                (if (ui.keyCount > 0) "coding keys: ${ui.keyCount}" else "no coding keys") + " · open source, MIT",
                iconTint = MaterialTheme.colorScheme.onSurfaceVariant, iconBg = MaterialTheme.colorScheme.surfaceVariant, trailing = null)
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))   // the root consumed the insets; keep the last button above the bar
        }
    }
}

/** Where the vehicle data comes from: a link, files (a .zip too) or a folder. One sheet, three big choices. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportSheet(busy: String?, clipboardLink: String?, onDismiss: () -> Unit, onLink: (String) -> Unit, onFiles: () -> Unit, onFolder: () -> Unit) {
    ModalBottomSheet(onDismissRequest = { if (busy == null) onDismiss() }, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            Text("Import vehicle data", style = MaterialTheme.typography.headlineSmall)
            Text("The packs (.json) and owis.keys — loose, in a folder or in a .zip. OWIS finds them by their content, so the file names don't matter.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
            var link by rememberSaveable { mutableStateOf(clipboardLink ?: "") }
            OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = busy == null,
                label = { Text("Download link") }, placeholder = { Text("https://… (.zip, .json, owis.keys)") }, shape = RoundedCornerShape(14.dp),
                leadingIcon = { Icon(Icons.Rounded.Link, null) },
                trailingIcon = { if (link.isNotEmpty() && busy == null) IconButton(onClick = { link = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Text("Google Drive, Dropbox, OneDrive and GitHub share links work too.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
            BigButton(if (busy != null) busy else "Download and import", if (busy != null) null else Icons.Rounded.CloudDownload,
                { onLink(link) }, enabled = busy == null && link.isNotBlank())
            if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp))
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            ListRow(Icons.Rounded.FileOpen, "Choose files", "A .zip, the .json packs and owis.keys — pick several at once",
                { if (busy == null) onFiles() })
            ListRow(Icons.Rounded.FolderOpen, "Choose a folder", "The folder with the packs (zips inside it work too)",
                { if (busy == null) onFolder() })
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

/** AI access: one switch, the address and pairing code to give the AI, and how much it may do. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAccessSheet(st: com.owis.diag.ai.AiState, onDismiss: () -> Unit, onOn: (Boolean) -> Unit, onAccess: (com.owis.diag.ai.AiAccess) -> Unit,
                  onNewPairing: () -> Unit, onCopy: () -> Unit) {
    var recent by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(st.on) { while (true) { recent = com.owis.diag.ai.AiHub.recent(); com.owis.diag.ai.AiHub.refreshAddresses(); kotlinx.coroutines.delay(2000) } }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            Text("AI access", style = MaterialTheme.typography.headlineSmall)
            Text("An AI on a computer on the same Wi-Fi uses OWIS like you do: it reads faults and live values, and can run tests, routines, services and coding. It works with any AI that speaks MCP (Claude, Cursor, VS Code, LM Studio…) or plain HTTP.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            ListRow(Icons.Rounded.SmartToy, if (st.on) "On" else "Off", if (st.on) (if (st.running) "Waiting for the AI" else st.error ?: "Starting…") else "Tap to let an AI connect",
                { onOn(!st.on) }, trailing = { Switch(checked = st.on, onCheckedChange = onOn) })
            if (st.on) {
                Spacer(Modifier.height(8.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Address", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(st.url.ifEmpty { "Connect the phone to Wi-Fi (or turn its hotspot on)" }, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text("Pairing code", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(st.token, style = MaterialTheme.typography.titleMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                    }
                }
                Spacer(Modifier.height(12.dp))
                BigButton("Copy setup for the AI", Icons.Rounded.ContentCopy, onCopy)
                Text("Paste it to the AI, or into its MCP settings. It has the address, the code and the setup lines for Claude Code, Claude Desktop, Cursor, VS Code and plain HTTP.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                Text("What the AI may do", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
                com.owis.diag.ai.AiAccess.entries.forEach { a ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onAccess(a) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = st.access == a, onClick = { onAccess(a) })
                        Column(Modifier.weight(1f)) { Text(a.label, style = MaterialTheme.typography.titleSmall)
                            Text(a.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                if (recent.isNotEmpty()) {
                    Text("Last requests", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                    recent.take(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                TextButton(onClick = onNewPairing, modifier = Modifier.padding(top = 8.dp)) { Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(8.dp)); Text("New pairing code (disconnects the AI)") }
                Text("While AI access is on the phone stays awake and reachable, which uses more battery. Turn it off when you are done.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

/** The AI asks to change something ("Ask on the phone" mode): Allow or Don't allow, nothing else. */
@Composable
fun AiAskDialog(title: String, text: String, onAllow: () -> Unit, onDeny: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDeny,
        icon = { Icon(Icons.Rounded.SmartToy, null) },
        title = { Text("AI: $title", textAlign = androidx.compose.ui.text.style.TextAlign.Center) },
        text = { Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { Button(onClick = onAllow, shape = RoundedCornerShape(14.dp)) { Text("Allow") } },
        dismissButton = { TextButton(onClick = onDeny) { Text("Don't allow") } },
        shape = RoundedCornerShape(26.dp),
    )
}
