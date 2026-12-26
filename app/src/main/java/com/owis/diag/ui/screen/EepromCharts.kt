package com.owis.diag.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.owis.diag.eeprom.*
import com.owis.diag.ui.*
import com.owis.diag.ui.theme.Status
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

private enum class Align { Start, Center, End }
private fun DrawScope.label(m: TextMeasurer, s: String, x: Float, y: Float, style: TextStyle, align: Align) { val t = m.measure(s, style); drawText(t, topLeft = Offset(x - when (align) { Align.Start -> 0f; Align.Center -> t.size.width / 2f; Align.End -> t.size.width.toFloat() }, y - t.size.height / 2f)) }

// ---- charts --------------------------------------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChartsPage(book: EepromBook, wide: Boolean, open: (Over) -> Unit) {
    val docs = book.shown; val tap = { f: Field -> open(Over.Value(f.addr)) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().clickable { open(Over.Compare) }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { docs.forEach { d -> Row(verticalAlignment = Alignment.CenterVertically) { DocMark(d); Spacer(Modifier.width(6.dp)); Text(d.label, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp)) } } }
            Icon(Icons.Rounded.Tune, "Choose the files", tint = muted, modifier = Modifier.size(20.dp)) }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val pair = @Composable { a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit -> if (wide) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { a(Modifier.weight(1f)); b(Modifier.weight(1f)) } else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { a(Modifier); b(Modifier) } }
            Panel { Text("Shift-rod positions", style = MaterialTheme.typography.titleMedium); Text("Millimetres. A full dot is neutral or the end of travel, a ring is the synchro point. Tap a dot for the numbers.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(bottom = 10.dp))
                val rod = @Composable { r: Int, m: Modifier -> val a = 0xC998 + 12 * r; Lanes(m, "Rod ${r + 1}", docs, listOf(a + 6 to true, a + 8 to false, a to true, a + 4 to false, a + 2 to true).map { (x, full) -> PdkEeprom.field(x) to full }, -12.0, 12.0, 4.0, tap) }
                pair({ rod(0, it) }, { rod(1, it) }); Spacer(Modifier.height(14.dp)); pair({ rod(2, it) }, { rod(3, it) }) }
            Panel { Text("Clutch touch points", style = MaterialTheme.typography.titleMedium); Text(PdkEeprom.GROUPS[1].note, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(bottom = 10.dp))
                val f = listOf(PdkEeprom.field(0xC892), PdkEeprom.field(0xC894)); val top = max(400.0, ceil(docs.maxOf { d -> f.maxOf { abs(PdkEeprom.value(d.cur, it)) } } / 200) * 200)
                pair({ Lanes(it, "Clutch 1", docs, listOf(f[0] to true), -top, top, top / 2, tap) }, { Lanes(it, "Clutch 2", docs, listOf(f[1] to true), -top, top, top / 2, tap) }) }
            Panel { Text("Pressure correction", style = MaterialTheme.typography.titleMedium); Text(PdkEeprom.GROUPS.first { it.id == "ofs" }.note, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(bottom = 10.dp))
                val f = PdkEeprom.of("ofs"); pair({ Lines(it, "Row 1", docs, f.take(12), tap) }, { Lines(it, "Row 2", docs, f.drop(12), tap) }) }
        }
    }
}

