package com.owis.diag.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.owis.diag.eeprom.*
import com.owis.diag.ui.*
import com.owis.diag.ui.theme.Status

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismiss: () -> Unit, side: Int = 20, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = side.dp, end = side.dp, bottom = 20.dp)) { content(); Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
}
@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelMedium, color = muted, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
@Composable
private fun Note(text: String, modifier: Modifier = Modifier) = Text(text, style = MaterialTheme.typography.bodyMedium, color = muted, modifier = modifier)
@Composable
private fun Warning(text: String) = Row(Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(14.dp)).background(Status.warnBg).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(Icons.Rounded.WarningAmber, null, tint = Status.warn); Spacer(Modifier.width(10.dp)); Text(text, style = MaterialTheme.typography.bodyMedium) }

// ---- one value -----------------------------------------------------------------------------------------------------
/** One value in every open file, and the place to change it. */
@Composable
internal fun ValueSheet(book: EepromBook, ee: EepromViewModel, addr: Int, go: (Int) -> Unit, onDismiss: () -> Unit) {
    val f = PdkEeprom.field(addr); val g = PdkEeprom.GROUPS.first { it.id == f.group }; val siblings = remember(f.group) { PdkEeprom.of(f.group) }; val at = siblings.indexOf(f)
    val targets = book.docs.filter { it.editable }; var pick by remember { mutableStateOf<Long?>(null) }
    val d = targets.firstOrNull { it.id == pick } ?: book.work ?: targets.firstOrNull { it.shown } ?: targets.firstOrNull()
    fun textOf(x: Doc) = x.show(f).let { TextFieldValue(it, TextRange(it.length)) }
    var text by remember(addr, d?.id, d?.cur) { mutableStateOf(d?.let(::textOf) ?: TextFieldValue("")) }
    // a value taken over from another file is copied exactly; typing makes it a typed value again
    var taken by remember(addr, d?.id, d?.cur) { mutableStateOf<Doc?>(null) }; val source = taken?.takeIf { it.show(f) == text.text }
    val typed = PdkEeprom.typed(f, text.text); val ok = typed as? Typed.Ok
    val dirty = d != null && if (source != null) !PdkEeprom.same(source.cur, d.cur, f) else ok != null && d.show(f) != text.text && !PdkEeprom.same(PdkEeprom.with(d.cur, f, ok.value), d.cur, f)
    val apply = { if (d != null && ok != null) { if (source != null) ee.take(source.id, d.id, f) else ee.set(d.id, f, ok.value); onDismiss() } }
    Sheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(f.name, style = MaterialTheme.typography.titleLarge); Text(g.title, style = MaterialTheme.typography.bodyMedium, color = muted) }
            IconButton({ go(siblings[at - 1].addr) }, enabled = at > 0) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous value") }
            IconButton({ go(siblings[at + 1].addr) }, enabled = at < siblings.lastIndex) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next value") }
        }
        if (f.sure != Sure.Known) Note(f.sure.note, Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(10.dp))
        val base = book.ref
        book.docs.forEach { x -> val delta = if (base != null && base.id != x.id) PdkEeprom.delta(f, x.cur, base.cur) else ""
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                DocMark(x); Spacer(Modifier.width(10.dp)); Text(x.label, style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); Spacer(Modifier.width(10.dp))
                if (delta.isNotEmpty()) { Text(delta, style = MaterialTheme.typography.bodySmall.tabular, color = Status.warn); Spacer(Modifier.width(10.dp)) }
                Text((x.show(f) + " " + f.unit).trim(), style = MaterialTheme.typography.titleSmall.tabular, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 190.dp))
                if (f.editable && d != null) TextButton({ text = textOf(x); taken = x }, enabled = !PdkEeprom.same(x.cur, d.cur, f) || x.show(f) != text.text, modifier = Modifier.padding(start = 6.dp)) { Text("Use") }
            } }
        if (!f.editable) { Note(if (f.copyable && targets.isNotEmpty() && book.docs.size > 1) "Shown only. It changes together with its group: use Copy… next to \"${g.title}\"." else "Shown only.", Modifier.padding(top = 10.dp)); return@Sheet }
        if (d == null) { Note("Only reads from the car are open. Add a full EEPROM file to change a value in it.", Modifier.padding(top = 10.dp)); return@Sheet }
        HorizontalDivider(Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
        if (targets.size > 1) { Label("Change it in"); DocChips(targets, d.id, { pick = it }) } else Label("Change it in ${d.letter} · ${d.label}")
        val step = when { f.kind == Kind.Mm -> 0.05; f.group == "maps" || f.group == "hyd" || f.group == "ofs" -> 10.0; else -> 1.0 }
        fun nudge(s: Double) { val v = ((ok?.value ?: PdkEeprom.value(d.cur, f)) + s).coerceIn(f.lo, f.hi); PdkEeprom.number(v, if (f.kind == Kind.Mm) 2 else 0).let { text = TextFieldValue(it, TextRange(it.length)) } }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val shape = RoundedCornerShape(16.dp)
            FilledTonalIconButton({ nudge(-step) }, Modifier.size(56.dp), shape = shape) { Icon(Icons.Rounded.Remove, "Less") }
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, isError = typed is Typed.Bad, shape = shape, textStyle = MaterialTheme.typography.headlineSmall.tabular.copy(textAlign = TextAlign.Center), suffix = if (f.unit.isEmpty()) null else ({ Text(f.unit) }),
                leadingIcon = if (f.lo < 0 && f.hi > 0) ({ TextButton({ val s = text.text.trim(); val n = if (s.startsWith("−") || s.startsWith("-")) s.drop(1) else "−$s"; text = TextFieldValue(n, TextRange(n.length)) }, contentPadding = PaddingValues(0.dp)) { Text("±", style = MaterialTheme.typography.titleLarge) } }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (dirty) apply() }))
            FilledTonalIconButton({ nudge(step) }, Modifier.size(56.dp), shape = shape) { Icon(Icons.Rounded.Add, "More") }
        }
        Text(when { typed is Typed.Bad -> typed.why
                ok!!.unusual -> "Outside the usual ${PdkEeprom.range(f.usualLo!!, f.usualHi!!)}. Check it before you use the file."
                else -> (if (f.usualLo != null) "Usual ${PdkEeprom.range(f.usualLo, f.usualHi!!)}, a" else "A") + "llowed ${PdkEeprom.range(f.lo, f.hi)}" },
            style = MaterialTheme.typography.bodySmall, color = if (typed is Typed.Bad) MaterialTheme.colorScheme.error else if (ok!!.unusual) Status.warn else muted, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = TextAlign.Center)
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SoftButton("Restore", Icons.Rounded.Restore, { ee.restore(d.id, f); onDismiss() }, Modifier.weight(1f).height(60.dp), enabled = d.isChanged(f))
            BigButton("Change ${d.letter}", Icons.Rounded.Check, apply, Modifier.weight(1f), enabled = dirty)
        }
        if (d.isChanged(f)) Note("In the file: ${PdkEeprom.show(f, d.file.learned)} ${f.unit}".trim(), Modifier.fillMaxWidth().padding(top = 10.dp))
    }
}

