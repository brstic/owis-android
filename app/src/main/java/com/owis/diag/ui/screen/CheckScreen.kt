package com.owis.diag.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.owis.diag.Link
import com.owis.diag.MainViewModel
import com.owis.diag.UiState
import com.owis.diag.ui.*
import com.owis.diag.ui.theme.Status

/** Result of the whole-car check: units with problems first, then the ones that are fine. */
@Composable
fun CheckScreen(ui: UiState, vm: MainViewModel, onBack: () -> Unit, onUnit: (Int) -> Unit, onShareReport: () -> Unit) {
    var confirmClear by remember { mutableStateOf(false) }
    val found = ui.scan.values.toList()
    val bad = found.filter { it.faults.isNotEmpty() || it.note.isNotBlank() }.sortedByDescending { u -> u.faults.count { it.sev >= 2 } * 100 + u.faults.size }
    val ok = found.filter { it.faults.isEmpty() && it.note.isBlank() }
    val problems = found.sumOf { it.faults.size }
    Column(Modifier.fillMaxSize()) {
        TopBar("Check", if (ui.scanAt > 0) "${found.size} units answered · ${ago(ui.scanAt)}" else null, onBack) {
            IconButton(onClick = onShareReport, enabled = ui.reportHtml.isNotEmpty()) { Icon(Icons.Rounded.IosShare, "Share report") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (ui.busy && (ui.status.startsWith("Checking") || ui.status.startsWith("Clearing"))) item { Loading(ui.status) }
            else if (ui.scanAt == 0L) item {
                EmptyState(Icons.Rounded.HealthAndSafety, "Check the whole car", "Reads every control unit and its stored faults.") {
                    BigButton("Check car", Icons.Rounded.HealthAndSafety, vm::check, enabled = ui.link != Link.None)
                }
            } else {
                item {
                    val (fg, bg) = when { problems == 0 -> Status.good to Status.goodBg
                        bad.any { u -> u.faults.any { it.sev >= 2 } } -> Status.bad to Status.badBg; else -> Status.warn to Status.warnBg }
                    Panel {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            IconBadge(if (problems == 0) Icons.Rounded.CheckCircle else Icons.Rounded.Warning, fg, bg, 80.dp)
                            Spacer(Modifier.height(14.dp))
                            Text(if (problems == 0) "No problems found" else "$problems problem${if (problems == 1) "" else "s"} found",
                                style = MaterialTheme.typography.headlineSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            Spacer(Modifier.height(4.dp))
                            Text(when {
                                found.isEmpty() -> "No unit answered. Is the ignition on?"
                                problems == 0 -> "All ${found.size} units that answered are fine."
                                else -> "In ${bad.size} of ${found.size} units. Tap a unit to see more."
                            }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
                if (bad.isNotEmpty()) {
                    item { SectionLabel("Needs a look") }
                    item {
                        Panel(padding = 0.dp) {
                            Spacer(Modifier.height(6.dp))
                            bad.forEach { u -> val s = Names.system(u.name)
                                ListRow(s.icon, s.name, u.faults.firstOrNull()?.let { Names.faultText(it) } ?: if (u.note.isNotBlank()) "Could not be read: the unit answers nonsense" else s.hint, onClick = { onUnit(u.mod) }, trailing = { ScanPill(u) }) }
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
                if (ok.isNotEmpty()) {
                    item { SectionLabel("All good") }
                    item {
                        Panel(padding = 0.dp) {
                            Spacer(Modifier.height(6.dp))
                            ok.sortedBy { Names.system(it.name).rank }.forEach { u -> val s = Names.system(u.name)
                                ListRow(s.icon, s.name, s.hint, onClick = { onUnit(u.mod) }, trailing = { ScanPill(u) }) }
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }
        }
        if (ui.scanAt > 0) BottomBar {
            if (problems > 0) SoftButton("Clear all", Icons.Rounded.DeleteSweep, { confirmClear = true }, Modifier.weight(1f), enabled = !ui.busy)
            SoftButton("Check again", Icons.Rounded.Refresh, vm::check, Modifier.weight(1f), enabled = !ui.busy && ui.link != Link.None)
        }
    }
    if (confirmClear) ConfirmDialog("Clear all faults?",
        "This erases the stored faults in every unit. It repairs nothing: faults whose cause is still there come back on the next check.",
        "Clear all", vm::clearAll, { confirmClear = false }, Icons.Rounded.DeleteSweep)
}