/** Points on a scale, one lane per file. */
@Composable
private fun Lanes(modifier: Modifier, title: String, docs: List<Doc>, points: List<Pair<Field, Boolean>>, lo: Double, hi: Double, tick: Double, onTap: (Field) -> Unit) {
    val m = rememberTextMeasurer(); val small = MaterialTheme.typography.labelSmall.tabular.copy(color = muted); val key = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val grid = MaterialTheme.colorScheme.outlineVariant; val axis = MaterialTheme.colorScheme.outline; val card = MaterialTheme.colorScheme.surface; val colors = docs.map { docColor(it.slot) }
    val say = docs.joinToString(". ") { d -> "${d.letter}: " + points.joinToString(", ") { (f, _) -> "${f.name} ${d.show(f)}" } }
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Canvas(Modifier.fillMaxWidth().height((docs.size * 24 + 22).dp).semantics { contentDescription = say }.pointerInput(docs, points) { detectTapGestures { p ->
            val x0 = 26.dp.toPx(); val x1 = size.width - 14.dp.toPx(); val d = docs[(p.y / 24.dp.toPx()).toInt().coerceIn(0, docs.lastIndex)]
            onTap(points.minBy { (f, _) -> abs(x0 + ((PdkEeprom.value(d.cur, f).coerceIn(lo, hi) - lo) / (hi - lo)).toFloat() * (x1 - x0) - p.x) }.first) } }) {
            val x0 = 26.dp.toPx(); val x1 = size.width - 14.dp.toPx(); val lane = 24.dp.toPx(); val bottom = lane * docs.size; fun x(v: Double) = x0 + ((v.coerceIn(lo, hi) - lo) / (hi - lo)).toFloat() * (x1 - x0)
            var v = lo; while (v <= hi + 1e-9) { drawLine(if (abs(v) < 1e-9) axis else grid, Offset(x(v), 0f), Offset(x(v), bottom + 3.dp.toPx()), 1.dp.toPx()); label(m, PdkEeprom.number(v), x(v), bottom + 13.dp.toPx(), small, Align.Center); v += tick }
            docs.forEachIndexed { i, d -> val y = lane * i + lane / 2; label(m, "${d.letter}", 0f, y, key, Align.Start)
                points.forEach { (f, full) -> val c = Offset(x(PdkEeprom.value(d.cur, f)), y)
                    if (full) { drawCircle(card, 7.5.dp.toPx(), c); drawCircle(colors[i], 5.5.dp.toPx(), c) } else { drawCircle(card, 6.dp.toPx(), c); drawCircle(colors[i], 4.5.dp.toPx(), c, style = Stroke(2.dp.toPx())) } } }
        }
    }
}

