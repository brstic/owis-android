package com.owis.diag.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.owis.diag.data.PdkState
import com.owis.diag.eeprom.*
import com.owis.diag.ui.*
import com.owis.diag.ui.theme.Status
import java.io.File

// ---- shared by the editor's pages ----------------------------------------------------------------------------------
private val LightDocs = listOf(0xFF257DE0, 0xFFF47230, 0xFF00B894, 0xFFF2A600, 0xFFEE7FAC, 0xFF008A17).map { Color(it) }
private val DarkDocs = listOf(0xFF338CED, 0xFFE76624, 0xFF00A888, 0xFFD28E05, 0xFFE24D8B, 0xFF0AAC23).map { Color(it) }
internal val isDark @Composable get() = MaterialTheme.colorScheme.background.luminance() < 0.5f
/** The colour of a file, the same on every page (chosen to stay apart for colour-blind eyes too). */
@Composable internal fun docColor(slot: Int) = (if (isDark) DarkDocs else LightDocs)[slot]
/** Digits of equal width, so columns line up. */
internal val TextStyle.tabular get() = copy(fontFeatureSettings = "tnum")
internal val muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

@Composable
internal fun DocMark(d: Doc, size: Int = 10) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape(3.dp)).background(docColor(d.slot))); Spacer(Modifier.width(6.dp)); Text("${d.letter}", style = MaterialTheme.typography.titleSmall) }

/** A row of files to pick one from. */
@Composable
internal fun DocChips(docs: List<Doc>, selected: Long?, onPick: (Long) -> Unit, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        docs.forEach { d -> FilterChip(d.id == selected, { onPick(d.id) }, { Text(d.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp)) }, leadingIcon = { DocMark(d) }, shape = RoundedCornerShape(12.dp)) }
    }

/** What is open on top of the page. */
internal sealed interface Over {
    data class Value(val addr: Int) : Over
    data class Byte(val offset: Int) : Over
    data class Copy(val group: String?, val from: Long? = null, val into: Long? = null) : Over
    data class Save(val doc: Long) : Over
    data class Rename(val doc: Long) : Over
    data class Close(val doc: Long) : Over
    data class Discard(val doc: Long) : Over
    data object Add : Over
    data object Compare : Over
}

/** What the editor needs from the app around it. */
class EepromHost(val pdk: PdkState, val canRead: Boolean, val onBack: () -> Unit, val onPickFiles: () -> Unit, val onReadCar: () -> Unit, val ownFiles: () -> List<File>, val onSave: (Long, String) -> Unit, val onShare: (File) -> Unit)