// ---- one byte ------------------------------------------------------------------------------------------------------
@Composable
internal fun ByteSheet(book: EepromBook, ee: EepromViewModel, view: EepromView, offset: Int, onDismiss: () -> Unit) {
    val (a, b) = hexPair(book, view); val base = hexBase(view.hexBlock); val addr = base + offset; val da = hexData(a, view.hexBlock); val old = da?.getOrNull(offset)?.toInt()?.and(255)
    val learned = view.hexBlock == 4; val f = if (learned) PdkEeprom.fieldAt(addr) else null; val part = if (learned) PdkEeprom.partAt(addr) else null
    val can = learned && a.editable && !PdkEeprom.locked(addr); var text by remember { mutableStateOf(old?.let { "%02X".format(it) } ?: "") }; val v = text.takeIf { Regex("[0-9A-Fa-f]{2}").matches(it) }?.toInt(16)
    val apply = { if (v != null && v != old) { ee.setByte(a.id, addr, v); onDismiss() } }
    Sheet(onDismiss) {
        Text((if (base > 0) "Address D000%04X" else "Position %04X").format(addr), style = MaterialTheme.typography.titleLarge)
        Note(f?.name ?: part?.title ?: PdkEeprom.BLOCKS[view.hexBlock] ?: "Whole file", Modifier.padding(top = 2.dp, bottom = 10.dp))
        listOfNotNull(a, b.takeIf { it.id != a.id }).forEach { x -> val n = hexData(x, view.hexBlock)?.getOrNull(offset)?.toInt()?.and(255)
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) { DocMark(x); Spacer(Modifier.width(10.dp)); Text(x.label, style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (f != null) { Text(x.show(f) + " " + f.unit, style = MaterialTheme.typography.bodyMedium.tabular, color = muted); Spacer(Modifier.width(14.dp)) }
                Text(n?.let { "%02X".format(it) } ?: "–", style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace)) } }
        if (!can) { Note(when { !learned -> "Only the learned values can be changed. Everything else in the file is shown only."
            !a.editable -> "A read from the car cannot be changed. Put a full EEPROM file on the first line."
            else -> "Protected: a checksum, a version or a counter. Saving calculates the checksums by itself." }, Modifier.padding(top = 12.dp)); return@Sheet }
        Label("New value in ${a.letter} · ${a.label}")
        OutlinedTextField(text, { s -> text = s.filter { it.isDigit() || it.uppercaseChar() in 'A'..'F' }.take(2).uppercase() }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp), isError = v == null, textStyle = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center),
            supportingText = { Text("Two digits, 00 to FF. The Values page changes whole numbers.") }, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { apply() }))
        Spacer(Modifier.height(12.dp)); BigButton("Change ${a.letter}", Icons.Rounded.Check, apply, enabled = v != null && v != old)
    }
}

