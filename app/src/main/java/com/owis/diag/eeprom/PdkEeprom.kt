package com.owis.diag.eeprom

import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

/** How a learned value is stored and shown. */
enum class Kind(val size: Int) { S16(2), U16(2), U32(4), Mm(2), RodsDone(2), HydDone(4), Status(2) }

/** How sure the meaning of a value is. */
enum class Sure(val label: String, val note: String) {
    Known("", ""),
    Likely("likely", "The meaning was worked out from the control unit's program and by comparing files."),
    Unknown("unknown", "The exact meaning is not known yet. Change it only if you know why."),
}

/** A group of learned values. */
class Group(val id: String, val title: String, val note: String)

/** One learned value: where it is, how it is stored, what is allowed ([lo]…[hi]) and what is usual ([usualLo]…[usualHi]). */
class Field(val group: String, val addr: Int, val name: String, val kind: Kind, val editable: Boolean, val copyable: Boolean,
            val lo: Double, val hi: Double, val usualLo: Double?, val usualHi: Double?, val sure: Sure, val map: Triple<Int, Int, Int>?) {
    val offset get() = addr - PdkEeprom.RAM4
    val unit get() = if (kind == Kind.Mm) "mm" else ""
    fun unusual(v: Double) = usualLo != null && usualHi != null && (v < usualLo || v > usualHi)
}

/** What the user typed for a value: a number that fits, or why it does not. */
sealed interface Typed {
    data class Ok(val value: Double, val unusual: Boolean) : Typed
    data class Bad(val why: String) : Typed
}

/** One data block of the EEPROM, its newest record. [at] = where every copy of that record starts. */
class Block(val id: Int, val seq: Long, val payload: ByteArray, val at: List<Int>, val ok: Boolean)

/** Identification and use, only ever shown. */
data class Ident(val vin: String, val sw: String, val variant: String, val market: String, val part: String, val hardware: String, val programmed: String,
                 val km: Long?, val hours: Long?, val writes: Long?)

/** What is taught. */
data class Taught(val rods: Boolean, val hydraulics: Boolean, val clutches: Boolean)

/** A file that holds a gearbox EEPROM. [learned] is the part in use of the learned data; [blocks] is empty for a read from the car. */
class EepromFile internal constructor(val name: String, val raw: ByteArray, val learned: ByteArray, val ident: ByteArray, val blocks: Map<Int, Block>,
                                      val records: Int, val bad: Int, internal val place: (Int) -> Int) {
    /** Read from the running control unit: the learned data and the identification only, so it cannot be saved as an EEPROM. */
    val fromCar get() = blocks.isEmpty()
    val info: Ident by lazy { PdkEeprom.ident(this) }
}

class EepromError(message: String) : Exception(message)

/**
 * EEPROM files of the PDK 3000 gearbox control unit (Panamera 970): reading, checksums, the learned values, and building
 * a file with other learned values. Plain Kotlin, no Android and no car.
 *
 * The control unit emulates its EEPROM in two flash sectors. Each holds "F" records (block number, running number,
 * length, CRC-16, payload) and two image slots with some of the blocks; the highest running number counts. Block 4 is
 * the learned data, a copy of RAM 0xD000C790, itself made of 14 parts with their own version and checksum.
 */
object PdkEeprom {
    const val RAM4 = 0xC790
    /** Bytes of block 4 the program uses; what follows is stale. */
    const val USED = 0x810
    const val CAR_READ = 0xA00 + 0xA4
    private const val IDENT = 0xD91C
    private const val FLAT = 0x8000
    private const val DUMP128 = 0x20000
    const val MAX_FILE = 8 shl 20

