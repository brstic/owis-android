package com.owis.diag.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.owis.diag.Link
import com.owis.diag.MainViewModel
import com.owis.diag.UiState
import com.owis.diag.data.InputDef
import com.owis.diag.data.Job
import com.owis.diag.ui.*

/** A group of jobs on the Service screen. */
private class JobGroup(val title: String, val icon: ImageVector, val jobs: List<Job>)

/** Workshop order: what is done most often first. Each job id belongs to one group, in this order inside it. */
private val GROUPS: List<Triple<String, ImageVector, List<String>>> = listOf(
    Triple("Maintenance", Icons.Rounded.EventRepeat, listOf("oil_service_reset", "service_reset", "battery_registration")),
    Triple("Brakes", Icons.Rounded.DiscFull, listOf("epb_pad_change_open", "epb_pad_change_close", "epb_calibration",
        "brake_bleed_wheel", "brake_bleed_sequence")),
    Triple("Tyres", Icons.Rounded.TireRepair, listOf("tpms_target_pressures", "tpms_write_target_pressures")),
    Triple("Chassis and steering", Icons.Rounded.Height, listOf("steering_angle_calibration", "sensor_cluster_calibration",
        "ride_height_calibration", "level_sensor_calibration", "pdcc_fill_bleed")),
    Triple("Engine", Icons.Rounded.Speed, listOf("engine_adaptation_reset")),
    Triple("Transmission", Icons.Rounded.Settings, listOf("pdk_oil_fill_mode", "pdk_teach_in_shift_rods", "pdk_teach_in_clutches",
        "pdk_teach_in_hydraulics", "pdk_adaptation_reset", "tiptronic_adaptation_reset")),
    Triple("Lights", Icons.Rounded.Highlight, listOf("headlight_basic_setting", "headlight_sensor_calibration")),
    Triple("Climate", Icons.Rounded.AcUnit, listOf("climate_flap_addressing", "ac_compressor_runin_reset")),
)

private fun jobGroups(jobs: List<Job>): List<JobGroup> {
    val byId = jobs.associateBy { it.id }
    val out = GROUPS.mapNotNull { (t, ic, ids) -> ids.mapNotNull { byId[it] }.takeIf { it.isNotEmpty() }?.let { JobGroup(t, ic, it) } }
    val known = GROUPS.flatMap { it.third }.toSet()
    val rest = jobs.filter { it.id !in known }.sortedBy { it.title }
    return if (rest.isEmpty()) out else out + JobGroup("Other", Icons.Rounded.Handyman, rest)
}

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
            jobGroups(ui.jobs).forEach { g ->
                item(key = "h_" + g.title) {
                    Row(Modifier.padding(start = 4.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(g.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(g.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                        Text("${g.jobs.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item(key = "g_" + g.title) {
                    Panel(padding = 0.dp) {
                        g.jobs.forEachIndexed { k, j ->
                            if (k > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            ListRow(g.icon, j.title, listOfNotNull(Names.units(j.units).takeIf { it.isNotBlank() },
                                if (j.steps > 1) "${j.steps} steps" else null, if (j.asks > 0) "you choose" else null).joinToString(" · "),
                                onClick = { if (!ui.busy) start(j) },
                                trailing = { Icon(Icons.Rounded.PlayArrow, "Run", tint = MaterialTheme.colorScheme.primary) })
                        }
                    }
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
