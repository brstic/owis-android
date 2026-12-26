package com.owis.diag.eeprom

/** One value of a stored freeze frame. */
data class FaultItem(val name: String, val value: String, val unit: String)
/** One entry of the fault memory in a file. [code] is empty for an internal event without a fault code. */
data class StoredFault(val no: Int, val event: Int, val type: Int, val code: String, val text: String, val hint: String, val first: List<FaultItem>, val last: List<FaultItem>)

/** An open file: what it holds, what the user made of it, and its place (A to F) in the comparison. */
data class Doc(val id: Long, val slot: Int, val label: String, val file: EepromFile, val cur: ByteArray, val shown: Boolean = true,
               /** The learned data as last saved to a new file: nothing is lost when this file is closed. */
               val saved: ByteArray? = null, val faults: List<StoredFault>? = null) {
    val letter get() = 'A' + slot
    val editable get() = !file.fromCar
    val changed get() = !cur.contentEquals(file.learned)
    val unsaved get() = changed && !(saved?.contentEquals(cur) ?: false)
    fun isChanged(f: Field) = !PdkEeprom.same(cur, file.learned, f)
    val changes: List<Field> by lazy { PdkEeprom.FIELDS.filter(::isChanged) }
    val changedBytes get() = cur.indices.count { cur[it] != file.learned[it] }
    fun show(f: Field) = PdkEeprom.show(f, cur)
    override fun equals(other: Any?) = this === other
    override fun hashCode() = id.hashCode()
}

/** One undo step: the learned data of a file before it, and what was done. */
class Step(val doc: Long, val before: ByteArray, val what: String)

/**
 * The files open in the EEPROM editor and everything that can be done with them. Immutable: every action gives a new
 * book, so the screen, undo and the draft on disk always agree.
 */
data class EepromBook(val docs: List<Doc> = emptyList(), val refId: Long = 0, val workId: Long = 0, val undo: List<Step> = emptyList(), val redo: List<Step> = emptyList()) {
    /** The files to compare, and the one the others are compared with. */
    val shown get() = docs.filter { it.shown }
    val ref: Doc? get() = doc(refId) ?: docs.firstOrNull()
    /** The file being changed: the one changed last, as long as it is open. */
    val work: Doc? get() = doc(workId)?.takeIf { it.editable }
    fun doc(id: Long) = docs.firstOrNull { it.id == id }
    val full get() = docs.size >= MAX

    /** Differences of [d] to the reference, of these values. */
    fun differs(d: Doc, f: Field) = ref.let { it != null && it.id != d.id && !PdkEeprom.same(d.cur, it.cur, f) }
    fun differences(d: Doc, fields: List<Field>) = fields.count { differs(d, it) }
    fun anyDiffers(f: Field) = shown.any { differs(it, f) }

    private fun put(d: Doc) = copy(docs = docs.map { if (it.id == d.id) d else it })

    fun add(d: Doc): EepromBook = copy(docs = (docs + d).sortedBy { it.slot }, refId = if (doc(refId) == null) d.id else refId)
    fun freeSlot() = (0 until MAX).first { s -> docs.none { it.slot == s } }
    fun close(id: Long): EepromBook { val left = docs.filter { it.id != id }
        return copy(docs = left, refId = if (refId == id) left.firstOrNull()?.id ?: 0 else refId, workId = if (workId == id) 0 else workId, undo = undo.filter { it.doc != id }, redo = redo.filter { it.doc != id }) }
    fun rename(id: Long, label: String) = doc(id)?.let { put(it.copy(label = label.trim().take(60).ifEmpty { it.label })) } ?: this
    /** Shows or hides a file in the comparison; the last one stays. */
    fun toggle(id: Long) = doc(id)?.let { if (it.shown && shown.size == 1) this else put(it.copy(shown = !it.shown)) } ?: this
    fun compareWith(id: Long) = doc(id)?.let { copy(refId = id).put(it.copy(shown = true)) } ?: this
    fun markSaved(id: Long, learned: ByteArray) = doc(id)?.let { put(it.copy(saved = learned)) } ?: this

