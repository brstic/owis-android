package com.owis.diag.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.owis.diag.Link
import com.owis.diag.UiState
import com.owis.diag.data.UnitScan
import com.owis.diag.ui.*
import com.owis.diag.ui.theme.Status

@Composable
fun HomeScreen(
    ui: UiState,
    onConnection: () -> Unit, onCheck: () -> Unit, onOpenCheck: () -> Unit,
    onUnit: (Int, UnitTab?) -> Unit, onService: () -> Unit, onPickVehicle: () -> Unit, onMore: () -> Unit, onImport: () -> Unit,
    onReadCar: () -> Unit = {}, onStop: () -> Unit = {},
    pdk: com.owis.diag.data.PdkState = com.owis.diag.data.PdkState(), onPdk: () -> Unit = {},
) {
    val v = ui.vehicle
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    com.owis.diag.ui.OwisLogo(size = 28.sp)
                }
                ConnectionPill(ui, onConnection)
                IconButton(onClick = onMore) { Icon(Icons.Rounded.MoreVert, "More") }
            }
        }
        when {
            !ui.dataReady -> item {
                Panel {
                    EmptyState(Icons.Rounded.FolderOpen, "Add your vehicle data",
                        "OWIS ships no vehicle data. Build it once on a PC from your own diagnostic installation " +
                            "(Get-vehicle-data), then import it here — a folder, a .zip or a download link, with owis.keys for coding.") {
                        BigButton("Import vehicle data", Icons.Rounded.FolderOpen, onImport)
                    }
                }
            }
            v == null -> item {
                Panel {
                    EmptyState(if (ui.noCar) Icons.Rounded.PowerOff else Icons.Rounded.DirectionsCar,
                        if (ui.findingCar) "Looking for the car…" else if (ui.noCar) noCarTitle(ui) else "Which Porsche is it?",
                        if (ui.findingCar) "Reading the VIN. This takes a few seconds."
                        else if (ui.noCar) noCarText(ui)
                        else "Connect the adapter and OWIS reads the car from its VIN — or pick the model line.") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (ui.link == Link.None) BigButton("Connect adapter", Icons.Rounded.Usb, onConnection, enabled = !ui.busy)
                            else if (ui.findingCar) BigButton("Stop", Icons.Rounded.Stop, onStop)
                            else BigButton("Read the car", Icons.Rounded.Refresh, onReadCar, enabled = !ui.busy)
                            SoftButton("Choose from the list", Icons.Rounded.Search, onPickVehicle, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            else -> {
                item { VehicleCard(ui, onPickVehicle) }
                if (ui.link == Link.None) item { ConnectHint(onConnection) }
                else if (ui.findingCar || ui.noCar) item {
                    Panel {
                        Text(if (ui.findingCar) "Looking for the car…" else noCarTitle(ui), style = MaterialTheme.typography.titleMedium)
                        Text(if (ui.findingCar) "Reading the VIN. This takes a few seconds." else noCarText(ui), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                        if (ui.findingCar) SoftButton("Stop", Icons.Rounded.Stop, onStop, Modifier.fillMaxWidth())
                        else SoftButton("Read the car again", Icons.Rounded.Refresh, onReadCar, Modifier.fillMaxWidth())
                    }
                }
                item {
                    val checking = ui.busy && ui.status.startsWith("Checking")
                    BigButton(if (checking) "Checking every unit…" else if (ui.scanAt > 0) "Check again" else "Check car",
                        Icons.Rounded.HealthAndSafety, onCheck, enabled = !ui.busy && ui.link != Link.None)
                    if (checking) { Spacer(Modifier.height(8.dp)); LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))) }
                }
                if (ui.scanAt > 0) item { LastCheckCard(ui.scan.values.toList(), ui.scanAt, onOpenCheck) }
                item {
                    val liveIdx = ui.modules.sortedBy { Names.system(it.name).rank }.firstOrNull { it.live > 0 }?.index ?: -1
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        QuickTile(Icons.Rounded.Speed, "Live data", "Watch values move", Modifier.weight(1f), enabled = liveIdx >= 0) {
                            onUnit(liveIdx, UnitTab.Live)
                        }
                        QuickTile(Icons.Rounded.Handyman, "Service", "${ui.jobs.size} guided jobs", Modifier.weight(1f), enabled = ui.jobs.isNotEmpty(),
                            onClick = onService)
                    }
                }
                if (pdk.module >= 0) item {
                    Panel(padding = 0.dp) { ListRow(Icons.Rounded.Engineering, "PDK gearbox", if (pdk.platform == 0) "Faults, shift rods, learned data, teach-in, backup" else "Faults and teach-in", onPdk) }
                }
                if (ui.modules.isNotEmpty()) {
                    item { SectionLabel("Control units in this car") }
                    item {
                        Panel(padding = 0.dp) {
                            Spacer(Modifier.height(6.dp))
                            ui.modules.sortedWith(compareBy({ Names.system(it.name).rank }, { it.name })).forEach { m ->
                                val s = Names.system(m.name)
                                val scan = ui.scan[m.index]
                                ListRow(s.icon, s.name, s.hint, onClick = { onUnit(m.index, null) },
                                    trailing = {
                                        if (ui.scanAt > 0) ScanPill(scan)
                                        else Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    })
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Why no car was found, from what the adapter measured: no supply = not plugged in, supply but silence = ignition or adapter. */
fun noCarTitle(ui: UiState) = if (ui.noCarVolts in 0.0..7.9) "The adapter isn't in the car" else "The car doesn't answer"
fun noCarText(ui: UiState): String {
    val name = ui.adapterName.substringBefore(" · ").ifBlank { "The adapter" }
    val v = String.format(java.util.Locale.US, "%.1f V", ui.noCarVolts)
    if (ui.noCarVolts in 0.0..7.9) return "$name works, but measures only $v at the socket. Push it fully into the car's diagnostic socket, then read the car."
    return (if (ui.noCarVolts >= 8) "$name has power from the car ($v), but no control unit answers. " else "$name works, but no control unit answers. ") +
        "Turn the ignition on, push the adapter fully in, then read again. If another adapter works in this car, this one is faulty.\n" +
        "On a 996, 997 or early Cayenne (9PA) choose the model from the list: they don't give the VIN this way."
}

/** "Panamera (970) 2010-2016" -> "Panamera (970)" and "2010–2016". */
fun splitTitle(t: String): Pair<String, String> {
    val m = Regex("""^(.*?)\s+((?:19|20)\d\d\s*[-–]\s*(?:(?:19|20)\d\d|today|now)?|(?:19|20)\d\d\+?|since (?:19|20)\d\d)$""").matchEntire(t.trim())
        ?: return t.trim() to ""
    return m.groupValues[1].trim() to m.groupValues[2].replace("-", "–").replace(" ", "")
}

@Composable
private fun VehicleCard(ui: UiState, onPick: () -> Unit) {
    val v = ui.vehicle ?: return
    val (model, years) = splitTitle(v.title.ifBlank { "Porsche" })
    Panel(onClick = onPick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.DirectionsCar, size = 60.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(model, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull("Porsche", years.takeIf { it.isNotBlank() }, v.packId.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (v.vin.isNotBlank()) Text("VIN ${v.vin}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun ConnectHint(onConnection: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = Status.warnBg, modifier = Modifier.fillMaxWidth().clickable(onClick = onConnection)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.UsbOff, null, tint = Status.warn)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Adapter not connected", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text("Plug it in and turn the ignition on", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Connect", style = MaterialTheme.typography.labelLarge, color = Status.warn)
        }
    }
}

@Composable
private fun LastCheckCard(scan: List<UnitScan>, at: Long, onOpen: () -> Unit) {
    val problems = scan.sumOf { it.faults.size }
    val units = scan.count { it.faults.isNotEmpty() }
    val now = scan.any { u -> u.faults.any { it.sev >= 2 } }
    val (fg, bg) = when { problems == 0 -> Status.good to Status.goodBg; now -> Status.bad to Status.badBg; else -> Status.warn to Status.warnBg }
    Panel(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(if (problems == 0) Icons.Rounded.CheckCircle else Icons.Rounded.Warning, fg, bg, 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(if (problems == 0) "No problems found" else "$problems problem${if (problems == 1) "" else "s"} in $units unit${if (units == 1) "" else "s"}",
                    style = MaterialTheme.typography.titleMedium)
                Text("${scan.size} units answered · ${ago(at)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QuickTile(icon: ImageVector, title: String, text: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, modifier = modifier, shape = CardShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
        Column(Modifier.padding(16.dp).alpha(if (enabled) 1f else 0.4f)) {
            IconBadge(icon, size = 44.dp)
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Status of one unit after a check. */
@Composable
fun ScanPill(s: UnitScan?) = when {
    s == null || !s.present -> Pill("Not found", Status.muted, Status.mutedBg)
    s.faults.isEmpty() && s.note.isNotBlank() -> Pill("Not read", Status.warn, Status.warnBg)
    s.faults.isEmpty() -> Pill("OK", Status.good, Status.goodBg, Icons.Rounded.Check)
    else -> {
        val (fg, bg) = if (s.faults.any { it.sev >= 2 }) Status.bad to Status.badBg else Status.warn to Status.warnBg
        Pill("${s.faults.size} problem${if (s.faults.size == 1) "" else "s"}", fg, bg)
    }
}

/** The small "Connected / Not connected / Demo" pill at the top. */
@Composable
fun ConnectionPill(ui: UiState, onClick: () -> Unit) {
    val (text, fg, bg) = when (ui.link) {
        Link.Adapter -> Triple("Connected", Status.good, Status.goodBg)
        Link.Demo -> Triple("Demo mode", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
        Link.Replay -> Triple("Playback", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
        Link.None -> Triple(if (ui.connecting) "Connecting…" else "Not connected", Status.muted, Status.mutedBg)
    }
    Row(Modifier.clip(RoundedCornerShape(50)).background(bg).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(fg))
        Spacer(Modifier.width(7.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}

fun ago(t: Long): String {
    val s = (System.currentTimeMillis() - t) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> "${s / 3600} h ago"
        else -> "${s / 86400} days ago"
    }
}
