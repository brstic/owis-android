package com.owis.diag.eeprom

import com.owis.diag.eeprom.PdkEeprom.put16
import com.owis.diag.eeprom.PdkEeprom.recordCrc

/** An EEPROM laid out like the control unit's, with made-up contents: no real dump belongs in this repository. */
class FakeEeprom(private val vin: String = "WP0ZZZ97ZAL000000", private val sw: String = "G070", val touch: Int = 109, private val km: Long = 123_456) {
    val flat = ByteArray(0x8000) { 0xFF.toByte() }
    private val page = intArrayOf(0, 0)

    private fun put32(d: ByteArray, o: Int, v: Long) { put16(d, o, v.toInt()); put16(d, o + 2, (v shr 16).toInt()) }
    /** Appends a record; [goodSum] = false damages it. */
    fun record(sector: Int, id: Int, seq: Long, payload: ByteArray, goodSum: Boolean = true) {
        val pages = (12 + payload.size + 3 + 0x7F) / 0x80; val r = sector * 0x4000 + 0x2100 + page[sector] * 0x80; page[sector] += pages
        flat[r] = 0x46; flat[r + 1] = id.toByte(); put16(flat, r + 2, pages); put32(flat, r + 4, seq); put16(flat, r + 8, payload.size); payload.copyInto(flat, r + 12)
        put16(flat, r + 10, recordCrc(payload, 0, payload.size) xor if (goodSum) 0 else 1); val last = r + (pages - 1) * 0x80; flat[last + 0x7D] = (id xor 255).toByte(); put16(flat, last + 0x7E, pages)
    }
    fun block(size: Int, fill: (ByteArray) -> Unit = {}) = ByteArray(size).also { fill(it); put16(it, 0, recordCrc(it, 2, size - 2)) }
    fun learned(touch: Int = this.touch): ByteArray {
        val b = ByteArray(PdkEeprom.USED) { (it * 7).toByte() }; PdkEeprom.PARTS.forEach { put16(b, it.addr - PdkEeprom.RAM4, it.version) }
        fun set(a: Int, v: Int) = put16(b, a - PdkEeprom.RAM4, v)
        set(0xC892, touch); set(0xC894, -182); set(0xC9C8, 0xA55A); set(0xC99A, 0x0910); set(0xCF2E, 0); set(0xCF30, 0x2000); set(0xC976, 0x101); set(0xC978, 0x101); for (i in 0..5) set(0xCF1A + 2 * i, 1000 + i)
        for (f in PdkEeprom.of("maps")) set(f.addr, 2048); put32(b, 0xCC24 - PdkEeprom.RAM4, 0x00070003); return PdkEeprom.seal(b)
    }
    fun block4(l: ByteArray) = block(6 + 0xA00) { l.copyInto(it, 6) }
    init {
        val id = block(2 + 0xC8) { d -> val t = { a: Int, s: String -> s.toByteArray().copyInto(d, 2 + a - 0xD91C) }; t(0xD950, vin); t(0xD962, sw); t(0xD976, "RW01"); t(0xD9A6, "97000000000"); byteArrayOf(0x12, 0x03, 0x11).copyInto(d, 2 + 0xD99A - 0xD91C) }
        val use = block(0x188) { d -> put32(d, 6 + 0x20, km); put32(d, 6 + 0x24, km xor 0xFFFFFFFFL); for (i in 0..2) { put32(d, 6 + 0xCC + 4 * i, 3600L * (i + 1)); put32(d, 6 + 0xD8 + 4 * i, (3600L * (i + 1)) xor 0xFFFFFFFFL) } }
        record(0, 8, 1, id); record(0, 4, 2, block4(learned(1))); record(0, 5, 3, use); record(0, 9, 4, block(40), goodSum = false)
        val l = block4(learned()); record(1, 4, 7, l); record(1, 4, 7, l)                      // the newest record, stored twice with the same number
        record(1, 2, 8, block(40) { put32(it, 16, 777) })
        // an image slot with the fault memory in it
        val b = 0x4000 + 0x200; val image = ByteArray(0x7AA); block(0x608).copyInto(image, 0x18C); block(0x10).copyInto(image, 0x79A)
        put32(flat, b, 9); image.copyInto(flat, b + 4); put16(flat, b + 0xF78, image.size); put16(flat, b + 0xF7A, recordCrc(image, 0, image.size)); put32(flat, b + 0xF7C, 9L xor 0xFFFFFFFFL)
    }
    /** The same EEPROM as the 128 KB dump of a bench tool: the two sectors 64 KB apart. */
    val dump128 get() = ByteArray(0x20000) { 0xFF.toByte() }.also { flat.copyInto(it, 0, 0, 0x4000); flat.copyInto(it, 0x10000, 0x4000, 0x8000) }
    val carRead get() = learned() + ByteArray(0xA00 - PdkEeprom.USED) + open(flat).ident.copyOf(0xA4)
    companion object { fun open(d: ByteArray) = PdkEeprom.open(d, "fake.bin") }
}
