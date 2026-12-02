package com.owis.diag.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.owis.diag.Link
import com.owis.diag.MainViewModel
import com.owis.diag.UiState
import com.owis.diag.data.InputDef
import com.owis.diag.data.Job
import com.owis.diag.ui.*

/** Guided service jobs of this car: one tap each, with the conditions shown before it starts. */
@Composable
fun ServiceScreen(ui: UiState, vm: MainViewModel, onBack: () -> Unit, onConnect: () -> Unit) {
    var confirm by remember { mutableStateOf<Triple<Job, DoubleArray?, Array<String>?>?>(null) }
    var ask by remember { mutableStateOf<Pair<Job, List<InputDef>>?>(null) }
    val start: (Job) -> Unit = { j -> if (j.asks > 0) vm.loadJobInputs(j) { ins -> if (ins.isEmpty()) confirm = Triple(j, null, null) else ask = j to ins }
                                      else confirm = Triple(j, null, null) }
    Column(Modifier.fillMaxSize()) {
        TopBar("Service", ui.vehicle?.title, onBack)
        if (ui.link == Link.None) { EmptyState(Icons.Rounded.UsbOff, "Connect the adapter",
            "Service jobs talk to the car. Plug in the adapter, turn the ignition on, then connect.") { BigButton("Connect", Icons.Rounded.Usb, onConnect) }
            return@Column }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Each job runs the whole workshop procedure from start to finish and tells you what is missing if a condition is not met.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (ui.running != null) item { RunCard(ui, vm) }
            if (ui.jobs.isEmpty()) item { EmptyState(Icons.Rounded.Handyman, "No guided jobs", "The data of this car has no guided jobs.") }
            items(ui.jobs, key = { it.id }) { j ->
                Panel(padding = 0.dp) {
                    ListRow(Icons.Rounded.Handyman, j.title, listOfNotNull(Names.units(j.units).takeIf { it.isNotBlank() },
                        if (j.steps > 1) "${j.steps} steps" else null, if (j.asks > 0) "you choose" else null).joinToString(" · "),
                        onClick = { if (!ui.busy) start(j) },
                        trailing = { Icon(Icons.Rounded.PlayArrow, "Run", tint = MaterialTheme.colorScheme.primary) })
                }
            }
        }
    }
    ask?.let { (j, ins) ->
        InputDialog(j.title, ins, onDismiss = { ask = null }) { nums, texts -> ask = null; confirm = Triple(j, nums, texts) }
    }
    confirm?.let { (j, nums, texts) ->
        ConfirmDialog(j.title, j.note.ifBlank { "Runs the procedure in the control unit." },
            "Start", { vm.runJob(j, nums, texts) }, { confirm = null }, Icons.Rounded.Handyman)
    }
}
