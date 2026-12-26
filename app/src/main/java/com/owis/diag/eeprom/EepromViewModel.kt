package com.owis.diag.eeprom

import android.app.Application
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.owis.diag.Native
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class EepromTab(val title: String) { Files("Files"), Values("Values"), Charts("Charts"), Maps("Maps"), Faults("Faults"), Hex("Hex"), Check("Check") }

/** What the editor's pages show; kept outside the screen so turning the phone or leaving the page loses nothing. */
class EepromView {
    var tab by mutableStateOf(EepromTab.Files)
    var group by mutableStateOf("all")
    var onlyDiff by mutableStateOf(false)
    var query by mutableStateOf("")
    var searching by mutableStateOf(false)
    var mapDoc by mutableLongStateOf(0); var mapDiff by mutableStateOf(false)
    var faultDoc by mutableLongStateOf(0)
    var hexA by mutableLongStateOf(0); var hexB by mutableLongStateOf(0); var hexBlock by mutableIntStateOf(4)
}

/**
 * The EEPROM editor's state. The open files and unsaved changes live in the app's private storage (not in Android's
 * cloud backup, because the files hold VINs), so nothing is lost when Android closes the app.
 */
class EepromViewModel(app: Application) : AndroidViewModel(app) {
    private val _book = MutableStateFlow(EepromBook()); val book = _book.asStateFlow()
    private val _message = MutableStateFlow<String?>(null); val message = _message.asStateFlow()
    val view = EepromView()
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val dir = File(app.noBackupFilesDir, "eeprom").apply { mkdirs() }
    private val loaded = CompletableDeferred<Unit>()
    private var nextId = 1L

    init { viewModelScope.launch(io) { try { load() } finally { loaded.complete(Unit) } } }

    fun say(text: String?) { _message.value = text }
    /** Every change goes through here: new book, then the draft on disk. */
    private fun act(change: (EepromBook) -> EepromBook) { _book.update(change); viewModelScope.launch(io) { store(_book.value) } }

    fun compareWith(id: Long) = act { it.compareWith(id) }
    fun toggle(id: Long) = act { it.toggle(id) }
    fun rename(id: Long, label: String) = act { it.rename(id, label) }
    fun close(id: Long) = act { it.close(id) }
    fun undo() = act { it.undone() }
    fun redo() = act { it.redone() }
    fun set(id: Long, f: Field, v: Double) = act { it.set(id, f, v) }
    /** Exactly the value another file has, also the digits that are not shown. */
    fun take(from: Long, into: Long, f: Field) = act { it.copyFields(from, into, listOf(f), f.name) }
    fun setByte(id: Long, addr: Int, v: Int) = act { it.setByte(id, addr, v) }
    fun restore(id: Long, f: Field) = act { it.restore(id, listOf(f), f.name) }
    fun discard(id: Long) = act { it.discard(id) }
    fun copyFields(from: Long, into: Long, fields: List<Field>, what: String) {
        val a = _book.value; act { it.copyFields(from, into, fields, what) }; told(a, from, into, what)
    }
    fun copyAll(from: Long, into: Long) { val a = _book.value; act { it.copyAll(from, into) }; told(a, from, into, "Everything learned") }
    private fun told(before: EepromBook, from: Long, into: Long, what: String) {
        val b = _book.value; val d = b.doc(into) ?: return; val s = b.doc(from) ?: return; val old = before.doc(into) ?: return
        say(if (d.cur.contentEquals(old.cur)) "${d.letter} already has these values" else "$what copied from ${s.letter} into ${d.letter}")
    }