/** One line per file over a row of points. */
@Composable
private fun Lines(modifier: Modifier, title: String, docs: List<Doc>, fields: List<Field>, onTap: (Field) -> Unit) {
    val m = rememberTextMeasurer(); val small = MaterialTheme.typography.labelSmall.tabular.copy(color = muted); val key = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    val grid = MaterialTheme.colorScheme.outlineVariant; val colors = docs.map { docColor(it.slot) }; val all = docs.flatMap { d -> fields.map { PdkEeprom.value(d.cur, it) } }
    var step = 50.0; while ((all.max() - all.min()) / step > 5) step *= 2
    val lo = floor((all.min() - 15) / step) * step; val hi = max(ceil((all.max() + 15) / step) * step, lo + step)
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 6.dp))
        Canvas(Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = "$title, " + docs.joinToString(". ") { d -> "${d.letter}: " + fields.joinToString(", ") { d.show(it) } } }.pointerInput(fields) { detectTapGestures { p ->
            val x0 = 44.dp.toPx(); val x1 = size.width - 26.dp.toPx(); onTap(fields[(((p.x - x0) / (x1 - x0)) * fields.lastIndex).roundToInt().coerceIn(0, fields.lastIndex)]) } }) {
            val x0 = 44.dp.toPx(); val x1 = size.width - 26.dp.toPx(); val y0 = 8.dp.toPx(); val y1 = size.height - 22.dp.toPx()
            fun x(i: Int) = x0 + (x1 - x0) * i / fields.lastIndex
            fun y(v: Double) = y0 + ((hi - v) / (hi - lo)).toFloat() * (y1 - y0)
            var v = lo; while (v <= hi + 1e-9) { drawLine(grid, Offset(x0, y(v)), Offset(x1, y(v)), 1.dp.toPx()); label(m, PdkEeprom.number(v), x0 - 8.dp.toPx(), y(v), small, Align.End); v += step }
            fields.indices.forEach { label(m, "${it + 1}", x(it), size.height - 8.dp.toPx(), small, Align.Center) }
            docs.forEachIndexed { i, d -> val path = Path(); fields.forEachIndexed { k, f -> val q = Offset(x(k), y(PdkEeprom.value(d.cur, f))); if (k == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }; drawPath(path, colors[i], style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            var last = -1e9f; docs.indices.sortedBy { y(PdkEeprom.value(docs[it].cur, fields.last())) }.forEach { i -> val at = max(y(PdkEeprom.value(docs[i].cur, fields.last())), last + 14.dp.toPx()); last = at; label(m, "${docs[i].letter}", x1 + 8.dp.toPx(), at, key, Align.Start) }
        }
    }
}

// ---- clutch maps ---------------------------------------------------------------------------------------------------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapsPage(book: EepromBook, view: EepromView, wide: Boolean, open: (Over) -> Unit) {
    val d = book.doc(view.mapDoc) ?: book.shown.first(); val ref = book.ref; val canDiff = ref != null && ref.id != d.id; val diff = view.mapDiff && canDiff; val cells = remember { PdkEeprom.of("maps") }
    val v = cells.map { PdkEeprom.value(d.cur, it) }; val dv = if (diff) cells.map { PdkEeprom.value(d.cur, it) - PdkEeprom.value(ref!!.cur, it) } else emptyList(); val lo = v.min(); val hi = v.max(); val dm = max(100.0, dv.maxOfOrNull { abs(it) } ?: 0.0)
    val up = docColor(0); val down = if (isDark) Color(0xFFEB6263) else Color(0xFFEC4647)
    Column(Modifier.fillMaxSize()) {
        DocChips(book.docs, d.id, { view.mapDoc = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (book.docs.size > 1) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!diff, { view.mapDiff = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Values") }
                SegmentedButton(diff, { if (!canDiff) view.mapDoc = book.docs.first { it.id != ref?.id }.id; view.mapDiff = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Difference to ${ref!!.letter}") }
            }
            Text(if (diff) "Blue is more than in ${ref!!.letter} · ${ref.label}, red is less. Tap a field for the numbers." else PdkEeprom.GROUPS.last().note, style = MaterialTheme.typography.bodySmall, color = muted)
            val map = @Composable { k: Int, m: Modifier -> Panel(m, padding = 14.dp) {
                Text("Clutch ${k + 1}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp))
                Row(Modifier.padding(top = 8.dp)) { Spacer(Modifier.width(24.dp)); (1..6).forEach { Text("$it", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = muted, textAlign = TextAlign.Center) } }
                for (r in 0..6) Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) { Text("${r + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.labelSmall, color = muted, textAlign = TextAlign.Center)
                    for (c in 0..5) { val i = k * 42 + r * 6 + c; val f = cells[i]; val shape = RoundedCornerShape(6.dp)
                        val bg = if (diff) dv[i].let { x -> if (x == 0.0) MaterialTheme.colorScheme.surfaceVariant else (if (x > 0) up else down).copy(alpha = (0.10 + 0.5 * abs(x) / dm).toFloat()) } else up.copy(alpha = (0.07 + 0.5 * (v[i] - lo) / (hi - lo).coerceAtLeast(1.0)).toFloat())
                        Box(Modifier.weight(1f).height(42.dp).padding(horizontal = 1.5.dp).clip(shape).background(bg).then(if (d.isChanged(f)) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape) else Modifier).clickable { open(Over.Value(f.addr)) }, contentAlignment = Alignment.Center) {
                            Text(if (diff) (if (dv[i] > 0) "+" else "") + PdkEeprom.number(dv[i]) else PdkEeprom.number(v[i]), style = MaterialTheme.typography.bodyMedium.tabular.copy(fontSize = 13.sp), fontWeight = FontWeight.Medium, maxLines = 1) } } }
            } }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { map(0, Modifier.weight(1f)); map(1, Modifier.weight(1f)) } else { map(0, Modifier); map(1, Modifier) }
            if (book.docs.any { it.id != d.id && it.editable }) SoftButton("Copy these maps into another file", Icons.Rounded.ContentCopy, { open(Over.Copy("maps", from = d.id)) }, Modifier.fillMaxWidth())
        }
    }
}

// ---- hex -----------------------------------------------------------------------------------------------------------
/** The two files on the hex page: the first can be changed, the second is there to compare. */
internal fun hexPair(book: EepromBook, view: EepromView): Pair<Doc, Doc> { val a = book.doc(view.hexA) ?: book.work ?: book.docs.firstOrNull { it.editable } ?: book.docs.first(); return a to (book.doc(view.hexB) ?: book.docs.firstOrNull { it.id != a.id } ?: a) }
/** 0 = the whole file as it was opened; otherwise the data block without its header. */
internal fun hexData(d: Doc, block: Int): ByteArray? = when { block == 0 -> d.file.raw; block == 4 -> d.cur; d.file.fromCar -> if (block == 8) d.file.ident else null
    else -> d.file.blocks[block]?.payload?.let { p -> val skip = PdkEeprom.RAM_OF[block]?.first ?: 2; if (p.size > skip) p.copyOfRange(skip, p.size) else null } }
internal fun hexBase(block: Int) = PdkEeprom.RAM_OF[block]?.second ?: 0

@Composable
internal fun HexPage(book: EepromBook, view: EepromView, wide: Boolean, open: (Over) -> Unit) {
    val (a, b) = hexPair(book, view); val two = a.id != b.id; val block = view.hexBlock; val da = remember(a, block) { hexData(a, block) }; val db = remember(b, block) { if (two) hexData(b, block) else null }; val base = hexBase(block)
    val per = if (wide) 16 else 8; val len = max(da?.size ?: 0, db?.size ?: 0); val rows = (len + per - 1) / per; val list = rememberLazyListState(); val scope = rememberCoroutineScope()
    // rows next to each other that differ are one place to stop at
    val groups = remember(da, db, per) { val out = ArrayList<IntRange>(); if (da != null && db != null) for (r in 0 until rows) if ((r * per until (r + 1) * per).any { i -> da.getOrNull(i) != db.getOrNull(i) }) { if (out.isNotEmpty() && out.last().last == r - 1) out[out.lastIndex] = out.last().first..r else out += r..r }; out }
    var at by remember(a.id, b.id, block, per) { mutableIntStateOf(-1) }
    LaunchedEffect(block) { list.scrollToItem(0) }
    val diffBg = Status.warnBg; val diffInk = Status.warn; val editBg = MaterialTheme.colorScheme.primaryContainer; val editInk = MaterialTheme.colorScheme.onPrimaryContainer; val dim = muted
    @Composable fun line(d: Doc, x: ByteArray?, y: ByteArray?, row: Int, mono: TextStyle) = Row(verticalAlignment = Alignment.CenterVertically) {
        if (two) { Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(docColor(d.slot))); Spacer(Modifier.width(8.dp)) }
        val orig = if (block == 4) d.file.learned else null; var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        val s = buildAnnotatedString { for (k in 0 until per) { val i = row * per + k; val v = x?.getOrNull(i)
                if (v == null) append("  ") else { val differs = y != null && y.getOrNull(i) != v; val edited = orig != null && orig[i] != v
                    if (edited) withStyle(SpanStyle(background = editBg, color = editInk, fontWeight = FontWeight.Bold)) { append("%02X".format(v)) } else if (differs) withStyle(SpanStyle(background = diffBg, color = diffInk)) { append("%02X".format(v)) } else append("%02X".format(v)) }
                append(if (per == 16 && k == 7) "  " else " ") }
            append(" "); withStyle(SpanStyle(color = dim)) { for (k in 0 until per) append(x?.getOrNull(row * per + k)?.toInt()?.let { c -> if (c in 32..126) c.toChar() else '·' } ?: ' ') } }
        Text(s, style = mono, maxLines = 1, softWrap = false, onTextLayout = { layout = it }, modifier = Modifier.pointerInput(row, d.id, block) { detectTapGestures { p -> layout?.let { l ->
            val c = l.getOffsetForPosition(p); val k = if (per == 16 && c >= 25) (c - 1) / 3 else c / 3; val i = row * per + k; if (k < per && i < len) open(Over.Byte(i)) } } })
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(PdkEeprom.BLOCKS[block] ?: "Whole file", null, PdkEeprom.BLOCKS.map { (id, n) -> id.toLong() to "$id. $n" } + (0L to "Whole file")) { view.hexBlock = it.toInt() }
            Choice(a.label, a, book.docs.map { it.id to "${it.letter}  ${it.label}" }) { if (it == b.id) view.hexB = a.id; view.hexA = it }
            if (book.docs.size > 1) { Icon(Icons.AutoMirrored.Rounded.CompareArrows, "compared with", Modifier.align(Alignment.CenterVertically), tint = muted); Choice(b.label, b, book.docs.map { it.id to "${it.letter}  ${it.label}" }) { if (it == a.id) view.hexA = b.id; view.hexB = it } }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (rows == 0) Box(Modifier.weight(1f)) { EmptyState(Icons.Rounded.Info, "Not in these files", "A read from the car holds only the learned values and the identification.") }
        else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // as large as the width allows: 4 digits of address, 3 characters a byte, one a letter (a monospace letter is 0.6 of its size)
            val size = with(LocalDensity.current) { ((maxWidth - 32.dp - 30.dp).toPx() / (0.602f * (6 + per * 4 + per / 16))).toSp().value.coerceIn(11.5f, 16f) }
            val mono = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = (size * 1.55f).sp)
            LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()), list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                items(rows) { r -> val marked = groups.getOrNull(at)?.contains(r) == true
                    Row(Modifier.background(if (marked) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent).padding(vertical = if (two) 4.dp else 0.dp)) { Text("%04X".format(base + r * per), style = mono, color = dim); Spacer(Modifier.width(10.dp)); Column { line(a, da, db, r, mono); if (two) line(b, db, da, r, mono) } } }
            }
        }
        if (two && rows > 0) {
            val shown = groups.getOrNull(at); val first by remember { derivedStateOf { list.firstVisibleItemIndex } }
            // from the marked group, or from what is on the screen when nothing is marked
            val before = if (shown != null) at - 1 else groups.indexOfLast { it.last < first }; val after = if (shown != null) at + 1 else groups.indexOfFirst { it.first >= first }.let { if (it < 0) groups.size else it }
            fun jump(to: Int) { at = to; scope.launch { val g = groups[to]; val v = list.layoutInfo.visibleItemsInfo; if (v.isEmpty() || g.first <= v.first().index || minOf(g.last, g.first + 2) >= v.last().index) list.animateScrollToItem(max(0, g.first - 2)) } }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SoftButton("Previous", Icons.Rounded.KeyboardArrowUp, { jump(before) }, Modifier.weight(1f), enabled = before in groups.indices)
                SoftButton("Next", Icons.Rounded.KeyboardArrowDown, { jump(after) }, Modifier.weight(1f), enabled = after in groups.indices)
            }
            Text(when { groups.isEmpty() -> "No differences in this part"
                    shown != null -> "Difference ${at + 1} of ${groups.size}" + (if (block == 4) PdkEeprom.partAt(base + firstDiff(da, db, shown.first * per))?.let { " · ${it.title}" } ?: "" else "")
                    else -> "${groups.size} place${if (groups.size == 1) "" else "s"} with differences. Tap a byte to see what it is." },
                style = MaterialTheme.typography.bodySmall, color = muted, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
}
private fun firstDiff(a: ByteArray?, b: ByteArray?, from: Int): Int { var i = from; while (a != null && b != null && i < max(a.size, b.size) && a.getOrNull(i) == b.getOrNull(i)) i++; return i }

@Composable
private fun Choice(text: String, doc: Doc?, options: List<Pair<Long, String>>, onPick: (Long) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box { FilterChip(false, { menu = true }, { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp)) }, leadingIcon = doc?.let { { DocMark(it) } }, trailingIcon = { Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp)) }, shape = RoundedCornerShape(12.dp))
        DropdownMenu(menu, { menu = false }) { options.forEach { (id, n) -> DropdownMenuItem({ Text(n) }, { menu = false; onPick(id) }) } } }
}
