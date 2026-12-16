package com.owis.diag.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.owis.diag.UiState
import com.owis.diag.data.PackInfo
import com.owis.diag.ui.*

/** Choose the model line by hand: when the VIN cannot be read, or to look around without a car. */
@Composable
fun VehiclePickerScreen(ui: UiState, onBack: () -> Unit, onPick: (PackInfo) -> Unit, onImport: () -> Unit) {
    var q by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        TopBar("Choose your Porsche", "${ui.packs.size} model lines", onBack)
        if (ui.packs.isEmpty()) { EmptyState(Icons.Rounded.FolderOpen, "No vehicle data", "Import the data you built on a PC: a folder, a .zip or a link.") {
            BigButton("Import vehicle data", Icons.Rounded.FolderOpen, onImport) }; return@Column }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Search: 911, Cayenne, Taycan …") }, leadingIcon = { Icon(Icons.Rounded.Search, null) })
            }
            item {
                Panel(padding = 0.dp) {
                    Spacer(Modifier.height(6.dp))
                    ui.packs.filter { q.isBlank() || it.title.contains(q, true) || it.id.contains(q, true) }.forEach { p ->
                        val on = ui.vehicle?.packId == p.id
                        val (model, years) = splitTitle(p.title)
                        ListRow(Icons.Rounded.DirectionsCar, model, listOf(years, p.id).filter { it.isNotBlank() }.joinToString(" · "), onClick = { onPick(p) },
                            trailing = { if (on) Icon(Icons.Rounded.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary)
                                         else Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) })
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}
