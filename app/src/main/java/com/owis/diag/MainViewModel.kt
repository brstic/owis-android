package com.owis.diag

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbDevice
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.owis.diag.data.*
import com.owis.diag.usb.Op2Usb
import com.owis.diag.usb.StreamLink
import com.owis.diag.usb.UsbElmLink
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.Executors

enum class Link { None, Adapter, Replay, Demo }

/** Which kind of adapter is used (remembered). */
enum class AdapterKind { OpenPort, ElmBluetooth, ElmWifi, ElmUsb }

/** The adapter settings: kind, the Bluetooth ELM, the Wi-Fi ELM's address. */
data class AdapterPrefs(val kind: AdapterKind = AdapterKind.OpenPort, val btAddress: String = "", val btName: String = "",
                        val wifiHost: String = "192.168.0.10", val wifiPort: Int = 35000,
                        /** "vLinker" was chosen (Vgate, an ELM327-compatible on an STN chip): same link, its own name. */
                        val vlinker: Boolean = false,
                        /** The chosen Bluetooth adapter is a Bluetooth LE one (GATT, no pairing). */
                        val btLe: Boolean = false)

data class UiState(
    val noCar: Boolean = false,                        // adapter answers but sees no vehicle bus
    val noCarVolts: Double = -1.0,                     // what the ELM327 measured at the socket then (-1 = unknown)
    val findingCar: Boolean = false,                   // the VIN search is running (it can be stopped)
    val dataReady: Boolean = false,
    val keyCount: Int = 0,
    val packs: List<PackInfo> = emptyList(),
    val link: Link = Link.None,
    val connecting: Boolean = false,
    val connectError: String? = null,
    val adapterName: String = "",
    val adapter: AdapterPrefs = AdapterPrefs(),
    val busy: Boolean = false,
    val status: String = "",
    val vehicle: Vehicle? = null,
    val modules: List<ModuleRef> = emptyList(),
    /** Last full check, by module index. */
    val scan: Map<Int, UnitScan> = emptyMap(),
    val scanAt: Long = 0,
    val jobs: List<Job> = emptyList(),
    val log: List<String> = emptyList(),
    /** Output of the last function or job that ran. */
    val out: List<String> = emptyList(),
    val running: String? = null,
    val runOk: Boolean? = null,
    val live: Map<String, Float> = emptyMap(),
    val liveHistory: Map<String, List<Float>> = emptyMap(),
    val liveOn: Boolean = false,
    val liveRefused: Int = 0,              // live requests the unit turned down since Start (no values yet)
    val recording: Boolean = false,
    val reportHtml: String = "",
    val redactVin: Boolean = false,
    // the control unit that is open
    val unitIndex: Int = -1,
    val unit: UnitScan? = null,
    val unitRead: Boolean = false,
    val functions: List<Fn> = emptyList(),
    val values: Map<Int, ReadResult> = emptyMap(),   // current values read for the Info / Coding lists, by function
    val notice: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    /** Screen stack of the app; kept here so a rotation or theme change does not send the user back to Home. */
    val stack = androidx.compose.runtime.mutableStateListOf<Route>(Route.Home)

    val usb = Op2Usb(app)
    /** All native calls run here, one after the other (the engine is single-threaded). */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "owis-native") }.asCoroutineDispatcher()
    private val prefs = app.getSharedPreferences("owis", Context.MODE_PRIVATE)
    private val _ui = MutableStateFlow(UiState(adapter = loadAdapterPrefs(), redactVin = prefs.getBoolean("redact_vin", false)))
    val ui = _ui.asStateFlow()

    private val csvRows = mutableListOf<String>()
    @Volatile private var logFile: File? = null
    @Volatile private var elmLink: StreamLink? = null

    private val callbacks = NativeCallbacks(
        log = { line -> capture?.add(line); appendLog(line) },
        out = { line -> capture?.add(line); appendLog(line); _ui.update { it.copy(out = (it.out + line).takeLast(300)) } },
        live = { _, values, names ->
            if (values.isNotEmpty()) {
                val row = StringBuilder(System.currentTimeMillis().toString())
                _ui.update { st ->
                    val m = st.live.toMutableMap(); val h = st.liveHistory.toMutableMap()
                    for (i in values.indices) {
                        val name = names.getOrElse(i) { "#$i" }
                        m[name] = values[i]; h[name] = ((h[name] ?: emptyList()) + values[i]).takeLast(120)
                        row.append(',').append(values[i])
                    }
                    st.copy(live = m, liveHistory = h)
                }
                synchronized(csvRows) { csvRows.add(row.toString()) }
            }
        },
        pdk = { json -> onPdkEvent(json) },
    )

    init {
        Native.nativeRegister(usb, callbacks)
        if (_ui.value.redactVin) Native.nativeSetRedactVin(true)
        refreshData()
    }

    // ---- files ---------------------------------------------------------------------------------------------------
    /** the launch logo is shown once per app start, not again on rotation or theme change */
    var launchLogoShown = false

    private fun dataDir(): File = File(getApplication<Application>().getExternalFilesDir(null), "data").apply { mkdirs() }
    private fun keyFile(): File = File(dataDir(), "owis.keys")
    fun reportsDir(): File = File(getApplication<Application>().getExternalFilesDir(null), "reports").apply { mkdirs() }
    fun sessionFiles(): List<File> = reportsDir().listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
    private fun stamp() = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())

    fun refreshData() = viewModelScope.launch(worker) {
        val packFiles = dataDir().listFiles { f -> f.name.endsWith(".json") }?.map { it.absolutePath } ?: emptyList()
        val packsJson = Native.nativeSetup(packFiles.joinToString("\n"), if (keyFile().exists()) keyFile().absolutePath else "", reportsDir().absolutePath)
        val packs = Parse.packs(packsJson).sortedBy { it.title }
        _ui.update { it.copy(dataReady = packs.isNotEmpty(), packs = packs, keyCount = Native.nativeKeyCount()) }
    }

    private val earlyLog = mutableListOf<String>()        // lines before the session file exists (adapter bring-up)
    private fun appendLog(line: String) {
        val f = logFile
        if (f != null) runCatching { synchronized(f) { f.appendText(line + "\n") } } else synchronized(earlyLog) { earlyLog += line; if (earlyLog.size > 200) earlyLog.removeAt(0) }
        _ui.update { val refused = it.liveOn && it.live.isEmpty() && (line.startsWith("[REFUSED]") || line.startsWith("[NO ANSWER]") || line.contains("no answer"))
            it.copy(log = (it.log + line).takeLast(500), liveRefused = it.liveRefused + if (refused) 1 else 0) }
    }
    fun notice(msg: String) = _ui.update { it.copy(notice = msg) }
    fun clearNotice() = _ui.update { it.copy(notice = null) }

    // ---- adapter -------------------------------------------------------------------------------------------------
    private fun loadAdapterPrefs() = AdapterPrefs(
        kind = runCatching { AdapterKind.valueOf(prefs.getString("adapter_kind", "OpenPort")!!) }.getOrDefault(AdapterKind.OpenPort),
        btAddress = prefs.getString("elm_bt_addr", "") ?: "", btName = prefs.getString("elm_bt_name", "") ?: "",
        wifiHost = prefs.getString("elm_wifi_host", "192.168.0.10") ?: "192.168.0.10", wifiPort = prefs.getInt("elm_wifi_port", 35000),
        vlinker = prefs.getBoolean("elm_vlinker", false), btLe = prefs.getBoolean("elm_bt_le", false))
    fun setAdapter(a: AdapterPrefs) {
        prefs.edit().putString("adapter_kind", a.kind.name).putString("elm_bt_addr", a.btAddress).putString("elm_bt_name", a.btName)
            .putString("elm_wifi_host", a.wifiHost).putInt("elm_wifi_port", a.wifiPort).putBoolean("elm_vlinker", a.vlinker)
            .putBoolean("elm_bt_le", a.btLe).apply()
        _ui.update { it.copy(adapter = a) }
    }
    fun connectFailed(msg: String) = _ui.update { it.copy(connectError = msg) }
    fun clearConnectError() = _ui.update { it.copy(connectError = null) }

    /** Tactrix OpenPort 2.0 over USB. */
    fun connect(device: UsbDevice) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, connecting = true, connectError = null, status = "Connecting…") }
        viewModelScope.launch(worker) {
            runCatching {
                when {
                    !usb.open(device) -> connectFailed("The phone could not open the adapter. Unplug it, plug it back in and try again.")
                    !Native.nativeConnect() -> { usb.close(); connectFailed("The OpenPort 2.0 did not answer. Unplug it, plug it back in and try again.") }
                    else -> afterConnect("OpenPort 2.0 · USB", "openport")
                }
            }.onFailure { e -> appendLog("[app] ${e.message}"); connectFailed("Could not connect: ${e.message ?: "unknown error"}") }
            _ui.update { it.copy(busy = false, connecting = false) }
        }
    }

    /** ELM327 / vLinker over [link] (USB-serial, Bluetooth, Bluetooth LE or Wi-Fi). Opening blocks, so it runs on the worker. */
    fun connectElm(link: StreamLink) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, connecting = true, connectError = null, status = "Connecting…") }
        viewModelScope.launch(worker) {
            runCatching {
                var ver: String
                while (true) {                                   // a USB adapter may need another baud rate
                    val err = link.open()
                    if (err != null) { connectFailed(err); return@runCatching }
                    Native.nativeSetLink(link)
                    (link as? UsbElmLink)?.let { appendLog("[ELM] trying ${it.setting}") }
                    ver = Native.nativeConnectElm()
                    if (ver.isNotEmpty() || !link.retryNext()) break
                    Native.nativeSetLink(null)
                }
                if (ver.isEmpty()) {
                    link.close(); Native.nativeSetLink(null)
                    (link as? UsbElmLink)?.rawProbe { appendLog(it) }
                    connectFailed("The adapter is connected but did not answer. Unplug it from the car, plug it back in and try again.")
                } else {
                    elmLink = link
                    link.onLost = { if (elmLink === link) { disconnect(); notice("Adapter connection lost") } }
                    val nm = if (_ui.value.adapter.vlinker || link.label.startsWith("vLinker")) "vLinker" else ver
                    afterConnect(nm + " · " + link.label.substringAfterLast(" · "), "elm327")
                }
            }.onFailure { appendLog("[app] ${it.message}"); connectFailed(it.message ?: "Could not connect") }
            _ui.update { it.copy(busy = false, connecting = false) }
        }
    }

    /** Runs on the worker: session files, then find the car from its VIN. */
    private fun afterConnect(name: String, kind: String) {
        startSession(kind)
        _ui.update { it.copy(link = Link.Adapter, adapterName = name, status = "Reading the VIN…", scan = emptyMap(), scanAt = 0) }
        detectCar()
    }

    /** Runs on the worker: read the VIN and load the car's data. */
    private fun detectCar() {
        _ui.update { it.copy(status = "Reading the VIN…", noCar = false, findingCar = true) }
        val v = try { Parse.vehicle(Native.nativeDetect()) } finally { _ui.update { it.copy(findingCar = false) } }
        if (v == null && Native.nativeStopped()) _ui.update { it.copy(status = "Stopped — choose your vehicle, or read the car again") }
        else if (v != null) { _ui.update { it.copy(vehicle = v, status = v.title, noCar = false) }; loadVehicle() }
        else if (Native.nativeNoBus()) _ui.update { it.copy(noCar = true, noCarVolts = Native.nativeVolts(), status = "No answer from the car") }
        else _ui.update { it.copy(noCar = false, status = "Connected — choose your vehicle") }
    }

    /** The adapter is connected but no car was found (e.g. it was not plugged in yet): try again. */
    fun readCarAgain() {
        if (_ui.value.busy || _ui.value.link == Link.None) return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch(worker) { runCatching { detectCar() }.onFailure { appendLog("[app] ${it.message}") }; _ui.update { it.copy(busy = false) } }
    }

    private fun startSession(kind: String) {
        val ts = stamp()
        val early = synchronized(earlyLog) { earlyLog.joinToString("") { it + "\n" }.also { earlyLog.clear() } }
        logFile = File(reportsDir(), "OWIS_log_$ts.txt").also { runCatching { it.writeText("OWIS session $ts ($kind)\n" + early) } }
        val rec = Native.nativeStartRecord(File(reportsDir(), "OWIS_trace_$ts.ptrace").absolutePath)
        _ui.update { it.copy(recording = rec) }
    }

    private fun loadVehicle() {
        val mods = Parse.modules(Native.nativeModules())
        val jobs = Parse.jobs(Native.nativeJobs())
        _ui.update { it.copy(modules = mods, jobs = jobs) }
        refreshPdk()
    }

    /** Choose the vehicle line by hand (no VIN, or for browsing without a car). */
    fun pickVehicle(p: PackInfo) = io("Loading ${p.title}…") {
        if (Native.nativeLoadPack(p.path)) {
            _ui.update { it.copy(vehicle = Vehicle(Native.nativeVin(), p.id, p.title), scan = emptyMap(), scanAt = 0, status = p.title) }
            loadVehicle()
        } else notice("Could not load ${p.title}")
    }

    /** Demo mode: the simulated car of the engine tests (a Panamera 970) answers; nothing is sent anywhere. */
    fun useDemo() {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, connecting = true, connectError = null, status = "Starting demo mode…") }
        viewModelScope.launch(worker) {
            Native.nativeUseSimulator()
            _ui.update { it.copy(link = Link.Demo, adapterName = "Demo car", scan = emptyMap(), scanAt = 0) }
            val v = Parse.vehicle(Native.nativeDetect())
            if (v != null) { _ui.update { it.copy(vehicle = v, status = "Demo mode") }; loadVehicle() }
            else _ui.update { it.copy(status = "Demo mode — import the Panamera 970 (G1) data to use it") }
            _ui.update { it.copy(busy = false, connecting = false) }
        }
    }

    fun disconnect() {
        Native.nativeStop()
        viewModelScope.launch(worker) {
            Native.nativeDisconnect(); usb.close(); logFile = null; refreshPdk(keep = true)
            elmLink?.close(); elmLink = null; Native.nativeSetLink(null)
            _ui.update { it.copy(link = Link.None, recording = false, liveOn = false, status = "", adapterName = "", noCar = false) }
        }
    }

    fun replay(file: File) = io("Loading the recording…") {
        val r = Native.nativeReplay(file.absolutePath)
        if (r.isEmpty()) { notice("That file is not an OWIS recording"); return@io }
        val v = Parse.vehicle(r)
        _ui.update { it.copy(link = Link.Replay, adapterName = "Recording", status = "Playing back ${file.name}",
            vehicle = v ?: it.vehicle, scan = emptyMap(), scanAt = 0) }
        if (v != null) loadVehicle()
    }

    // ---- whole-car check -----------------------------------------------------------------------------------------
    fun check() = io("Checking every control unit…") {
        val res = Parse.scan(Native.nativeScan())
        _ui.update { it.copy(scan = res.filter { u -> u.mod >= 0 }.associateBy { u -> u.mod }, scanAt = System.currentTimeMillis(),
            reportHtml = Native.nativeReportHtml(), status = "${res.size} control units answered") }
    }
    fun clearAll() = io("Clearing all fault memories…") {
        Native.nativeClearAll()
        val res = Parse.scan(Native.nativeScan())
        _ui.update { it.copy(scan = res.filter { u -> u.mod >= 0 }.associateBy { u -> u.mod }, scanAt = System.currentTimeMillis(),
            reportHtml = Native.nativeReportHtml()) }
    }

    // ---- one control unit ----------------------------------------------------------------------------------------
    fun openUnit(i: Int) {
        _ui.update { it.copy(unitIndex = i, unit = it.scan[i], unitRead = it.scan.containsKey(i), functions = emptyList(), values = emptyMap(), out = emptyList(),
            running = null, runOk = null, live = emptyMap(), liveHistory = emptyMap()) }
        viewModelScope.launch(worker) { _ui.update { it.copy(functions = Parse.functions(Native.nativeFunctions(i, ""))) } }
    }
    fun readUnit() { val i = _ui.value.unitIndex; if (i < 0) return
        io("Reading…") {
            val u = Parse.unitOne(Native.nativeUnit(i))
            _ui.update { st -> st.copy(unit = u, unitRead = true, scan = if (u != null && u.present) st.scan + (i to u) else st.scan) }
        }
    }
    fun clearUnit() { val i = _ui.value.unitIndex; if (i < 0) return
        io("Clearing…") {
            val ok = Native.nativeClearUnit(i)
            val u = Parse.unitOne(Native.nativeUnit(i))
            _ui.update { st -> st.copy(unit = u, unitRead = true, scan = if (u != null && u.present) st.scan + (i to u) else st.scan,
                notice = if (ok) "Fault memory cleared" else "Could not clear the fault memory") }
        }
    }
    /** What a function asks for (on the worker); [then] gets the inputs on the main thread. */
    fun loadInputs(entry: Int, then: (List<InputDef>) -> Unit) { val i = _ui.value.unitIndex
        viewModelScope.launch(worker) { val ins = Parse.inputs(Native.nativeInputs(i, entry))
            viewModelScope.launch { then(ins) } }
    }
    /** reread: a read function to refresh afterwards (the value a write just changed). */
    fun runFunction(entry: Int, name: String, nums: DoubleArray? = null, texts: Array<String>? = null, reread: Int = -1) { val i = _ui.value.unitIndex
        _ui.update { it.copy(out = emptyList(), running = name, runOk = null) }
        io("Running $name…") {
            val ok = Native.nativeRun(i, entry, nums, texts); _ui.update { it.copy(runOk = ok) }
            if (reread >= 0) { val r = Parse.reads(Native.nativeReadValues(i, intArrayOf(reread))); _ui.update { st -> st.copy(values = st.values + r.associateBy { it.index }) } }
        }
    }
    /** Read these functions once and keep what they said for the lists. */
    fun readValues(entries: List<Int>) { val i = _ui.value.unitIndex; if (i < 0 || entries.isEmpty()) return
        io("Reading values…") {
            val r = Parse.reads(Native.nativeReadValues(i, entries.toIntArray()))
            _ui.update { st -> st.copy(values = st.values + r.associateBy { it.index } +
                entries.filter { e -> r.none { it.index == e } }.associateWith { ReadResult(it, false, emptyList()) }) }
        }
    }
    /** Watch read functions until stop(); every numeric value goes to the tiles and the CSV. */
    fun startLive(entries: IntArray) { val i = _ui.value.unitIndex
        synchronized(csvRows) { csvRows.clear() }
        _ui.update { it.copy(live = emptyMap(), liveHistory = emptyMap(), liveOn = true, liveRefused = 0) }
        io("Live data…") { Native.nativeLive(i, entries, 0); _ui.update { it.copy(liveOn = false) } }
    }
    fun stop() = Native.nativeStop()

    fun exportLiveCsv(): File? {
        val rows = synchronized(csvRows) { csvRows.toList() }
        if (rows.isEmpty()) return null
        val names = _ui.value.liveHistory.keys.toList()
        val f = File(reportsDir(), "OWIS_live_${stamp()}.csv")
        f.bufferedWriter().use { w ->
            w.write("time_ms," + names.joinToString(",") { n -> "\"" + n.replace("\u001F", " (").let { x -> if (x != n) "$x)" else x }.replace("\"", "'") + "\"" }); w.newLine()
            rows.forEach { w.write(it); w.newLine() }
        }
        return f
    }

    // ---- PDK 3000 specialist functions -----------------------------------------------------------------------------
    private val _pdk = MutableStateFlow(PdkState())
    val pdk = _pdk.asStateFlow()
    /** Live samples the AI asked for (filled on the worker while its call runs). */
    @Volatile var pdkSamples: org.json.JSONArray? = null
    fun pdkDir(): File = File(getApplication<Application>().getExternalFilesDir(null), "pdk").apply { mkdirs() }
    /** On the worker: does the loaded car have a PDK known in detail? Results of another car are dropped. */
    private fun refreshPdk(keep: Boolean = false) {
        val o = runCatching { org.json.JSONObject(Native.nativePdkInfo()) }.getOrNull() ?: return
        _pdk.value = if (keep) _pdk.value.copy(key = o.optBoolean("key"), elm = o.optBoolean("elm"), demo = o.optBoolean("demo"), job = null, live = null) else PdkState(module = o.optInt("module", -1), platform = o.optInt("platform", -1), key = o.optBoolean("key"), elm = o.optBoolean("elm"), demo = o.optBoolean("demo"),
            ignitionOff = _pdk.value.ignitionOff)
    }
    private fun onPdkEvent(json: String) {
        val o = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return
        o.optJSONObject("live")?.let { l ->
            val s = PdkParse.live(l); pdkSamples?.put(l)
            _pdk.update { st -> st.copy(live = s, history = (0 until 4).map { r -> ((st.history.getOrNull(r) ?: emptyList()) + (s.pos.getOrElse(r) { 0.0 }).toFloat()).takeLast(150) }) }
            return
        }
        o.optJSONObject("clutch")?.let { pdkSamples?.put(it); return }
        if (o.has("progress")) _pdk.update { it.copy(progress = (o.optDouble("progress") / 100).toFloat(), progressText = o.optString("what")) }
        if (o.has("teach")) _pdk.update { it.copy(progressText = "${o.optString("teach")}: ${o.optString("status")}, ${o.optInt("seconds")} s" +
            o.optString("values").let { v -> if (v.isBlank()) "" else "\n$v" }) }
    }
    /** One specialist job on the worker; the screen follows it. The AI runs its jobs through here too. */
    fun pdkRun(cmd: String, arg: String = ""): org.json.JSONObject {
        _pdk.update { it.copy(job = cmd, progress = null, progressText = "", error = null, result = null, live = if (cmd == "live") null else it.live,
            history = if (cmd == "live") emptyList() else it.history, ranges = if (cmd == "live") emptyList() else it.ranges, teach = if (cmd == "teach") null else it.teach) }
        val o = try { org.json.JSONObject(Native.nativePdk(cmd, arg, pdkDir().absolutePath)) }
            catch (e: Exception) { org.json.JSONObject().put("ok", false).put("error", e.message ?: "failed") }
        val ok = o.optBoolean("ok"); val learned = PdkParse.learned(o) ?: PdkParse.learned(o.optJSONObject("learned"))
        _pdk.update { st -> st.copy(job = null, progress = null, progressText = "", error = if (ok) null else o.optString("error"),
            faults = when { !ok -> st.faults; cmd == "diagnose" -> PdkParse.faults(o); cmd == "clear" -> emptyList(); else -> st.faults },
            ident = if (ok && cmd == "diagnose") o.optString("ident") else st.ident, learned = learned ?: st.learned,
            ranges = if (ok && cmd == "live") PdkParse.ranges(o) else st.ranges, teach = if (cmd == "teach") PdkParse.teach(o) else st.teach,
            ignitionOff = o.optBoolean("ignition_off") || (st.ignitionOff && !ok), files = PdkParse.files(o).ifEmpty { st.files },
            result = if (!ok) null else when (cmd) {
                "clear" -> "Fault memory cleared"
                "live" -> "${o.optInt("samples")} samples recorded" + if (o.optInt("sensor_faults") > 0) ", ${o.optInt("sensor_faults")} with a sensor out of range" else ""
                "teach" -> "Teach-in finished. Ignition off and on, then diagnose again."
                "valve" -> "${o.optString("valve")}: ${o.optString("status")}"
                "donor", "backup" -> (o.optString("warning") + " Saved ${PdkParse.files(o).size} file(s).").trim()
                "analyze" -> if (learned != null) null else "Flash: software ${o.optString("sw")}, block 0x13: ${o.optString("block13")}"
                else -> null }) }
        return o
    }
    fun pdk(cmd: String, arg: String = "", title: String) = io(title) { pdkRun(cmd, arg) }
    /** Reads the learned data from the car and hands over the file it was saved in. */
    fun pdkReadLearned(then: (String) -> Unit) = io("Reading learned data…") {
        val o = pdkRun("learned"); val f = PdkParse.files(o).firstOrNull { it.endsWith("_eeprom_ram.bin") }
        if (o.optBoolean("ok") && f != null) viewModelScope.launch { then(f) }
    }
    /** EEPROMs OWIS read from control units, the newest first. */
    fun eepromFiles(): List<File> = pdkDir().listFiles { f -> f.name.endsWith("_eeprom_ram.bin") || f.name.endsWith("_EEprom.bin") }?.sortedByDescending { it.lastModified() }?.take(20) ?: emptyList()
    fun pdkMark() = Native.nativePdkMark()
    fun pdkIgnitionDone() = _pdk.update { it.copy(ignitionOff = false) }
    fun pdkClearMessage() = _pdk.update { it.copy(error = null, result = null) }

    // ---- guided jobs ---------------------------------------------------------------------------------------------
    fun loadJobInputs(job: Job, then: (List<InputDef>) -> Unit) {
        viewModelScope.launch(worker) { val ins = Parse.inputs(Native.nativeJobInputs(job.id)); viewModelScope.launch { then(ins) } }
    }
    fun runJob(job: Job, nums: DoubleArray? = null, texts: Array<String>? = null) {
        _ui.update { it.copy(out = emptyList(), running = job.title, runOk = null) }
        io("Running ${job.title}…") { val ok = Native.nativeRunJob(job.id, nums, texts); _ui.update { it.copy(runOk = ok) } }
    }
    fun clearRun() = _ui.update { it.copy(running = null, runOk = null, out = emptyList()) }

    // ---- AI access (the MCP server runs engine calls through here) ------------------------------------------------
    /** Log and output lines of the engine call the AI is running (null when none). */
    @Volatile private var capture: MutableList<String>? = null
    /** The activity's connect (it owns the Bluetooth / USB permissions); set while the activity lives. */
    @Volatile var connectHook: (() -> Unit)? = null
    /** A change the AI wants to make, waiting for a tap on the phone ("Ask on the phone" mode). */
    data class AiAsk(val title: String, val text: String, val answer: CompletableDeferred<Boolean>)
    private val _aiAsk = MutableStateFlow<AiAsk?>(null)
    val aiAsk = _aiAsk.asStateFlow()
    fun answerAi(yes: Boolean) { _aiAsk.value?.answer?.complete(yes); _aiAsk.value = null }
    suspend fun askOnPhone(title: String, text: String): Boolean {
        val a = AiAsk(title, text, CompletableDeferred())
        _aiAsk.value = a
        val r = withTimeoutOrNull(120_000) { a.answer.await() } ?: false
        if (_aiAsk.value === a) _aiAsk.value = null
        return r
    }

    /** Result of an engine call made for the AI: what it returned plus the log lines it wrote. */
    class EngineRun<T>(val value: T, val lines: List<String>)

    /**
     * Runs [block] on the engine worker for the AI, with the phone showing [status] like any other action.
     * Waits up to [waitBusy] ms when the phone is already busy (the screen started something).
     */
    suspend fun <T> engine(status: String, waitBusy: Long = 15_000, block: () -> T): EngineRun<T> {
        val t0 = System.currentTimeMillis()
        while (true) {
            var got = false
            _ui.update { if (it.busy) it else { got = true; it.copy(busy = true, status = "AI: $status") } }
            if (got) break
            if (System.currentTimeMillis() - t0 > waitBusy) throw IllegalStateException("The phone is busy (${_ui.value.status}). Try again in a moment, or call stop.")
            delay(200)
        }
        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        try {
            return withContext(worker) {
                capture = lines
                try { EngineRun(block(), lines.toList()) } finally { capture = null }
            }
        } finally { _ui.update { it.copy(busy = false) } }
    }
    /** Quick engine reads that never talk to the car (lists, inputs): no busy flag. */
    suspend fun <T> quick(block: () -> T): T = withContext(worker) { block() }

    /** Keep the screens in step with what the AI did. */
    fun aiScanned(json: String, html: String) {
        val res = Parse.scan(json)
        _ui.update { it.copy(scan = res.filter { u -> u.mod >= 0 }.associateBy { u -> u.mod }, scanAt = System.currentTimeMillis(),
            reportHtml = html, status = "${res.size} control units answered") }
    }
    fun aiUnitRead(i: Int, json: String) {
        val u = Parse.unitOne(json) ?: return
        _ui.update { st -> st.copy(scan = if (u.present) st.scan + (i to u) else st.scan, unit = if (st.unitIndex == i) u else st.unit) }
    }
    fun aiVehicleLoaded(v: Vehicle?) { if (v != null) _ui.update { it.copy(vehicle = v, status = v.title, scan = emptyMap(), scanAt = 0) } }
    fun aiAfterLoad() = loadVehicle()
    fun dataDirPublic() = dataDir()

    // ---- session -------------------------------------------------------------------------------------------------
    fun setRedactVin(on: Boolean) {
        prefs.edit().putBoolean("redact_vin", on).apply()
        viewModelScope.launch(worker) { Native.nativeSetRedactVin(on) }
        _ui.update { it.copy(redactVin = on) }
    }

    private fun io(status: String, block: () -> Unit) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, status = status) }
        viewModelScope.launch(worker) {
            runCatching { block() }.onFailure { appendLog("[app] ${it.message}") }
            _ui.update { it.copy(busy = false) }
        }
    }
}