/** The gearbox EEPROM editor: open up to six files, compare them, change learned values, save a new file. No car needed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EepromScreen(ee: EepromViewModel, host: EepromHost) {
    val book by ee.book.collectAsState(); val view = ee.view
    var over by remember { mutableStateOf<Over?>(null) }; var menu by remember { mutableStateOf(false) }
    val tab = if (book.docs.isEmpty()) EepromTab.Files else view.tab
    Column(Modifier.fillMaxSize()) {
        TopBar("EEPROM editor", "PDK 3000 · Panamera 970", host.onBack) {
            if (book.docs.isNotEmpty()) {
                IconButton(ee::undo, enabled = book.undo.isNotEmpty()) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo" + (book.undo.lastOrNull()?.let { ": ${it.what}" } ?: "")) }
                IconButton(ee::redo, enabled = book.redo.isNotEmpty()) { Icon(Icons.AutoMirrored.Rounded.Redo, "Redo" + (book.redo.lastOrNull()?.let { ": ${it.what}" } ?: "")) }
                Box { IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("What to compare") }, { menu = false; over = Over.Compare }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.CompareArrows, null) })
                        DropdownMenuItem({ Text("Copy learned values") }, { menu = false; over = Over.Copy(null) }, enabled = book.docs.size > 1 && book.docs.any { it.editable }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) })
                        DropdownMenuItem({ Text("Share as a table (.csv)") }, { menu = false; host.onShare(ee.csvForSharing()) }, leadingIcon = { Icon(Icons.Rounded.TableChart, null) })
                    } }
            }
        }
        if (book.docs.isNotEmpty()) ScrollableTabRow(tab.ordinal, containerColor = MaterialTheme.colorScheme.background, edgePadding = 8.dp, divider = {}) {
            EepromTab.entries.forEach { t -> Tab(t == tab, { view.tab = t }, text = { Text(t.title, style = MaterialTheme.typography.titleSmall) }, unselectedContentColor = muted) }
        }
        if (book.docs.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 700.dp
            when (tab) {
                EepromTab.Files -> FilesPage(book, ee, host) { over = it }
                EepromTab.Values -> ValuesPage(book, view, wide) { over = it }
                EepromTab.Charts -> ChartsPage(book, wide) { over = it }
                EepromTab.Maps -> MapsPage(book, view, wide) { over = it }
                EepromTab.Faults -> FaultsPage(book, view)
                EepromTab.Hex -> HexPage(book, view, wide) { over = it }
                EepromTab.Check -> CheckPage(book, wide) { over = it }
            }
        }
        book.work?.takeIf { it.changed }?.let { w -> BottomBar { Column {
            Text(changeText(w) + " in ${w.letter} · ${w.label}" + if (w.unsaved) "" else " · saved", style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            BigButton("Save ${w.letter} as a new file", Icons.Rounded.Save, { over = Over.Save(w.id) })
        } } }
    }
    when (val o = over) {
        null -> {}
        is Over.Value -> ValueSheet(book, ee, o.addr, { over = Over.Value(it) }) { over = null }
        is Over.Byte -> ByteSheet(book, ee, view, o.offset) { over = null }
        is Over.Copy -> CopySheet(book, ee, o) { over = null }
        is Over.Save -> book.doc(o.doc)?.let { SaveSheet(it, ee, host) { over = null } }
        is Over.Rename -> book.doc(o.doc)?.let { d -> RenameDialog(d, { ee.rename(d.id, it) }) { over = null } }
        is Over.Close -> book.doc(o.doc)?.let { d -> ConfirmDialog("Close ${d.letter} with its changes?", "${changeText(d)} in \"${d.label}\" ${if (d.changes.size == 1) "is" else "are"} not saved to a file yet.", "Close it", { ee.close(d.id) }, { over = null }, Icons.Rounded.DeleteOutline) }
        is Over.Discard -> book.doc(o.doc)?.let { d -> ConfirmDialog("Undo all changes in ${d.letter}?", "Every value goes back to what the file holds. You can take this step back with Undo.", "Undo all", { ee.discard(d.id) }, { over = null }, Icons.Rounded.Restore) }
        Over.Add -> AddSheet(book, ee, host) { over = null }
        Over.Compare -> CompareSheet(book, ee) { over = null }
    }
}

internal fun changeText(d: Doc): String { val n = d.changes.size; return if (n > 0) "$n changed value" + (if (n == 1) "" else "s") else "${d.changedBytes} changed byte" + if (d.changedBytes == 1) "" else "s" }
internal fun km(v: Long?) = if (v == null) "" else String.format(java.util.Locale.US, "%,d km", v).replace(',', ' ')

// ---- files ---------------------------------------------------------------------------------------------------------
@Composable
private fun FilesPage(book: EepromBook, ee: EepromViewModel, host: EepromHost, open: (Over) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (host.pdk.job == "learned") item { Working(host.pdk, "Reading the learned values from the car…") }
        host.pdk.error?.let { item { ErrorBox(it, Icons.Rounded.ErrorOutline) } }
        if (book.docs.isEmpty()) {
            item { EmptyState(Icons.Rounded.Memory, "Open an EEPROM file", "Compare gearbox control units, see what each one has learned, and change it in a copy. A dump of 32 or 128 KB, a .zip, or a read from the car.") { BigButton("Open a file", Icons.Rounded.FileOpen, { open(Over.Add) }) } }
            return@LazyColumn
        }
        items(book.docs, key = { it.id }) { d -> DocCard(book, d, ee, open) }
        if (!book.full) item { SoftButton("Add a file", Icons.Rounded.Add, { open(Over.Add) }, Modifier.fillMaxWidth()) }
        else item { Text("Six files are open. Close one to open another.", style = MaterialTheme.typography.bodyMedium, color = muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DocCard(book: EepromBook, d: Doc, ee: EepromViewModel, open: (Over) -> Unit) {
    var menu by remember { mutableStateOf(false) }; var more by rememberSaveable(d.id) { mutableStateOf(false) }
    val i = d.file.info; val ref = book.ref; val t = PdkEeprom.taught(d.cur); val view = ee.view
    Surface(Modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) { Column {
        Row(Modifier.padding(start = 18.dp, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            DocMark(d, 14); Spacer(Modifier.width(10.dp)); Text(d.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box { IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Actions for ${d.letter}") }
                DropdownMenu(menu, { menu = false }) {
                    @Composable fun entry(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean = true, go: () -> Unit) = DropdownMenuItem({ Text(text) }, { menu = false; go() }, enabled = on, leadingIcon = { Icon(icon, null) })
                    if (d.id != ref?.id) entry("Compare the others with it", Icons.AutoMirrored.Rounded.CompareArrows) { ee.compareWith(d.id) }
                    if (book.docs.any { it.id != d.id && it.editable }) entry("Copy its learned values…", Icons.Rounded.ContentCopy) { open(Over.Copy(null, from = d.id)) }
                    if (d.changed) { entry("Save as a new file", Icons.Rounded.Save) { open(Over.Save(d.id)) }; entry("Undo all changes", Icons.Rounded.Restore) { open(Over.Discard(d.id)) } }
                    entry("Rename", Icons.Rounded.Edit) { open(Over.Rename(d.id)) }
                    entry("Close", Icons.Rounded.Close) { if (d.unsaved) open(Over.Close(d.id)) else ee.close(d.id) }
                } }
        }
        Column(Modifier.clickable { more = !more }.padding(start = 18.dp, end = 18.dp, bottom = 14.dp)) {
            Text(listOf(i.sw, i.market, if (d.file.fromCar) "read from the car" else km(i.km)).filter { it.isNotBlank() }.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = muted)
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Rods" to t.rods, "Hydraulics" to t.hydraulics, "Clutches" to t.clutches).forEach { (n, ok) -> Pill(n, if (ok) Status.good else Status.warn, if (ok) Status.goodBg else Status.warnBg, if (ok) Icons.Rounded.Check else Icons.Rounded.Close) }
                if (d.changed) Pill(changeText(d), MaterialTheme.colorScheme.onPrimaryContainer, MaterialTheme.colorScheme.primaryContainer, Icons.Rounded.Edit)
            }
            if (more) Column(Modifier.padding(top = 10.dp)) {
                listOf("VIN stored in it" to i.vin, "Software" to listOf(i.sw, i.variant).filter { it.isNotBlank() }.joinToString(" · "), "Software part number" to i.part, "Hardware" to i.hardware, "Last programmed" to i.programmed, "Mileage" to km(i.km),
                    "Operating hours" to (i.hours?.let { "$it h" } ?: ""), "EEPROM writes" to (i.writes?.toString() ?: ""), "Faults stored" to (d.faults?.size?.toString() ?: ""), "File" to d.file.name).filter { it.second.isNotBlank() }.forEach { ValueRow(it.first, it.second) }
            } else Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Text("VIN, use and file details", style = MaterialTheme.typography.bodySmall, color = muted); Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp), tint = muted) }
        }
        HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
        if (ref == null || ref.id == d.id) Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.PushPin, null, Modifier.size(18.dp), tint = muted); Spacer(Modifier.width(10.dp))
            Text(if (book.docs.size > 1) "The others are compared with this file" else "Add another file to compare them", style = MaterialTheme.typography.bodyMedium, color = muted) }
        else { val n = book.differences(d, PdkEeprom.FIELDS)
            Row(Modifier.fillMaxWidth().clickable(enabled = n > 0) { view.group = "all"; view.onlyDiff = true; view.query = ""; view.tab = EepromTab.Values }.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (n == 0) "Same learned values as ${ref.letter}" else "$n of ${PdkEeprom.FIELDS.size} values differ from ${ref.letter}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                if (n > 0) Icon(Icons.Rounded.ChevronRight, null, tint = muted) } }
    } }
}

// ---- values --------------------------------------------------------------------------------------------------------
/** The files as column heads; the cells below use the same widths. */
@Composable
internal fun Heads(docs: List<Doc>, ref: Doc?, wide: Boolean, onClick: () -> Unit) = Surface(color = MaterialTheme.colorScheme.background) { Column {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).semantics { contentDescription = "Files compared. Tap to choose." }, verticalAlignment = Alignment.CenterVertically) {
        if (wide) Spacer(Modifier.width(280.dp))
        docs.forEach { d -> Column(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) { DocMark(d); if (d.id == ref?.id && docs.size > 1) { Spacer(Modifier.width(4.dp)); Icon(Icons.Rounded.PushPin, "compared with this", Modifier.size(12.dp), tint = muted) } }
            Text(d.label, style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
} }

@Composable
internal fun RowScope.ValueCell(text: String, delta: String, differs: Boolean, changed: Boolean, small: Boolean, color: Color = Color.Unspecified) {
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 2.dp).clip(shape).background(if (differs) Status.warnBg else Color.Transparent).then(if (changed) Modifier.border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary), shape) else Modifier).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(text, style = (if (small) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge).tabular, fontWeight = FontWeight.Medium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (delta.isNotEmpty()) Text(delta, style = MaterialTheme.typography.bodySmall.tabular, color = Status.warn, maxLines = 1)
    }
}