    // ---- changes ---------------------------------------------------------------------------------------------------
    /** New learned data for a file, with an undo step; the same book when nothing changes. */
    fun edit(id: Long, learned: ByteArray, what: String): EepromBook {
        val d = doc(id)?.takeIf { it.editable } ?: return this; if (learned.contentEquals(d.cur)) return this
        return put(d.copy(cur = learned, shown = true)).copy(workId = id, undo = (undo + Step(id, d.cur, what)).takeLast(200), redo = emptyList())
    }
    fun set(id: Long, f: Field, v: Double) = doc(id)?.let { edit(id, PdkEeprom.with(it.cur, f, v), f.name) } ?: this
    fun setByte(id: Long, addr: Int, v: Int): EepromBook { val d = doc(id) ?: return this; if (PdkEeprom.locked(addr)) return this
        return edit(id, d.cur.copyOf().also { it[addr - PdkEeprom.RAM4] = v.toByte() }, "Byte %04X".format(addr)) }
    /** Back to what the file holds. */
    fun restore(id: Long, fields: List<Field>, what: String) = doc(id)?.let { copyInto(id, it.file.learned, fields, what) } ?: this
    fun copyFields(from: Long, into: Long, fields: List<Field>, what: String) = doc(from)?.let { copyInto(into, it.cur, fields.filter { f -> f.copyable }, what) } ?: this
    private fun copyInto(id: Long, src: ByteArray, fields: List<Field>, what: String) = doc(id)?.let { d ->
        edit(id, d.cur.copyOf().also { b -> fields.forEach { f -> src.copyInto(b, f.offset, f.offset, f.offset + f.kind.size) } }, what) } ?: this
    /** Everything the other gearbox learned. VIN, mileage, faults and race-start counters stay this file's own. */
    fun copyAll(from: Long, into: Long): EepromBook { val a = doc(from) ?: return this; val b = doc(into) ?: return this; return edit(into, PdkEeprom.transplant(a.cur, b.cur), "Everything learned") }
    fun discard(id: Long) = doc(id)?.let { edit(id, it.file.learned, "All changes undone") } ?: this

    fun undone(): EepromBook = move(undo) { left, back -> copy(undo = left, redo = redo + back) }
    fun redone(): EepromBook = move(redo) { left, back -> copy(redo = left, undo = undo + back) }
    private fun move(from: List<Step>, then: (List<Step>, Step) -> EepromBook): EepromBook {
        val s = from.lastOrNull() ?: return this; val d = doc(s.doc) ?: return this
        return then(from.dropLast(1), Step(d.id, d.cur, s.what)).put(d.copy(cur = s.before)).copy(workId = d.id)
    }

    /** The comparison as a table for a spreadsheet. */
    fun csv(): String {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        val rows = ArrayList<String>(); rows += (listOf("Group", "Value", "Address") + shown.map { "${it.letter} ${it.label}" }).joinToString(",") { q(it) }
        for (g in PdkEeprom.GROUPS) for (f in PdkEeprom.of(g.id)) rows += (listOf(g.title, f.name, "D000%04X".format(f.addr)) + shown.map { it.show(f).replace('−', '-') }).joinToString(",") { q(it) }
        return "\uFEFF" + rows.joinToString("\r\n") + "\r\n"
    }

    companion object {
        const val MAX = 6
        private val READ = Regex("PDK_(learned|donor|full)_(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})\\d{2}.*")
        private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        /** A readable name for a file: OWIS's own reads get their date, others keep their name without the ending. */
        fun labelFor(name: String): String = READ.matchEntire(name)?.destructured?.let { (kind, y, m, d, h, min) ->
            "${if (kind == "learned") "Car" else "Backup"}, ${d.toInt()} ${MONTHS.getOrElse(m.toInt() - 1) { m }} $y, $h:$min" } ?: name.substringBeforeLast('.').replace('_', ' ').trim().ifEmpty { name }.take(60)
    }
}
