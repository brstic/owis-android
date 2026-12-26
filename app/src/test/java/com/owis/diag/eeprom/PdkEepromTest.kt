package com.owis.diag.eeprom

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/** Reading, checking and changing gearbox EEPROM files. With PDK_DUMPS=<folder> also on your own dumps. */
class PdkEepromTest {
    private val fake = FakeEeprom()
    private fun value(f: EepromFile, addr: Int) = PdkEeprom.value(f.learned, PdkEeprom.field(addr))

    @Test fun readsTheNewestRecords() {
        for (raw in listOf(fake.flat, fake.dump128)) {
            val f = FakeEeprom.open(raw)
            assertEquals(109.0, value(f, 0xC892), 0.0); assertEquals(-182.0, value(f, 0xC894), 0.0); assertEquals(9.0625, value(f, 0xC99A), 0.0)
            assertEquals(7, f.records); assertEquals(1, f.bad); assertEquals(setOf(2, 4, 5, 6, 8, 10, 12), f.blocks.keys); assertEquals(2, f.blocks.getValue(4).at.size)
            assertTrue(f.blocks.filterKeys { it != 10 }.all { it.value.ok }); assertTrue(PdkEeprom.partsOk(f.learned).all { it }); assertFalse(f.fromCar)
            assertEquals(Taught(rods = true, hydraulics = true, clutches = true), PdkEeprom.taught(f.learned))
            with(f.info) { assertEquals("WP0ZZZ97ZAL000000", vin); assertEquals("G070", sw); assertEquals("RW01", market); assertEquals("12.03.2011", programmed); assertEquals(123_456L, km); assertEquals(6L, hours); assertEquals(777L, writes) }
        }
    }
    @Test fun findsTheEepromBehindAFlashAndInAZip() {
        val both = ByteArray(0x180000) { 0xFF.toByte() }; fake.flat.copyInto(both, 0x178000); val f = FakeEeprom.open(both); assertEquals(109.0, value(f, 0xC892), 0.0)
        val out = PdkEeprom.build(f, PdkEeprom.with(f.learned, PdkEeprom.field(0xC892), 37.0)); assertArrayEquals(both.copyOf(0x178000), out.copyOf(0x178000)); assertEquals(37.0, value(FakeEeprom.open(out), 0xC892), 0.0)
        val zip = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for ((n, d) in listOf("a/readme.txt" to ByteArray(5000), "a/x_EEprom.bin" to fake.dump128, "a/__MACOSX/._x_EEprom.bin" to fake.flat, "b.bin" to FakeEeprom(touch = 5).flat)) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } } }.toByteArray()
        assertEquals(listOf("x_EEprom.bin", "b.bin"), PdkEeprom.openAny(zip, "all.zip").map { it.name })
        assertThrows(EepromError::class.java) { PdkEeprom.openAny(zip.copyOf(60), "cut.zip") }
    }
    @Test fun refusesOtherFiles() {
        for (n in listOf(0, 3, 100, 0x8000, 0x20000, PdkEeprom.CAR_READ, 300_000)) for (fill in listOf(0, 0xFF, 0x46)) assertThrows("size $n fill $fill", EepromError::class.java) { PdkEeprom.openAny(ByteArray(n) { fill.toByte() }, "x") }
        assertThrows(EepromError::class.java) { PdkEeprom.open(ByteArray(PdkEeprom.MAX_FILE + 1), "x") }
        val r = java.util.Random(1); repeat(200) { val d = fake.flat.copyOf(); repeat(400) { d[r.nextInt(d.size)] = r.nextInt().toByte() }; try { val f = FakeEeprom.open(d); f.info; PdkEeprom.build(f, f.learned) } catch (_: EepromError) { } }   // damaged files: an answer or a clear refusal, never a crash
    }
    @Test fun aReadFromTheCar() {
        val f = FakeEeprom.open(fake.carRead); assertTrue(f.fromCar); assertEquals("WP0ZZZ97ZAL000000", f.info.vin); assertNull(f.info.km); assertEquals(109.0, value(f, 0xC892), 0.0)
        assertThrows(EepromError::class.java) { PdkEeprom.build(f, f.learned) }
    }
    @Test fun savingChangesOnlyTheLearnedRecord() {
        for (raw in listOf(fake.flat, fake.dump128)) {
            val f = FakeEeprom.open(raw); assertArrayEquals(raw, PdkEeprom.build(f, f.learned))
            val out = PdkEeprom.build(f, PdkEeprom.with(f.learned, PdkEeprom.field(0xC892), -315.0)); val b = FakeEeprom.open(out)
            assertEquals(-315.0, value(b, 0xC892), 0.0); assertTrue(PdkEeprom.partsOk(b.learned).all { it }); assertTrue(b.blocks.getValue(4).ok); assertEquals(2, b.blocks.getValue(4).at.size)
            assertEquals("two copies of value, part sum, block sum and record sum", 16, out.indices.count { out[it] != raw[it] })
        }
    }
    @Test fun everyValueWritesAndReadsBack() {
        val f = FakeEeprom.open(fake.flat)
        assertEquals(PdkEeprom.FIELDS.size, PdkEeprom.FIELDS.map { it.addr }.toSet().size); assertEquals(84, PdkEeprom.of("maps").size)
        for (x in PdkEeprom.FIELDS) {
            for (i in 0 until x.kind.size) assertFalse(x.name, PdkEeprom.locked(x.addr + i)); assertTrue(x.name, PdkEeprom.partAt(x.addr) != null); assertTrue(PdkEeprom.show(x, f.learned).isNotEmpty())
            if (x.editable) for (v in listOf(x.lo, x.hi, Math.rint((x.lo + x.hi) / 2))) { val d = PdkEeprom.with(f.learned, x, v); assertTrue(x.name, abs(PdkEeprom.value(d, x) - v) <= if (x.kind == Kind.Mm) 1 / 512.0 else 0.0)
                assertTrue(d.indices.all { d[it] == f.learned[it] || it in x.offset until x.offset + x.kind.size }); assertTrue(PdkEeprom.typed(x, PdkEeprom.show(x, d)) is Typed.Ok) }
        }
        for (a in listOf(0xC790, 0xC791, 0xC88E, 0xCC24, 0xCC27, 0xCF9F, 0xCFA0)) assertTrue("%X".format(a), PdkEeprom.locked(a)); assertFalse(PdkEeprom.locked(0xCC28))
    }
    @Test fun typing() {
        val mm = PdkEeprom.field(0xC99A); val t = PdkEeprom.field(0xC892)
        assertEquals(Typed.Ok(9.21, false), PdkEeprom.typed(mm, " 9,21 ")); assertEquals(Typed.Ok(-315.0, false), PdkEeprom.typed(t, "−315")); assertEquals(Typed.Ok(5.0, true), PdkEeprom.typed(mm, "5"))
        for (s in listOf("", "-", "abc", "1.5", "2000", "1e3", "NaN")) assertTrue(s, PdkEeprom.typed(t, s) is Typed.Bad)
        val a = PdkEeprom.with(fake.learned(), t, 37.0); assertEquals("−72", PdkEeprom.delta(t, a, fake.learned())); assertEquals("+72", PdkEeprom.delta(t, fake.learned(), a)); assertEquals("", PdkEeprom.delta(t, a, a))
        assertEquals("≈", PdkEeprom.delta(mm, PdkEeprom.with(fake.learned(), mm, 9.0625), PdkEeprom.with(fake.learned(), mm, 9.0586)))
        assertEquals("0.00", PdkEeprom.number(-0.001, 2)); assertEquals("−0.50", PdkEeprom.number(-0.5, 2)); assertEquals("0 to 11.5", PdkEeprom.range(0.0, 11.5))
    }

    // ---- the open files --------------------------------------------------------------------------------------------
    private fun doc(id: Long, slot: Int, f: EepromFile) = Doc(id, slot, "file $id", f, f.learned)
    private val three get() = EepromBook().add(doc(1, 0, FakeEeprom.open(fake.carRead))).add(doc(2, 1, FakeEeprom.open(FakeEeprom(touch = 50).flat))).add(doc(3, 2, FakeEeprom.open(FakeEeprom(sw = "G088", touch = -1).dump128)))
    private val touch = PdkEeprom.field(0xC892)

    @Test fun comparing() {
        val b = three; assertEquals(1L, b.ref!!.id); assertTrue(b.differs(b.docs[1], touch)); assertFalse(b.differs(b.docs[0], touch)); assertEquals(1, b.differences(b.docs[1], PdkEeprom.FIELDS)); assertTrue(b.anyDiffers(touch))
        assertEquals(2L, b.compareWith(2).ref!!.id); assertEquals(1, b.toggle(1).toggle(2).toggle(3).shown.size); assertEquals(2L, b.close(1).refId); assertEquals(0, b.close(1).freeSlot()); assertEquals('C', b.docs[2].letter)
        val csv = b.csv().trim().lines(); assertEquals(PdkEeprom.FIELDS.size + 1, csv.size); assertTrue(csv.all { it.split("\",\"").size == 6 }); assertTrue(csv.any { it.contains("\"Clutch 1, touch point\",\"D000C892\",\"109\",\"50\",\"-1\"") })
    }
    @Test fun changingUndoingAndCopying() {
        val a = three; assertEquals(a, a.set(1, touch, 5.0)); assertNull(a.work)                                      // a read from the car is never changed
        val b = a.set(2, touch, 7.0).set(2, PdkEeprom.field(0xC894), -5.0); assertEquals(2, b.docs[1].changes.size); assertEquals(2L, b.work!!.id); assertTrue(b.docs[1].unsaved); assertFalse(b.markSaved(2, b.docs[1].cur).docs[1].unsaved)
        assertEquals(1, b.undone().docs[1].changes.size); assertFalse(b.undone().undone().docs[1].changed); assertEquals(2, b.undone().undone().redone().redone().docs[1].changes.size); assertTrue(b.undone().set(2, touch, 9.0).redo.isEmpty())
        assertTrue(b === b.set(2, touch, 7.0)); assertEquals(1, b.restore(2, listOf(touch), "x").docs[1].changes.size); assertFalse(b.discard(2).docs[1].changed); assertEquals(2, b.discard(2).undone().docs[1].changes.size)
        val c = a.copyFields(1, 2, PdkEeprom.of("touch"), "x"); assertEquals("109", c.docs[1].show(touch)); assertEquals("not copied: this unit's own count", a.docs[1].show(PdkEeprom.field(0xCC96)), c.docs[1].show(PdkEeprom.field(0xCC96)))
        assertTrue(b.close(2).undo.isEmpty()); assertTrue(a.setByte(2, 0xC790, 1) === a); assertEquals(1, a.setByte(2, 0xC892, 0x55).docs[1].changedBytes)
    }
    @Test fun copyingEverythingKeepsTheRaceStarts() {
        val other = FakeEeprom.open(fake.flat); val mine = other.learned.copyOf().also { it[0xCC24 - PdkEeprom.RAM4] = 99 }
        val d = PdkEeprom.transplant(FakeEeprom(touch = 5).learned(), mine); assertEquals(99, d[0xCC24 - PdkEeprom.RAM4].toInt()); assertEquals(5.0, PdkEeprom.value(d, touch), 0.0); assertTrue(PdkEeprom.partsOk(d).all { it })
        val b = three.copyAll(1, 2); assertEquals("109", b.docs[1].show(touch)); assertEquals("WP0ZZZ97ZAL000000", FakeEeprom.open(PdkEeprom.build(b.docs[1].file, b.docs[1].cur)).info.vin)
    }
    @Test fun names() {
        assertEquals("Car, 26 Dec 2026, 17:47", EepromBook.labelFor("PDK_learned_20261226_174701_eeprom_ram.bin")); assertEquals("Backup, 1 Feb 2027, 08:05", EepromBook.labelFor("PDK_donor_20270201_080500_EEprom.bin")); assertEquals("my old unit", EepromBook.labelFor("my_old_unit.bin"))
    }

    /** Your own dumps: PDK_DUMPS=<folder> ./gradlew testReleaseUnitTest. Writes what it read next to them if PDK_DUMPS_OUT is set. */
    @Test fun ownDumps() {
        val dir = System.getenv("PDK_DUMPS")?.let(::File); assumeTrue("PDK_DUMPS not set", dir?.isDirectory == true); var n = 0; val out = StringBuilder()
        for (file in dir!!.listFiles()!!.filter { it.isFile }.sorted()) {
            val f = try { PdkEeprom.openAny(file.readBytes(), file.name).first() } catch (_: EepromError) { continue }; n++
            if (!f.fromCar) { assertEquals(file.name, 0, f.bad); assertTrue(file.name, PdkEeprom.partsOk(f.learned).all { it } && f.blocks.values.all { it.ok }); assertArrayEquals(file.name, f.raw, PdkEeprom.build(f, f.learned))
                System.getenv("PDK_DUMPS_OUT")?.let { File(it, file.name + ".edited").writeBytes(PdkEeprom.build(f, PdkEeprom.with(PdkEeprom.with(f.learned, touch, 37.0), PdkEeprom.field(0xC99A), 9.21))) } }
            out.append(file.name).append(' ').append(f.info.run { listOf(vin, sw, market, part, programmed, km, hours, writes) }).append(' ').append(f.records).append('\n'); PdkEeprom.FIELDS.forEach { out.append("%X %s\n".format(it.addr, PdkEeprom.value(f.learned, it).toString())) }
        }
        assertTrue("no EEPROM in $dir", n > 0); System.getenv("PDK_DUMPS_OUT")?.let { File(it, "values.txt").writeText(out.toString()) }
    }
}