@Composable
private fun ValuesPage(book: EepromBook, view: EepromView, wide: Boolean, open: (Over) -> Unit) {
    val docs = book.shown; val ref = book.ref; val q = view.query.trim()
    val groups = PdkEeprom.GROUPS.filter { it.id != "maps" }
    val hits = remember(book, view.group, view.onlyDiff, q) { groups.filter { view.group == "all" || view.group == it.id }.map { g -> g to PdkEeprom.of(g.id).filter { f ->
        (!view.onlyDiff || book.anyDiffers(f) || docs.any { it.isChanged(f) }) && (q.isEmpty() || q.lowercase().split(' ').all { w -> f.name.contains(w, true) || g.title.contains(w, true) || w.length > 2 && "d000%04x".format(f.addr).contains(w) }) } }.filter { it.second.isNotEmpty() } }
    val counts = remember(book) { groups.associate { g -> g.id to PdkEeprom.of(g.id).count(book::anyDiffers) } }
    val canCopy = book.docs.size > 1 && book.docs.any { it.editable }; val list = rememberLazyListState()
    LaunchedEffect(view.group) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize()) {
        if (view.searching) OutlinedTextField(view.query, { view.query = it }, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp), singleLine = true, placeholder = { Text("Name or address, e.g. rod 2") }, shape = RoundedCornerShape(14.dp),
            leadingIcon = { Icon(Icons.Rounded.Search, null) }, trailingIcon = { IconButton({ view.query = ""; view.searching = false }) { Icon(Icons.Rounded.Close, "Close the search") } })
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!view.searching) FilledTonalIconButton({ view.searching = true }, Modifier.size(34.dp)) { Icon(Icons.Rounded.Search, "Search", Modifier.size(18.dp)) }
            if (docs.size > 1) FilterChip(view.onlyDiff, { view.onlyDiff = !view.onlyDiff }, { Text("Only differences") }, leadingIcon = if (view.onlyDiff) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null, shape = RoundedCornerShape(12.dp))
            VerticalDivider(Modifier.height(24.dp), color = MaterialTheme.colorScheme.outline)
            FilterChip(view.group == "all", { view.group = "all" }, { Text("All") }, shape = RoundedCornerShape(12.dp))
            groups.forEach { g -> FilterChip(view.group == g.id, { view.group = g.id }, { Text(g.title + (counts.getValue(g.id).let { if (it > 0) "  $it" else "" })) }, shape = RoundedCornerShape(12.dp)) }
        }
        Heads(docs, ref, wide) { open(Over.Compare) }
        LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (hits.isEmpty()) item { EmptyState(if (q.isEmpty()) Icons.Rounded.CheckCircle else Icons.Rounded.SearchOff, if (q.isEmpty()) "No differences" else "Nothing found", if (q.isEmpty()) "These files have the same values here." else "No value matches \"$q\".") }
            hits.forEach { (g, fields) ->
                item(key = g.id) { Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(g.title, style = MaterialTheme.typography.titleMedium); Text(g.note, style = MaterialTheme.typography.bodySmall, color = muted) }
                    if (canCopy) TextButton({ open(Over.Copy(g.id)) }) { Text("Copy…") } } }
                items(fields, key = { it.addr }) { f -> FieldRow(f, docs, ref, wide) { open(Over.Value(f.addr)) } }
            }
        }
    }
}