    // ---- files in --------------------------------------------------------------------------------------------------
    /** Opens files (also .zip) one after the other; [then] runs on the main thread with how many were opened. */
    fun add(files: List<Pair<String, () -> ByteArray?>>, then: (Int) -> Unit = {}) = viewModelScope.launch {
        val why = ArrayList<String>(); var n = 0
        kotlinx.coroutines.withContext(io) {
            loaded.await()
            for ((name, read) in files) try {
                val raw = read() ?: throw EepromError("The file could not be opened."); val many = PdkEeprom.openAny(raw, name)
                for (f in many) { if (add(f, if (many.size == 1 && !name.endsWith(".zip", true)) name else f.name)) n++ }
            } catch (e: EepromError) { why += if (files.size > 1) "$name: ${e.message}" else e.message ?: "" }
            catch (e: Exception) { why += "$name could not be opened." }
            if (n > 0) store(_book.value)
        }
        if (why.isNotEmpty()) say(why.first()); then(n)
    }
    fun addUris(uris: List<Uri>, then: (Int) -> Unit = {}) = add(uris.map { u -> nameOf(u) to { bytes(u) } }, then)
    fun addPaths(paths: List<String>, then: (Int) -> Unit = {}) = add(paths.map { p -> File(p).name to { File(p).takeIf { it.length() <= PdkEeprom.MAX_FILE }?.readBytes() } }, then)
    private fun add(f: EepromFile, name: String): Boolean {
        val b = _book.value
        b.docs.firstOrNull { it.file.raw.contentEquals(f.raw) }?.let { say("This file is already open as ${it.letter}"); return false }
        if (b.full) throw EepromError("Up to ${EepromBook.MAX} files can be open. Close one first.")
        val d = Doc(nextId++, b.freeSlot(), EepromBook.labelFor(name), f, f.learned, faults = faults(f)); File(dir, "${d.id}.bin").writeBytes(f.raw)
        _book.update { it.add(d) }; return true
    }
    private fun faults(f: EepromFile): List<StoredFault>? {
        val b6 = f.blocks[6]?.payload ?: return null
        return runCatching { val l = JSONObject(Native.nativePdkStoredFaults(b6, f.info.sw)).getJSONArray("faults")
            fun items(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it).let { i -> FaultItem(i.optString("name").replaceFirstChar { c -> c.uppercase() }, i.optString("value"), i.optString("unit")) } }
            (0 until l.length()).map { l.getJSONObject(it) }.map { StoredFault(it.optInt("no"), it.optInt("event"), it.optInt("type"), it.optString("code"), it.optString("text"), it.optString("hint"), items(it.optJSONArray("first")), items(it.optJSONArray("last"))) }
        }.getOrDefault(emptyList())
    }
    private fun nameOf(u: Uri) = DocumentFile.fromSingleUri(getApplication(), u)?.name ?: u.lastPathSegment?.substringAfterLast('/') ?: "file.bin"
    private fun bytes(u: Uri): ByteArray? = getApplication<Application>().contentResolver.openInputStream(u)?.use { i ->
        val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65536)
        while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); if (o.size() > PdkEeprom.MAX_FILE) throw EepromError("This file is too large for a gearbox EEPROM.") }; o.toByteArray() }
    /** Is this a gearbox EEPROM (or a .zip with one)? Used for files that are opened with OWIS from another app. */
    fun recognises(u: Uri): Boolean = runCatching { PdkEeprom.openAny(bytes(u) ?: return false, nameOf(u)).isNotEmpty() }.getOrDefault(false)

    // ---- files out -------------------------------------------------------------------------------------------------
    /** The changed EEPROM, built and checked. */
    fun build(id: Long): ByteArray? = _book.value.doc(id)?.let { d -> try { PdkEeprom.build(d.file, d.cur) } catch (e: EepromError) { say(e.message); null } }
    fun newName(d: Doc) = d.file.name.substringBeforeLast('.').removeSuffix("_edited").replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80) + "_edited.bin"
    /** Writes the changed EEPROM where the user chose, and reads it back. */
    fun saveTo(id: Long, target: Uri) = viewModelScope.launch {
        val d = _book.value.doc(id) ?: return@launch; val cr = getApplication<Application>().contentResolver
        val ok = kotlinx.coroutines.withContext(io) { runCatching { val out = build(id) ?: return@runCatching null
            cr.openOutputStream(target, "wt")!!.use { it.write(out) }; cr.openInputStream(target)!!.use { it.readBytes() }.contentEquals(out) }.getOrDefault(false) }
        if (ok == true) { act { it.markSaved(id, d.cur) }; say("Saved and read back without an error. The original is unchanged.") }
        else if (ok == false) say("The file could not be written there. Choose another place.")
    }
    /** The changed EEPROM as a file to share. */
    fun forSharing(id: Long): File? { val d = _book.value.doc(id) ?: return null; val out = build(id) ?: return null
        return shareFile(newName(d)).apply { writeBytes(out) }.also { act { it.markSaved(id, d.cur) } } }
    fun csvForSharing(): File = shareFile("PDK_EEPROM_comparison.csv").apply { writeText(_book.value.csv()) }
    private fun shareFile(name: String) = File(File(getApplication<Application>().cacheDir, "eeprom").apply { deleteRecursively(); mkdirs() }, name)

    // ---- drafts on disk --------------------------------------------------------------------------------------------
    private fun store(b: EepromBook) {
        val list = JSONArray()
        for (d in b.docs) {
            val cur = File(dir, "${d.id}.cur"); if (d.changed) write(cur, d.cur) else cur.delete()
            list.put(JSONObject().put("id", d.id).put("slot", d.slot).put("label", d.label).put("name", d.file.name).put("shown", d.shown).put("saved", d.changed && !d.unsaved))
        }
        write(File(dir, "book.json"), JSONObject().put("docs", list).put("ref", b.refId).put("work", b.workId).toString().toByteArray())
        val open = b.docs.map { it.id.toString() }.toSet(); dir.listFiles()?.forEach { f -> if (f.name.substringBefore('.').let { it.toLongOrNull() != null && it !in open }) f.delete() }
    }
    private fun write(f: File, d: ByteArray) { val a = AtomicFile(f); val s = a.startWrite(); try { s.write(d); a.finishWrite(s) } catch (e: java.io.IOException) { a.failWrite(s) } }
    private fun load() {
        val o = runCatching { JSONObject(AtomicFile(File(dir, "book.json")).readFully().decodeToString()) }.getOrNull() ?: return; val l = o.optJSONArray("docs") ?: return
        val docs = (0 until l.length()).mapNotNull { i -> runCatching {
            val j = l.getJSONObject(i); val id = j.getLong("id"); val f = PdkEeprom.open(File(dir, "$id.bin").readBytes(), j.getString("name"))
            val cur = runCatching { AtomicFile(File(dir, "$id.cur")).readFully() }.getOrNull()?.takeIf { it.size == PdkEeprom.USED && !f.fromCar } ?: f.learned
            Doc(id, j.getInt("slot").coerceIn(0, EepromBook.MAX - 1), j.getString("label"), f, cur, j.optBoolean("shown", true), if (j.optBoolean("saved")) cur else null, faults(f)) }.getOrNull() }.distinctBy { it.slot }
        nextId = (docs.maxOfOrNull { it.id } ?: 0) + 1
        _book.value = EepromBook(docs.sortedBy { it.slot }, o.optLong("ref"), o.optLong("work"))
    }
}