    /** A part of the learned data: start, version, 16-bit words under the checksum, where the checksum is. */
    class Part(val addr: Int, val version: Int, val words: Int, val sum: Int, val title: String)
    val PARTS = listOf(
        Part(0xC790, 4, 0x5A, 0xC88E, "Clutch pressure maps"), Part(0xC890, 0x2B, 0x33, 0xC90E, "Clutches: touch points and filling"), Part(0xC910, 10, 0x1F, 0xC972, "Pressure correction"),
        Part(0xC974, 2, 6, 0xC992, "Clutch learning status"), Part(0xC994, 0x15, 0x1C, 0xCA12, "Shift rods"), Part(0xCA14, 1, 0x16, 0xCA92, "Shift-rod factors"), Part(0xCA94, 1, 1, 0xCAB4, "Small status part"),
        Part(0xCAB8, 8, 0x11, 0xCADE, "Touch point history"), Part(0xCAF8, 8, 0xC0, 0xCCF6, "Large adaptation map"), Part(0xCC94, 13, 0x1D, 0xCCF4, "Adaptation while driving"),
        Part(0xCCF8, 16, 0x5F, 0xCDB6, "Adaptation CCF8"), Part(0xCDB8, 2, 6, 0xCF16, "Small part CDB8"), Part(0xCF18, 19, 0x16, 0xCF8E, "Hydraulics"), Part(0xCF90, 4, 5, 0xCF9E, "Small part CF90"))
    /** Race-start counters: a record of use, so they are neither edited nor copied to another file. */
    private val KEEP = 0xCC24 until 0xCC28
    val BLOCKS = linkedMapOf(1 to "Software mark", 2 to "Write counters", 3 to "Memory layout", 4 to "Learned values", 5 to "Mileage and use", 6 to "Fault memory", 7 to "Identification, extra",
        8 to "Identification", 9 to "Identification, extra 2", 10 to "Small block", 11 to "Restart record", 12 to "Software mark, copy")
    /** Where a block sits in the control unit's RAM: bytes before it in the payload, address of the first. */
    val RAM_OF = mapOf(4 to (6 to 0xC790), 5 to (6 to 0xD190), 6 to (2 to 0xD310), 8 to (2 to 0xD91C), 9 to (2 to 0xD9E4))

    // ---- bytes and checksums ---------------------------------------------------------------------------------------
    private fun table(poly: Int) = IntArray(256) { i -> var a = i; repeat(8) { a = if (a and 1 != 0) (a shr 1) xor poly else a shr 1 }; a }
    private val ARC = table(0xA001)
    private val KERMIT = table(0x8408)
    private fun crc(d: ByteArray, at: Int, n: Int, t: IntArray): Int { var c = 0xABCD; for (i in at until at + n) c = (c shr 8) xor t[(d[i].toInt() xor c) and 255]; return c }
    internal fun recordCrc(d: ByteArray, at: Int, n: Int) = crc(d, at, n, ARC)
    internal fun partCrc(d: ByteArray, at: Int, n: Int) = crc(d, at, n, KERMIT)
    internal fun u8(d: ByteArray, o: Int) = d[o].toInt() and 255
    internal fun u16(d: ByteArray, o: Int) = u8(d, o) or (u8(d, o + 1) shl 8)
    internal fun u32(d: ByteArray, o: Int) = (u16(d, o).toLong() or (u16(d, o + 2).toLong() shl 16))
    internal fun put16(d: ByteArray, o: Int, v: Int) { d[o] = v.toByte(); d[o + 1] = (v shr 8).toByte() }