@Composable
private fun FieldRow(f: Field, docs: List<Doc>, ref: Doc?, wide: Boolean, onClick: () -> Unit) {
    val name = @Composable { m: Modifier -> Row(m, verticalAlignment = Alignment.CenterVertically) { Text(f.name, style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (f.sure != Sure.Known) { Spacer(Modifier.width(8.dp)); Text(f.sure.label, style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 6.dp, vertical = 1.dp)) } } }
    val cells = @Composable { Row(Modifier.height(IntrinsicSize.Min)) { docs.forEach { d -> val base = ref?.takeIf { it.id != d.id }
        ValueCell(PdkEeprom.brief(f, d.cur), base?.let { PdkEeprom.delta(f, d.cur, it.cur) } ?: "", base != null && !PdkEeprom.same(d.cur, base.cur, f), d.isChanged(f), docs.size > 4) } } }
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Details", onClick = onClick)) {
        if (wide) Row(Modifier.padding(horizontal = 16.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) { name(Modifier.width(280.dp).padding(start = 4.dp, end = 12.dp)); Box(Modifier.weight(1f)) { cells() } }
        else Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { name(Modifier.padding(horizontal = 4.dp, vertical = 1.dp)); cells() }
        HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

// ---- faults --------------------------------------------------------------------------------------------------------
@Composable
private fun FaultsPage(book: EepromBook, view: EepromView) {
    val d = book.doc(view.faultDoc) ?: book.docs.firstOrNull { !it.faults.isNullOrEmpty() } ?: book.docs.first(); val l = d.faults
    Column(Modifier.fillMaxSize()) {
        DocChips(book.docs, d.id, { view.faultDoc = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                l == null -> item { EmptyState(Icons.Rounded.Info, "No fault memory in this file", "A read from the car holds the learned values and the identification only. The car's faults are on the PDK gearbox page, under Faults.") }
                l.isEmpty() -> item { EmptyState(Icons.Rounded.CheckCircle, "No faults", "The fault memory in this file is empty.", tint = Status.good, bg = Status.goodBg) }
                else -> { item { Text("${l.size} ${if (l.size == 1) "entry" else "entries"}, the newest first. An entry stays when the fault is gone. They are only shown here.", style = MaterialTheme.typography.bodyMedium, color = muted) }
                    items(l.size, key = { "${d.id}/$it" }) { StoredFaultCard(l[it], "${d.id}/$it") } }
            }
        }
    }
}
@Composable
private fun StoredFaultCard(x: StoredFault, key: String) {
    var open by rememberSaveable(key) { mutableStateOf(false) }
    Panel(onClick = { open = !open }) {
        Row(verticalAlignment = Alignment.CenterVertically) { if (x.code.isEmpty()) Pill("Event ${x.event}", Status.muted, Status.mutedBg) else Pill(x.code, Status.warn, Status.warnBg); Spacer(Modifier.width(10.dp))
            Text("No. ${x.no}", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.weight(1f)); Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Less" else "More", tint = muted) }
        Text(x.text.ifEmpty { "An internal event without a fault code" }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        if (open) {
            if (x.hint.isNotEmpty()) Text("Check: ${x.hint}", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(top = 6.dp))
            if (x.last.isEmpty()) Text("No values were stored with it.", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(top = 10.dp))
            else {
                HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                @Composable fun line(a: String, b: String, c: String, head: Boolean) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { val s = if (head) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium
                    Text(a, Modifier.weight(1.3f), style = s, color = muted); listOf(b, c).forEach { Text(it, Modifier.weight(1f), style = s.tabular, textAlign = TextAlign.End, color = if (head) muted else Color.Unspecified) } }
                line("When it happened", "First time", "Last time", true)
                x.last.forEachIndexed { i, v -> val a = x.first.getOrNull(i)?.takeIf { it.name == v.name }; line(v.name, a?.let { "${it.value} ${it.unit}".trim() } ?: "", "${v.value} ${v.unit}".trim(), false) }
            }
        }
    }
}

// ---- check ---------------------------------------------------------------------------------------------------------
@Composable
private fun CheckPage(book: EepromBook, wide: Boolean, open: (Over) -> Unit) {
    val docs = book.shown; val parts = remember(book) { docs.associate { it.id to PdkEeprom.partsOk(if (it.changed) PdkEeprom.seal(it.cur) else it.cur) } }
    @Composable fun line(name: String, cell: (Doc) -> Boolean?, none: String = "–") = Column {
        val cells = @Composable { Row { docs.forEach { d -> Box(Modifier.weight(1f).height(26.dp), contentAlignment = Alignment.Center) { when (cell(d)) {
            true -> Icon(Icons.Rounded.CheckCircle, "correct", Modifier.size(20.dp), tint = Status.good); false -> Icon(Icons.Rounded.Cancel, "wrong", Modifier.size(20.dp), tint = Status.bad); null -> Text(none, color = muted) } } } } }
        if (wide) Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) { Text(name, Modifier.width(280.dp).padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium); Box(Modifier.weight(1f)) { cells() } }
        else Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { Text(name, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = muted); cells() }
        HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
    Column(Modifier.fillMaxSize()) {
        Heads(docs, book.ref, wide) { open(Over.Compare) }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            fun LazyListScope.title(t: String, n: String) = item { Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)) { Text(t, style = MaterialTheme.typography.titleMedium); Text(n, style = MaterialTheme.typography.bodySmall, color = muted) } }
            title("Records and checksums", "Saving calculates the sums by itself. A read from the car has none to check: the control unit writes them later.")
            item { line("Every record is whole", { d -> if (d.file.fromCar) null else d.file.bad == 0 }) }
            items(PdkEeprom.BLOCKS.entries.toList()) { (id, n) -> line("$id. $n", { d -> d.file.blocks[id]?.ok }) }
            title("Parts of the learned values", "The learned values are 14 parts, each with its own version and sum.")
            items(PdkEeprom.PARTS.size) { i -> line(PdkEeprom.PARTS[i].title, { d -> if (d.file.fromCar) null else parts.getValue(d.id)[i] }) }
        }
    }
}