// ---- copy ----------------------------------------------------------------------------------------------------------
@Composable
internal fun CopySheet(book: EepromBook, ee: EepromViewModel, o: Over.Copy, onDismiss: () -> Unit) {
    var group by remember { mutableStateOf(o.group) }; val targets = book.docs.filter { it.editable }
    var from by remember { mutableStateOf(o.from ?: book.docs.firstOrNull { it.id != (o.into ?: book.work?.id) && (it.file.fromCar || it.id == book.refId) }?.id ?: book.docs.first { it.id != (o.into ?: book.work?.id) }.id) }
    var into by remember { mutableStateOf(o.into ?: book.work?.id?.takeIf { it != from } ?: targets.firstOrNull { it.id != from }?.id ?: 0) }
    val a = book.doc(from); val b = book.doc(into)?.takeIf { it.id != from }; val g = PdkEeprom.GROUPS.firstOrNull { it.id == group }; val fields = if (g == null) PdkEeprom.FIELDS else PdkEeprom.of(g.id).filter { it.copyable }
    Sheet(onDismiss) {
        Text("Copy learned values", style = MaterialTheme.typography.headlineSmall)
        Label("What"); var menu by remember { mutableStateOf(false) }
        Box { OutlinedButton({ menu = true }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) { Text(g?.title ?: "Everything learned", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface); Icon(Icons.Rounded.ExpandMore, null) }
            DropdownMenu(menu, { menu = false }) { DropdownMenuItem({ Text("Everything learned") }, { group = null; menu = false }); PdkEeprom.GROUPS.forEach { x -> DropdownMenuItem({ Text(x.title) }, { group = x.id; menu = false }) } } }
        Label("From"); DocChips(book.docs, from, { from = it; if (into == it) into = targets.firstOrNull { t -> t.id != it }?.id ?: 0 })
        Label("Into"); DocChips(targets.filter { it.id != from }, into, { into = it })
        val n = if (a != null && b != null) fields.count { !PdkEeprom.same(a.cur, b.cur, it) } else 0
        Note(when { b == null -> "Open another full EEPROM file to copy into."; n == 0 -> "${a!!.letter} and ${b.letter} already have the same values here."
            else -> "$n value${if (n == 1) "" else "s"} in ${b.letter} will change." + if (g == null) " VIN, mileage, faults and the race-start counters of ${b.letter} stay as they are." else "" }, Modifier.padding(top = 16.dp))
        if (a != null && b != null && a.file.info.sw != b.file.info.sw) Warning("${a.letter} has software ${a.file.info.sw}, ${b.letter} has ${b.file.info.sw}. Values of one software do not have to suit the other.")
        Spacer(Modifier.height(16.dp))
        BigButton(if (b == null) "Copy" else "Copy into ${b.letter}", Icons.Rounded.ContentCopy, { if (g == null) ee.copyAll(from, into) else ee.copyFields(from, into, fields, g.title); onDismiss() }, enabled = b != null && n > 0)
    }
}