    // ---- reading ---------------------------------------------------------------------------------------------------
    private class Parsed(val blocks: Map<Int, Block>, val records: Int, val bad: Int)
    private class Raw(val seq: Long, val payload: ByteArray, val at: MutableList<Int>)
    private fun parse(e: ByteArray): Parsed {
        val found = HashMap<Int, Raw>(); var records = 0; var bad = 0; var image: Triple<Long, Int, Int>? = null
        for (sector in 0 until FLAT step 0x4000) {
            for (slot in 0..1) {
                val b = sector + 0x200 + slot * 0xF80; val seq = u32(e, b); val len = u16(e, b + 0xF78)
                if (u32(e, b + 0xF7C) == (seq xor 0xFFFFFFFFL) && len <= 0xF80 - 12 && recordCrc(e, b + 4, len) == u16(e, b + 0xF7A) && image.let { it == null || seq > it.first }) image = Triple(seq, b + 4, len)
            }
            var page = 0
            while (page < 62) {
                val r = sector + 0x2100 + page * 0x80; if (u8(e, r) != 0x46) { page++; continue }
                val id = u8(e, r + 1); val pages = u16(e, r + 2); val seq = u32(e, r + 4); val len = u16(e, r + 8); records++
                val fits = pages in 1..(62 - page) && 12 + len <= pages * 0x80; val last = r + (pages - 1) * 0x80
                if (fits && u8(e, last + 0x7D) == id xor 255 && u16(e, last + 0x7E) == pages && recordCrc(e, r + 12, len) == u16(e, r + 10)) {
                    val old = found[id]
                    if (old == null || seq > old.seq) found[id] = Raw(seq, e.copyOfRange(r + 12, r + 12 + len), mutableListOf(r)) else if (seq == old.seq) old.at += r
                } else bad++
                page += if (fits) pages else 1
            }
        }
        image?.let { (seq, at, len) ->
            for ((id, off, n) in listOf(Triple(5, 4, 0x188), Triple(6, 0x18C, 0x608), Triple(10, 0x794, 6), Triple(12, 0x79A, 0x10)))
                if (off + n <= len && id !in found) found[id] = Raw(seq, e.copyOfRange(at + off, at + off + n), mutableListOf())
        }
        return Parsed(found.toSortedMap().mapValues { (id, b) ->
            val p = b.payload; Block(id, b.seq, p, b.at, if (id == 3) p.size >= 2 && u16(p, 0) == 0x4711 else p.size > 2 && recordCrc(p, 2, p.size - 2) == u16(p, 0)) }, records, bad)
    }

    /** Opens a 32 or 128 KB dump, a flash file with the EEPROM in it, or the learned data OWIS reads from the car. */
    fun open(raw: ByteArray, name: String): EepromFile {
        if (raw.size > MAX_FILE) throw EepromError("This file is too large for a gearbox EEPROM.")
        if (raw.size == CAR_READ) {
            val id = raw.copyOfRange(0xA00, CAR_READ)
            if (PARTS.count { u16(raw, it.addr - RAM4) == it.version } < PARTS.size / 2) throw EepromError("This is not a read of a PDK 3000 control unit.")
            return EepromFile(name, raw, raw.copyOf(USED), id, emptyMap(), 0, 0) { it }
        }
        val n = raw.size
        val tries = if (n == DUMP128 || n == FLAT) listOf(0 to n) else listOf(n - FLAT to FLAT, n - DUMP128 to DUMP128, 0 to FLAT, 0 to DUMP128).filter { (at, size) -> at >= 0 && at + size <= n }
        for ((at, size) in tries) {
            val place: (Int) -> Int = if (size == DUMP128) { o -> at + if (o < 0x4000) o else o + 0xC000 } else { o -> at + o }
            val flat = if (size == DUMP128) raw.copyOfRange(at, at + 0x4000) + raw.copyOfRange(at + 0x10000, at + 0x14000) else raw.copyOfRange(at, at + FLAT)
            val p = parse(flat); val b4 = p.blocks[4]; val b8 = p.blocks[8]
            if (b4 != null && b8 != null && b4.at.isNotEmpty() && b4.payload.size >= 6 + USED && b8.payload.size >= 2 + 0x95)
                return EepromFile(name, raw, b4.payload.copyOfRange(6, 6 + USED), b8.payload.copyOfRange(2, b8.payload.size), p.blocks, p.records, p.bad, place)
        }
        throw EepromError(if (n < FLAT) "This file is too small for a gearbox EEPROM." else "No EEPROM of a PDK 3000 control unit in this file.")
    }

    /** Opens a file, or every EEPROM in a .zip. */
    fun openAny(raw: ByteArray, name: String): List<EepromFile> {
        if (raw.size < 4 || raw[0] != 'P'.code.toByte() || raw[1] != 'K'.code.toByte() || raw[2].toInt() != 3) return listOf(open(raw, name))
        val out = ArrayList<EepromFile>(); var total = 0L; var entries = 0
        try {
            ZipInputStream(raw.inputStream()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break; val leaf = e.name.substringAfterLast('/').substringAfterLast('\\')
                    if (++entries > 500 || total > 64L shl 20) break
                    if (e.isDirectory || leaf.startsWith("._") || leaf.isEmpty()) continue
                    val data = z.readUpTo(MAX_FILE) ?: continue; total += data.size
                    if (data.size >= CAR_READ) try { out += open(data, leaf) } catch (_: EepromError) { }
                }
            }
        } catch (_: java.io.IOException) { if (out.isEmpty()) throw EepromError("The .zip file is damaged.") }
        if (out.isEmpty()) throw EepromError("No gearbox EEPROM in this .zip.")
        return out
    }
    private fun java.io.InputStream.readUpTo(max: Int): ByteArray? {
        val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (true) { val n = read(b); if (n < 0) return o.toByteArray(); if (o.size() + n > max) return null; o.write(b, 0, n) }
    }

    // ---- checksums of the learned data and a changed file ----------------------------------------------------------
    fun partsOk(learned: ByteArray): List<Boolean> = PARTS.map { u16(learned, it.addr - RAM4) == it.version && partCrc(learned, it.addr - RAM4, it.words * 2) == u16(learned, it.sum - RAM4) }
    fun seal(learned: ByteArray): ByteArray = learned.copyOf().also { d -> PARTS.forEach { put16(d, it.sum - RAM4, partCrc(d, it.addr - RAM4, it.words * 2)) } }

    /** The same file with other learned values: only the newest record of block 4 (every copy of it) changes. The result is read back and compared before it is returned. */
    fun build(f: EepromFile, learned: ByteArray): ByteArray {
        val b4 = f.blocks[4] ?: throw EepromError("A read from the car is only a part of the EEPROM. Copy its values into a full file, then save that one.")
        require(learned.size == USED)
        val want = seal(learned); val payload = b4.payload.copyOf(); want.copyInto(payload, 6); put16(payload, 0, recordCrc(payload, 2, payload.size - 2))
        val out = f.raw.copyOf()
        for (r in b4.at) { val o = f.place(r); payload.copyInto(out, o + 12); put16(out, o + 10, recordCrc(payload, 0, payload.size)) }
        val back = open(out, f.name)
        val good = back.learned.contentEquals(want) && partsOk(back.learned).all { it } && back.blocks[4]?.ok == true && back.bad == f.bad && back.records == f.records && back.blocks.keys == f.blocks.keys &&
            f.blocks.all { (id, b) -> id == 4 || b.payload.contentEquals(back.blocks.getValue(id).payload) }
        if (!good) throw EepromError("The new file did not pass its check, so it was not saved.")
        return out
    }
    /** Checksum bytes, version words, race-start counters: never typed over. */
    fun locked(addr: Int) = addr < RAM4 || addr >= RAM4 + USED || addr in KEEP || PARTS.any { addr == it.addr || addr == it.addr + 1 || addr == it.sum || addr == it.sum + 1 }
    /** Everything learned in [from], for a file that now holds [into]: its own race-start counters stay. */
    fun transplant(from: ByteArray, into: ByteArray): ByteArray = from.copyOf().also { d -> for (a in KEEP) d[a - RAM4] = into[a - RAM4] }.let(::seal)

    // ---- the learned values ----------------------------------------------------------------------------------------
    val GROUPS = listOf(
        Group("rods", "Shift rods", "Learned positions of the four shift rods, in millimetres."),
        Group("touch", "Clutch touch points", "Where a clutch starts to bite. The control unit also corrects them by itself while driving. The number has no unit; −1 means not learned."),
        Group("fill", "Clutch filling", "How long a clutch is filled quickly before it bites, four values per clutch."),
        Group("hyd", "Hydraulics", "Learned points of the pressure regulators, probably a current in mA."),
        Group("ofs", "Pressure correction", "Two rows of 12 points that move while driving; from the factory every point is −1024. That row 1 is clutch 1 and row 2 clutch 2 is an assumption."),
        Group("stat", "Learning status", "What the control unit finished and what was interrupted. It changes only by copying from another file."),
        Group("fac", "Other adaptations", "The control unit changes them by itself. Their exact meaning is not known."),
        Group("maps", "Clutch maps", "7 × 6 values per clutch, probably a pressure in millibar: rows are load, columns are oil temperature."))
    val FIELDS: List<Field> = buildList {
        fun f(g: String, a: Int, name: String, kind: Kind = Kind.S16, lo: Number = 0, hi: Number = 0, usual: Pair<Number, Number>? = null, sure: Sure = Sure.Known, edit: Boolean = true, copy: Boolean = true, map: Triple<Int, Int, Int>? = null) =
            add(Field(g, a, name, kind, edit, copy, lo.toDouble(), hi.toDouble(), usual?.first?.toDouble(), usual?.second?.toDouble(), sure, map))
        f("rods", 0xC9C8, "Shift rods learned", Kind.RodsDone, edit = false)
        for (r in 0..3) {
            val a = 0xC998 + 12 * r; val n = "Rod ${r + 1}"
            f("rods", a, "$n, neutral", Kind.Mm, -15, 15, -1.5 to 1.5); f("rods", a + 2, "$n, end +", Kind.Mm, 0, 15, 7 to 11.5); f("rods", a + 4, "$n, synchro +", Kind.Mm, 0, 15, 1 to 4.5)
            f("rods", a + 6, "$n, end −", Kind.Mm, -15, 0, -11.5 to -7); f("rods", a + 8, "$n, synchro −", Kind.Mm, -15, 0, -4.5 to -1)
        }
        for (k in 0..1) {
            val n = "Clutch ${k + 1}"
            f("touch", 0xC892 + 2 * k, "$n, touch point", lo = -1024, hi = 1024); f("touch", 0xC896 + 2 * k, "$n, earlier reference", lo = -1024, hi = 1024, sure = Sure.Likely)
            f("touch", 0xCF28 + 4 * k, "$n, extra correction", lo = -512, hi = 512); f("touch", 0xCAC6 + 10 * k, "$n, oldest in the history", sure = Sure.Likely, edit = false)
            f("touch", 0xCC96 + 4 * k, "$n, corrections while driving", Kind.U32, edit = false, copy = false); f("touch", 0xC8BC + 32 * k, "$n, events since the change", Kind.U16, sure = Sure.Likely, edit = false, copy = false)
        }
        for (k in 0..1) listOf(200, 180, 150, 120).forEachIndexed { i, m -> f("fill", 0xC89C + 8 * k + 2 * i, "Clutch ${k + 1}, fill ${i + 1}", lo = 0, hi = m) }
        f("hyd", 0xCF2E, "Hydraulics learned", Kind.HydDone, edit = false)
        for (i in 0..5) f("hyd", 0xCF1A + 2 * i, "Point ${i + 1}", lo = 0, hi = 3000, usual = 500 to 1600, sure = Sure.Likely)
        for (i in 0..3) f("hyd", 0xCF32 + 2 * i, "Small correction ${i + 1}", lo = -500, hi = 500, sure = Sure.Unknown)
        f("hyd", 0xCF3C, "Parameter 1", lo = 0, hi = 2000, sure = Sure.Unknown); f("hyd", 0xCF3E, "Parameter 2", lo = 0, hi = 2000, sure = Sure.Unknown)
        for (i in 0..23) f("ofs", 0xC918 + 2 * i, "Row ${i / 12 + 1}, point ${i % 12 + 1}", lo = -4096, hi = 4096, usual = -1500 to -700, sure = Sure.Likely)
        for (k in 0..1) f("stat", 0xC976 + 2 * k, "Clutch ${k + 1}, status", Kind.Status, edit = false)
        listOf(0xCA1C, 0xCA20, 0xCA24, 0xCA28, 0xCA30, 0xCA34, 0xCA38, 0xCA3C).forEachIndexed { i, a -> f("fac", a, "Rod factor ${i + 1}", Kind.U16, 0, 65535, sure = Sure.Unknown) }
        for (s in 0..1) for (i in 0..7) f("fac", 0xCCA2 + 16 * s + 2 * i, "Series ${"AB"[s]}, value ${i + 1}", lo = 0, hi = 1000, sure = Sure.Unknown)
        for (k in 0..1) for (r in 0..6) for (c in 0..5) f("maps", 0xC794 + 84 * k + 12 * r + 2 * c, "Clutch ${k + 1}, row ${r + 1}, column ${c + 1}", lo = 0, hi = 12000, usual = 1400 to 5500, sure = Sure.Likely, map = Triple(k, r, c))
    }
    private val byAddr = FIELDS.associateBy { it.addr }
    fun field(addr: Int): Field = byAddr.getValue(addr)
    fun fieldAt(addr: Int): Field? = FIELDS.firstOrNull { addr >= it.addr && addr < it.addr + it.kind.size }
    fun partAt(addr: Int): Part? = PARTS.firstOrNull { addr >= it.addr && addr < it.addr + 2 * it.words }
    fun of(group: String): List<Field> = FIELDS.filter { it.group == group }

    fun value(learned: ByteArray, f: Field): Double = when (f.kind) {
        Kind.S16 -> u16(learned, f.offset).toShort().toDouble()
        Kind.Mm -> u16(learned, f.offset).toShort() / 256.0
        Kind.U32, Kind.HydDone -> u32(learned, f.offset).toDouble()
        else -> u16(learned, f.offset).toDouble()
    }
    /** The learned data with one value changed. */
    fun with(learned: ByteArray, f: Field, v: Double): ByteArray {
        val n = if (f.kind == Kind.Mm) (v * 256).roundToInt() else v.toLong().toInt()
        return learned.copyOf().also { d -> for (i in 0 until f.kind.size) d[f.offset + i] = (n shr 8 * i).toByte() }
    }
    fun same(a: ByteArray, b: ByteArray, f: Field): Boolean { for (i in f.offset until f.offset + f.kind.size) if (a[i] != b[i]) return false; return true }

    // ---- text ------------------------------------------------------------------------------------------------------
    private const val MINUS = '−'
    fun number(v: Double, decimals: Int = 0) = String.format(Locale.US, "%.${decimals}f", v).let { if (it.trimStart('-').all { c -> c == '0' || c == '.' }) it.trimStart('-') else it }.replace('-', MINUS)
    private fun statusText(v: Int) = if (v == 0) "nothing learned" else listOfNotNull(if (v and 1 != 0) "point learned" else "point not learned", if (v and 0x100 != 0) "filling learned" else "filling not learned",
        if (v and 0x8E8E != 0) "interrupted or failed (%04X)".format(v) else null).joinToString(", ")
    /** The value as text, without its unit. */
    fun show(f: Field, learned: ByteArray): String { val v = value(learned, f); return when (f.kind) {
        Kind.Mm -> number(v, 2)
        Kind.RodsDone -> if (v.toInt() == 0xA55A) "yes" else "no"
        Kind.HydDone -> if (v.toLong() and 0x20000000L != 0L) "yes" else "no"
        Kind.Status -> statusText(v.toInt())
        else -> number(v) } }
    /** Short form for a narrow column. */
    fun brief(f: Field, learned: ByteArray): String = if (f.kind != Kind.Status) show(f, learned) else value(learned, f).toInt().let { v -> if (v == 0) "nothing" else if (v and 0x101 == 0x101 && v and 0x8E8E == 0) "learned" else "partly" }
    /** The difference to another file ("+0.15"), as the shown numbers give it; "≈" when only the hidden digits differ, empty when equal or not a number. */
    fun delta(f: Field, learned: ByteArray, base: ByteArray): String {
        if (f.kind == Kind.RodsDone || f.kind == Kind.HydDone || f.kind == Kind.Status || same(learned, base, f)) return ""
        val d = if (f.kind == Kind.Mm) ((value(learned, f) * 100).roundToInt() - (value(base, f) * 100).roundToInt()) / 100.0 else value(learned, f) - value(base, f)
        return if (d == 0.0) "≈" else (if (d < 0) "" else "+") + number(d, if (f.kind == Kind.Mm) 2 else 0)
    }
    fun range(lo: Double, hi: Double) = "${trim(lo)} to ${trim(hi)}"
    private fun trim(v: Double) = if (v == Math.rint(v)) number(v) else number(v, 1)
    fun typed(f: Field, text: String): Typed {
        val s = text.trim().replace(MINUS, '-').replace(',', '.'); if (!Regex("[+-]?\\d{1,7}(\\.\\d{0,4})?").matches(s)) return Typed.Bad("Type a number.")
        val v = s.toDouble(); if (f.kind != Kind.Mm && v != Math.rint(v)) return Typed.Bad("This has to be a whole number.")
        if (v < f.lo || v > f.hi) return Typed.Bad("Allowed: ${range(f.lo, f.hi)}.")
        return Typed.Ok(v, f.unusual(v))
    }

    // ---- identification and use ------------------------------------------------------------------------------------
    private fun text(d: ByteArray, addr: Int, n: Int) = buildString { for (i in addr - IDENT until addr - IDENT + n) if (i < d.size && d[i] in 32..126) append(d[i].toInt().toChar()) }.trim()
    internal fun ident(f: EepromFile): Ident {
        val d = f.ident; val o = 0xD99A - IDENT; val bcd = { i: Int -> "%02x".format(u8(d, i)) }
        val b5 = f.blocks[5]?.payload; val b2 = f.blocks[2]?.payload
        // use counters are kept twice, the second time inverted
        fun pair(a: Int, c: Int): Long? { val p = b5 ?: return null; if (6 + c + 4 > p.size) return null; val x = u32(p, 6 + a); return x.takeIf { it xor u32(p, 6 + c) == 0xFFFFFFFFL } }
        val sec = listOf(pair(0xCC, 0xD8), pair(0xD0, 0xDC), pair(0xD4, 0xE0))
        return Ident(text(d, 0xD950, 17), text(d, 0xD962, 4), text(d, 0xD96E, 8), text(d, 0xD976, 4), text(d, 0xD9A6, 11), text(d, 0xD930, 12), "${bcd(o)}.${bcd(o + 1)}.20${bcd(o + 2)}",
            pair(0x20, 0x24), if (null in sec) null else Math.round(sec.sumOf { it!! } / 3600.0), b2?.takeIf { it.size >= 20 }?.let { u32(it, 16) })
    }
    fun taught(learned: ByteArray) = Taught(u16(learned, 0xC9C8 - RAM4) == 0xA55A, u32(learned, 0xCF2E - RAM4) and 0x20000000L != 0L, u16(learned, 0xC976 - RAM4) and u16(learned, 0xC978 - RAM4) and 0x101 == 0x101)
}