// ---- save ----------------------------------------------------------------------------------------------------------
@Composable
internal fun SaveSheet(d: Doc, ee: EepromViewModel, host: EepromHost, onDismiss: () -> Unit) {
    val odd = d.changes.filter { f -> f.unusual(PdkEeprom.value(d.cur, f)) }; var all by remember { mutableStateOf(false) }
    Sheet(onDismiss) {
        Text("Save ${d.letter} as a new file", style = MaterialTheme.typography.headlineSmall)
        Note("${d.label}: ${changeText(d)}. The checksums are calculated and the new file is read back before it is saved. The original stays as it is.", Modifier.padding(top = 4.dp, bottom = 8.dp))
        (if (all) d.changes else d.changes.take(8)).forEach { f -> Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) { Text(f.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("${PdkEeprom.brief(f, d.file.learned)}  →  ", style = MaterialTheme.typography.bodyMedium.tabular, color = muted); Text(PdkEeprom.brief(f, d.cur), style = MaterialTheme.typography.titleSmall.tabular) } }
        if (d.changes.size > 8) TextButton({ all = !all }) { Text(if (all) "Show fewer" else "Show all ${d.changes.size}") }
        if (odd.isNotEmpty()) Warning("Outside the usual range: " + odd.take(4).joinToString("; ") { it.name } + (if (odd.size > 4) " and ${odd.size - 4} more" else "") + ".")
        Note("For a control unit with software ${d.file.info.sw}. OWIS does not write it into the car. Before anyone does, a full backup of what is in the control unit has to be kept.", Modifier.padding(top = 14.dp, bottom = 16.dp))
        BigButton("Save on the phone", Icons.Rounded.Save, { onDismiss(); host.onSave(d.id, ee.newName(d)) }); Spacer(Modifier.height(10.dp))
        SoftButton("Share", Icons.Rounded.IosShare, { ee.forSharing(d.id)?.let { onDismiss(); host.onShare(it) } }, Modifier.fillMaxWidth())
    }
}

// ---- files and comparison ------------------------------------------------------------------------------------------
@Composable
internal fun AddSheet(book: EepromBook, ee: EepromViewModel, host: EepromHost, onDismiss: () -> Unit) {
    val own = remember { host.ownFiles() }
    Sheet(onDismiss, side = 4) {
        Text("Add a file", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
        ListRow(Icons.Rounded.FolderOpen, "Choose from the phone", "A dump of 32 or 128 KB, or a .zip; several at once", { onDismiss(); host.onPickFiles() })
        if (host.canRead) ListRow(Icons.Rounded.DirectionsCar, "Read from the car", "The learned values of the gearbox in the car; nothing is changed", { onDismiss(); host.onReadCar() })
        if (own.isNotEmpty()) { SectionLabel("Read earlier with OWIS", Modifier.padding(start = 12.dp)); own.forEach { f -> ListRow(if (f.name.contains("learned")) Icons.Rounded.Psychology else Icons.Rounded.Memory, EepromBook.labelFor(f.name), if (f.name.contains("learned")) "Learned values" else "Whole EEPROM", { onDismiss(); ee.addPaths(listOf(f.path)) }) } }
        if (!host.canRead) Note("To read the gearbox of your car, connect the adapter first (PDK gearbox, Connect).", Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp))
    }
}

@Composable
internal fun CompareSheet(book: EepromBook, ee: EepromViewModel, onDismiss: () -> Unit) = Sheet(onDismiss) {
    Text("What to compare", style = MaterialTheme.typography.headlineSmall)
    Note("Tap a file to compare the others with it. The switch shows or hides its column.", Modifier.padding(top = 4.dp, bottom = 8.dp))
    book.docs.forEach { d -> val on = d.id == book.ref?.id
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface).clickable { ee.compareWith(d.id) }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            DocMark(d, 14); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(d.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (on) "The others are compared with it" else d.file.info.sw + " · " + d.file.info.market, style = MaterialTheme.typography.bodySmall, color = muted) }
            Switch(d.shown, { ee.toggle(d.id) }, enabled = !(d.shown && book.shown.size == 1)) } }
    Spacer(Modifier.height(14.dp)); BigButton("Done", Icons.Rounded.Check, onDismiss)
}

@Composable
internal fun RenameDialog(d: Doc, onName: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(d.label, TextRange(0, d.label.length))) }; val ok = { onName(text.text); onDismiss() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Name of ${d.letter}") }, text = { OutlinedTextField(text, { text = it }, singleLine = true, shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { ok() })) },
        confirmButton = { Button(ok, shape = RoundedCornerShape(14.dp), enabled = text.text.isNotBlank()) { Text("Rename") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } }, shape = RoundedCornerShape(26.dp))
}
