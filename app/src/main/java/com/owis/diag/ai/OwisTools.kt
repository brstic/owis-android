package com.owis.diag.ai

import com.owis.diag.DataImport
import com.owis.diag.Link
import com.owis.diag.MainViewModel
import com.owis.diag.Native
import com.owis.diag.data.Parse
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** How much the AI may do. */
enum class AiAccess(val label: String, val note: String) {
    Full("Full control", "The AI reads, writes, clears faults and runs routines and services by itself."),
    Ask("Ask on the phone", "The AI reads by itself; every change waits for your tap on the phone."),
    Read("Read only", "The AI reads faults and values; it cannot change anything.");
}

/** What a tool returned: [text] for the model, [json] when it is structured. */
class ToolResult(val text: String, val json: Any? = null, val isError: Boolean = false, val unknown: Boolean = false) {
    companion object {
        fun of(o: Any) = ToolResult(if (o is JSONObject) o.toString(1) else if (o is JSONArray) o.toString(1) else o.toString(),
            if (o is JSONArray) JSONObject().put("items", o) else o)
        fun err(msg: String) = ToolResult(msg, null, isError = true)
    }
}

private class ToolError(msg: String) : Exception(msg)

/** Every OWIS action as an AI tool. The phone's screens follow along: what the AI does shows up in the app. */
class OwisTools(private val vm: () -> MainViewModel?, private val access: () -> AiAccess, private val cacheDir: File, private val version: String) {

    private class Tool(val name: String, val title: String, val desc: String, val props: JSONObject, val required: List<String>,
                       val readOnly: Boolean, val destructive: Boolean = false, val run: suspend (JSONObject) -> Any)

    private fun s(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun i(desc: String, min: Int? = null, max: Int? = null) = JSONObject().put("type", "integer").put("description", desc).apply {
        min?.let { put("minimum", it) }; max?.let { put("maximum", it) } }
    private fun unitArg() = JSONObject().put("description", "The control unit: its number from list_units, its short key, or part of its name (e.g. \"DME\", \"PDK\", \"airbag\")")
        .put("anyOf", JSONArray().put(JSONObject().put("type", "integer")).put(JSONObject().put("type", "string")))
    private fun fnArg() = JSONObject().put("description", "The function: its number from list_functions, or its exact name")
        .put("anyOf", JSONArray().put(JSONObject().put("type", "integer")).put(JSONObject().put("type", "string")))
    private fun inputsArg() = JSONObject().put("type", "array").put("description",
        "The values the function asks for, in the order function_inputs lists them: a number; for a choice its value or its label; for text or bytes a string (bytes as hex)")
        .put("items", JSONObject().put("anyOf", JSONArray().put(JSONObject().put("type", "number")).put(JSONObject().put("type", "string"))))
    private fun props(vararg p: Pair<String, JSONObject>) = JSONObject().apply { p.forEach { put(it.first, it.second) } }

    private val tools: List<Tool> = listOf(
        Tool("owis_guide", "Read the OWIS guide", "What OWIS can and cannot do, the safe order of work and how to read results. Read it once before working on a car.",
            props(), emptyList(), true) { JSONObject().put("guide", Guide.text) },
        Tool("status", "Phone, adapter and car status", "App version, vehicle data and keys loaded, adapter link, the car (VIN, model line), whether the phone is busy, and what the AI may do.",
            props(), emptyList(), true) { status() },
        Tool("connect", "Connect to the car", "Connect with the adapter chosen in the app (OpenPort 2.0 over USB, or an ELM327 / vLinker over Bluetooth, Wi-Fi or USB), then read the VIN and load the car's data. Ignition on.",
            props(), emptyList(), true) { connect() },
        Tool("disconnect", "Disconnect", "Close the adapter link.", props(), emptyList(), true) { disconnect() },
        Tool("demo_mode", "Demo car", "Use the simulated Panamera 970 instead of a real car (for trying things out; needs the G1 data).",
            props(), emptyList(), true) { demo() },
        Tool("list_vehicle_lines", "Vehicle data lines", "The model lines whose data is installed (e.g. 9x7 = 997/987, G1 = Panamera 970).",
            props(), emptyList(), true) { lines() },
        Tool("choose_vehicle_line", "Choose the model line", "Load a model line by hand (when the VIN is not known, or to browse without a car).",
            props("line" to s("Its id or title from list_vehicle_lines")), listOf("line"), true) { a -> chooseLine(a.getString("line")) },
        Tool("read_vin", "Read the VIN again", "Read the VIN and load the matching model line (e.g. after the ignition was switched on).",
            props(), emptyList(), true) { readVin() },
        Tool("full_scan", "Check the whole car", "Ask every control unit for its identification and fault memory (with freeze-frame data). Takes up to a few minutes.",
            props(), emptyList(), true) { fullScan() },
        Tool("list_units", "Control units", "The control units of the loaded model line and their last scan result. The counts are PIWIS services (one routine can have start, stop and result services, and a unit may hold several versions), so list_functions shows fewer, runnable functions.",
            props("search" to s("Only units whose name contains this (optional)")), emptyList(), true) { a -> units(a.optString("search")) },
        Tool("read_unit", "Read one control unit", "Identification and fault memory (with freeze frames) of one unit.",
            props("unit" to unitArg()), listOf("unit"), true) { a -> readUnit(a) },
        Tool("clear_faults", "Clear a unit's faults", "Clear the fault memory of one control unit, then read it again.",
            props("unit" to unitArg()), listOf("unit"), false, destructive = true) { a -> clearUnit(a) },
        Tool("clear_all_faults", "Clear all faults", "Clear the fault memory of every control unit, then check the whole car again.",
            props(), emptyList(), false, destructive = true) { clearAll() },
        Tool("list_functions", "A unit's functions", "What a unit offers. Categories: L live value, I identification, C coding read, W coding/adaptation write, A actuator test, R routine/basic setting.",
            props("unit" to unitArg(), "category" to s("Only these categories, e.g. \"L\" or \"AR\" (optional)"), "search" to s("Only names containing this (optional)")),
            listOf("unit"), true) { a -> functions(a) },
        Tool("function_inputs", "What a function asks for", "The values a function needs before it runs (name, unit, kind, allowed choices or range).",
            props("unit" to unitArg(), "function" to fnArg()), listOf("unit", "function"), true) { a -> inputs(a) },
        Tool("read_values", "Read values once", "Read live values, identification or coding values (categories L, I, C) of one unit once.",
            props("unit" to unitArg(), "functions" to JSONObject().put("type", "array").put("description", "Numbers or exact names from list_functions")
                .put("items", JSONObject().put("anyOf", JSONArray().put(JSONObject().put("type", "integer")).put(JSONObject().put("type", "string"))))),
            listOf("unit", "functions"), true) { a -> readValues(a) },
        Tool("sample_live", "Record live values", "Read live values repeatedly to see how they change (e.g. while the engine idles or revs).",
            props("unit" to unitArg(), "functions" to JSONObject().put("type", "array").put("description", "Numbers or exact names (category L)")
                .put("items", JSONObject().put("anyOf", JSONArray().put(JSONObject().put("type", "integer")).put(JSONObject().put("type", "string")))),
                "rounds" to i("How many readings (default 10)", 1, 200), "interval_ms" to i("Pause between readings (default 500)", 0, 10_000)),
            listOf("unit", "functions"), true) { a -> sampleLive(a) },
        Tool("run_function", "Run a function", "Run any function of a unit: an actuator test (A), a routine or basic setting (R), a coding / adaptation write (W) or a read. Check its inputs first with function_inputs.",
            props("unit" to unitArg(), "function" to fnArg(), "inputs" to inputsArg()), listOf("unit", "function"), false, destructive = true) { a -> runFunction(a) },
        Tool("list_service_jobs", "Service procedures", "Guided service procedures (PIWIS maintenance jobs: service reset, bleeding, calibrations…) with their conditions and the units they use.",
            props("search" to s("Only titles containing this (optional)")), emptyList(), true) { a -> jobs(a.optString("search")) },
        Tool("service_job_inputs", "What a service asks for", "The values a service procedure asks for, in order.",
            props("job" to s("Its id or title from list_service_jobs")), listOf("job"), true) { a -> jobInputs(a.getString("job")) },
        Tool("run_service_job", "Run a service procedure", "Run a guided service procedure. Read its note first: the car must meet its conditions.",
            props("job" to s("Its id or title"), "inputs" to inputsArg()), listOf("job"), false, destructive = true) { a -> runJob(a) },
        Tool("pdk_diagnose", "PDK gearbox: decoded faults", "Panamera 970 PDK 3000 (faults also on 991, 981, 718, 918): every stored gearbox fault with a repair hint and its decoded freeze frame (oil temperature, pressures, valve currents, rod positions). More detail than read_unit.",
            props(), emptyList(), true) { pdk("diagnose", "", "Diagnosing the gearbox") },
        Tool("pdk_learned_data", "PDK gearbox: learned data", "Panamera 970 only, needs owis.keys: what the gearbox control unit has learned (shift-rod positions, clutch touch points and drift, hydraulics), which teach-in is missing, software, market, kilometres and operating hours. Memory is only read.",
            props(), emptyList(), true) { pdk("learned", "", "Reading learned gearbox data") },
        Tool("pdk_live", "PDK gearbox: live sensors", "Panamera 970 only, needs owis.keys: samples of the 4 shift-rod sensors (mm, duty %), 3 pressures, supplies, EDS1-7 currents, engine and vehicle speed, gearbox oil temperature. A duty outside 8..92 % means a sensor fault.",
            props("samples" to i("How many samples, about 5 a second (default 20)", 1, 300)), emptyList(), true) { a -> pdkLive("live", a.optInt("samples", 20)) },
        Tool("pdk_clutch_pressure", "PDK gearbox: clutch pressure", "Panamera 970 only, needs owis.keys: only the pressures of clutch K1 and K2 with the current of their valves (EDS1, EDS2) and engine speed, several times faster than pdk_live. Only reads. Use it before a teach-in, to see whether the pressure follows the current: engine idling, foot on the brake, the user moves the selector N, D, N, R. Compare with 'min_bar', 'max_bar' and 'mA_at_max' of the result.",
            props("samples" to i("How many samples (default 100)", 1, 600)), emptyList(), true) { a -> pdkLive("clutch", a.optInt("samples", 100)) },
        Tool("pdk_teach_in", "PDK gearbox: teach-in", "Run the gearbox teach-in. Engine idling, selector in P, parking brake on, oil 60-100 C, nobody near the car, charger connected. 'all' keeps the required order (shift rods, hydraulics, clutches). If it is refused, every start condition is listed as met or not.",
            props("part" to s("all, rods, hydraulics or clutches (default all)")), emptyList(), false, destructive = true) { a -> pdkTeach(a.optString("part", "all").lowercase().ifBlank { "all" }) },
        Tool("pdk_valve_test", "PDK gearbox: valve test", "Move one gearbox valve. Ignition on, engine off, selector in P.",
            props("valve" to s("EDS1 to EDS7, or MV1 to MV3")), listOf("valve"), false, destructive = true) { a -> pdkValve(a.getString("valve")) },
        Tool("pdk_backup", "PDK gearbox: backup", "Panamera 970 with an OpenPort 2.0 only: read the control unit into files on the phone (kind 'eeprom', or 'full' with the whole flash, many minutes). Puts the control unit into its programming mode (nothing is written); afterwards the ignition must be off for 10 seconds, so tell the person. Engine off, car standing.",
            props("kind" to s("eeprom or full (default eeprom)")), emptyList(), false, destructive = true) { a -> pdkBackup(a.optString("kind", "eeprom") == "full") },
        Tool("stop", "Stop", "Stop what is running now (live reading, a routine waiting for its end, a scan).", props(), emptyList(), true) {
            Native.nativeStop(); JSONObject().put("stopped", true) },
        Tool("get_log", "Session log", "The last lines of the session log (requests, answers, refusals with their reason).",
            props("lines" to i("How many lines (default 150)", 1, 500)), emptyList(), true) { a -> log(a.optInt("lines", 150)) },
        Tool("get_report", "Scan report", "The last whole-car check as text (units, identification, faults).", props(), emptyList(), true) { report() },
        Tool("import_vehicle_data", "Import vehicle data", "Download vehicle data (.json packs, owis.keys, or a .zip of them) from a link into the app.",
            props("url" to s("https:// link; Google Drive, Dropbox, OneDrive and GitHub share links work")), listOf("url"), false) { a -> importData(a.getString("url")) },
    )
    private val byName = tools.associateBy { it.name }

    fun list(): JSONArray = JSONArray().apply {
        tools.forEach { t ->
            put(JSONObject().put("name", t.name).put("title", t.title).put("description", t.desc)
                .put("inputSchema", JSONObject().put("type", "object").put("properties", t.props).put("required", JSONArray(t.required)))
                .put("annotations", JSONObject().put("title", t.title).put("readOnlyHint", t.readOnly).put("destructiveHint", t.destructive)
                    .put("openWorldHint", false)))
        }
    }

    suspend fun call(name: String, args: JSONObject): ToolResult {
        val t = byName[name] ?: return ToolResult("Unknown tool $name", unknown = true, isError = true)
        return try { ToolResult.of(t.run(args)) }
        catch (e: ToolError) { ToolResult.err(e.message ?: "failed") }
        catch (e: Exception) { ToolResult.err("${e.javaClass.simpleName}: ${e.message}") }
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------
    private fun model(): MainViewModel = vm() ?: throw ToolError("OWIS is not open on the phone. Open the app and try again.")
    private fun needCar(v: MainViewModel) {
        if (v.ui.value.link == Link.None) throw ToolError("No adapter connected. Call connect (ignition on, adapter plugged in).")
    }
    private fun needVehicle(v: MainViewModel) {
        if (v.ui.value.modules.isEmpty()) throw ToolError("No model line loaded. Call connect (it reads the VIN) or choose_vehicle_line.")
    }
    /** May the AI change something? Read-only refuses; "Ask" waits for a tap on the phone. */
    private suspend fun allow(v: MainViewModel, title: String, text: String) {
        when (access()) {
            AiAccess.Full -> {}
            AiAccess.Read -> throw ToolError("AI access is read-only. The owner can allow changes in OWIS → More → AI access.")
            AiAccess.Ask -> {
                AiHub.notifyAsk(title, text)
                val ok = try { v.askOnPhone(title, text) } finally { AiHub.clearAsk() }
                if (!ok) throw ToolError("Declined on the phone (or no answer within 2 minutes): $title")
            }
        }
    }
    private fun withLog(o: JSONObject, lines: List<String>) = o.apply { if (lines.isNotEmpty()) put("log", JSONArray(lines.takeLast(200))) }
    private fun parse(json: String): Any = runCatching { if (json.trim().startsWith("[")) JSONArray(json) else JSONObject(json) }.getOrDefault(json)

    private data class UnitRef(val index: Int, val name: String)
    private suspend fun unit(v: MainViewModel, a: JSONObject): UnitRef {
        needVehicle(v)
        val mods = v.ui.value.modules
        val raw = a.opt("unit") ?: throw ToolError("unit is missing")
        (raw as? Number)?.toInt()?.let { n -> mods.firstOrNull { it.index == n }?.let { return UnitRef(it.index, it.name) } ?: throw ToolError("No unit number $n. See list_units.") }
        val q = raw.toString().trim()
        q.toIntOrNull()?.let { n -> mods.firstOrNull { it.index == n }?.let { return UnitRef(it.index, it.name) } }
        mods.firstOrNull { it.key.equals(q, true) || it.name.equals(q, true) }?.let { return UnitRef(it.index, it.name) }
        val hits = mods.filter { it.name.contains(q, true) || it.key.contains(q, true) }
        return when (hits.size) {
            1 -> UnitRef(hits[0].index, hits[0].name)
            0 -> throw ToolError("No unit matches \"$q\". See list_units.")
            else -> throw ToolError("\"$q\" matches several units: " + hits.take(15).joinToString("; ") { "${it.index} ${it.name}" } + ". Use the number.")
        }
    }
    private data class FnRef(val index: Int, val cat: String, val name: String)
    private suspend fun fn(v: MainViewModel, u: UnitRef, raw: Any?): FnRef {
        val fns = Parse.functions(v.quick { Native.nativeFunctions(u.index, "") })
        raw ?: throw ToolError("function is missing")
        (raw as? Number)?.toInt()?.let { n -> fns.firstOrNull { it.index == n }?.let { return FnRef(it.index, it.cat, it.name) } ?: throw ToolError("No function number $n in ${u.name}. See list_functions.") }
        val q = raw.toString().trim()
        q.toIntOrNull()?.let { n -> fns.firstOrNull { it.index == n }?.let { return FnRef(it.index, it.cat, it.name) } }
        fns.filter { it.name.equals(q, true) }.let { if (it.size == 1) return FnRef(it[0].index, it[0].cat, it[0].name) }
        val hits = fns.filter { it.name.contains(q, true) }
        return when (hits.size) {
            1 -> FnRef(hits[0].index, hits[0].cat, hits[0].name)
            0 -> throw ToolError("No function of ${u.name} matches \"$q\". See list_functions.")
            else -> throw ToolError("\"$q\" matches several functions: " + hits.take(20).joinToString("; ") { "${it.index} [${it.cat}] ${it.name}" } + ". Use the number.")
        }
    }
    /** The AI's input values → the engine's nums / texts, checked against what the function asks for. */
    private fun values(insJson: String, given: JSONArray?): Pair<DoubleArray?, Array<String>?> {
        val ins = Parse.inputs(insJson)
        if (ins.isEmpty()) return null to null
        val g = given ?: JSONArray()
        if (g.length() < ins.size) throw ToolError("This needs ${ins.size} input(s): " + ins.joinToString("; ") { d ->
            d.name + (if (d.unit.isNotBlank()) " [${d.unit}]" else "") + when {
                d.choices.isNotEmpty() -> " one of " + d.choices.joinToString(", ") { "${it.first}=${it.second}" }
                d.kind == "text" || d.kind == "bytes" -> " (${d.kind})"
                d.max > d.min -> " (${d.min}…${d.max})"
                else -> "" } })
        val nums = DoubleArray(ins.size); val texts = Array(ins.size) { "" }
        ins.forEachIndexed { k, d ->
            val x = g.get(k)
            when {
                d.kind == "text" || d.kind == "bytes" -> texts[k] = x.toString()
                d.choices.isNotEmpty() -> {
                    val n = (x as? Number)?.toLong() ?: x.toString().trim().toLongOrNull()
                    nums[k] = (d.choices.firstOrNull { it.first == n } ?: d.choices.firstOrNull { it.second.equals(x.toString().trim(), true) }
                        ?: throw ToolError("\"$x\" is not a choice of ${d.name}: " + d.choices.joinToString(", ") { "${it.first}=${it.second}" })).first.toDouble()
                }
                else -> {
                    val n = (x as? Number)?.toDouble() ?: x.toString().trim().replace(',', '.').toDoubleOrNull() ?: throw ToolError("${d.name} needs a number, got \"$x\"")
                    if (d.max > d.min && (n < d.min || n > d.max)) throw ToolError("${d.name} must be within ${d.min}…${d.max}, got $n")
                    nums[k] = n
                }
            }
        }
        return nums to texts
    }

    // ---- tools -----------------------------------------------------------------------------------------------------
    private fun status(): JSONObject {
        val v = vm(); val o = JSONObject().put("app", "OWIS $version").put("ai_access", access().label)
        if (v == null) return o.put("app_open", false).put("hint", "Open OWIS on the phone")
        val u = v.ui.value
        return o.put("app_open", true).put("vehicle_data_lines", u.packs.size).put("coding_keys", u.keyCount)
            .put("link", u.link.name).put("adapter", u.adapterName.ifBlank { u.adapter.kind.name + " (chosen, not connected)" })
            .put("no_car_on_socket", u.noCar).apply { if (u.noCar && u.noCarVolts >= 0) put("socket_volts", u.noCarVolts) }
            .put("vehicle", u.vehicle?.let { JSONObject().put("vin", it.vin).put("line", it.packId).put("title", it.title) } ?: JSONObject.NULL)
            .put("units", u.modules.size).put("busy", u.busy).put("phone_status", u.status)
            .put("last_scan", if (u.scanAt > 0) JSONObject().put("at", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(u.scanAt)))
                .put("units_answered", u.scan.size).put("faults", u.scan.values.sumOf { it.faults.size }) else JSONObject.NULL)
    }

    private suspend fun connect(): JSONObject {
        val v = model()
        if (v.ui.value.link != Link.None) return status().put("note", "Already connected")
        val hook = v.connectHook ?: throw ToolError("OWIS is in the background without its screen. Open the app on the phone.")
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { hook() }
        val t0 = System.currentTimeMillis()
        delay(300)
        while (System.currentTimeMillis() - t0 < 60_000) {
            val u = v.ui.value
            if (u.connectError != null) throw ToolError("Could not connect: ${u.connectError}")
            if (u.link != Link.None && !u.busy) return status()
            if (!u.busy && !u.connecting && u.link == Link.None && System.currentTimeMillis() - t0 > 3_000)
                throw ToolError("The connection did not start. The phone may be asking for a permission (USB / Bluetooth): tap Allow there, then call connect again.")
            delay(300)
        }
        throw ToolError("Connecting took longer than a minute. Check the adapter and the ignition, then call status.")
    }
    private suspend fun disconnect(): JSONObject { val v = model(); v.disconnect(); delay(500); return status() }
    private suspend fun demo(): JSONObject {
        val v = model(); v.useDemo(); val t0 = System.currentTimeMillis()
        delay(300); while (v.ui.value.busy && System.currentTimeMillis() - t0 < 30_000) delay(200)
        return status()
    }
    private fun lines(): JSONArray { val v = model()
        return JSONArray().apply { v.ui.value.packs.forEach { put(JSONObject().put("id", it.id).put("title", it.title)) } } }
    private suspend fun chooseLine(q: String): JSONObject {
        val v = model()
        val p = v.ui.value.packs.firstOrNull { it.id.equals(q, true) } ?: v.ui.value.packs.firstOrNull { it.title.contains(q, true) }
            ?: throw ToolError("No model line \"$q\". See list_vehicle_lines.")
        v.engine("Loading ${p.title}") {
            if (Native.nativeLoadPack(p.path)) { v.aiVehicleLoaded(com.owis.diag.data.Vehicle(Native.nativeVin(), p.id, p.title)); v.aiAfterLoad() }
            else throw ToolError("Could not load ${p.title}")
        }
        return status()
    }
    private suspend fun readVin(): JSONObject {
        val v = model(); needCar(v)
        val r = v.engine("Reading the VIN") { val veh = Parse.vehicle(Native.nativeDetect()); if (veh != null) { v.aiVehicleLoaded(veh); v.aiAfterLoad() }; veh to Native.nativeNoBus() }
        if (r.value.first == null) return withLog(status().put("note", if (r.value.second) "No control unit answers: check the ignition and the plug (socket_volts below 8 = not plugged in); 996, 997 and Cayenne 9PA need choose_vehicle_line; if another adapter works in this car, this one is faulty" else "No VIN read; choose_vehicle_line by hand"), r.lines)
        return status()
    }
    private suspend fun fullScan(): JSONObject {
        val v = model(); needCar(v); needVehicle(v)
        val r = v.engine("Checking every control unit", 30_000) { val j = Native.nativeScan(); v.aiScanned(j, Native.nativeReportHtml()); j }
        val all = parse(r.value) as? JSONArray ?: JSONArray()
        var faults = 0; val answered = JSONArray()
        for (k in 0 until all.length()) { val u = all.getJSONObject(k); faults += u.optJSONArray("faults")?.length() ?: 0
            if (u.optBoolean("present", true)) answered.put(u) }
        return JSONObject().put("units_answered", answered.length()).put("faults_total", faults).put("units", answered)
    }
    private fun units(search: String): JSONArray {
        val v = model(); needVehicle(v); val u = v.ui.value
        return JSONArray().apply {
            u.modules.filter { search.isBlank() || it.name.contains(search, true) || it.key.contains(search, true) }.forEach { m ->
                val sc = u.scan[m.index]
                put(JSONObject().put("unit", m.index).put("key", m.key).put("name", m.name)
                    .put("link", when (m.link) { 1 -> "K-line"; 2 -> "VW TP 2.0"; else -> "CAN" })
                    .put("live", m.live).put("tests", m.tests).put("routines", m.routines).put("coding", m.coding).put("ident", m.ids)
                    .put("last_scan", sc?.let { JSONObject().put("answered", it.present).put("faults", it.faults.size) } ?: JSONObject.NULL))
            }
        }
    }
    private suspend fun readUnit(a: JSONObject): JSONObject {
        val v = model(); needCar(v); val u = unit(v, a)
        val r = v.engine("Reading ${u.name}") { Native.nativeUnit(u.index).also { v.aiUnitRead(u.index, it) } }
        return withLog(JSONObject().put("unit", parse(r.value)), r.lines)
    }
    private suspend fun clearUnit(a: JSONObject): JSONObject {
        val v = model(); needCar(v); val u = unit(v, a)
        allow(v, "Clear faults", "The AI wants to clear the fault memory of ${u.name}.")
        val r = v.engine("Clearing ${u.name}") { val ok = Native.nativeClearUnit(u.index); val after = Native.nativeUnit(u.index); v.aiUnitRead(u.index, after); ok to after }
        return withLog(JSONObject().put("cleared", r.value.first).put("unit_after", parse(r.value.second)), r.lines)
    }
    private suspend fun clearAll(): JSONObject {
        val v = model(); needCar(v); needVehicle(v)
        allow(v, "Clear all faults", "The AI wants to clear the fault memory of every control unit.")
        val r = v.engine("Clearing all fault memories", 30_000) { Native.nativeClearAll(); val j = Native.nativeScan(); v.aiScanned(j, Native.nativeReportHtml()); j }
        val all = parse(r.value) as? JSONArray ?: JSONArray()
        var faults = 0; for (k in 0 until all.length()) faults += all.getJSONObject(k).optJSONArray("faults")?.length() ?: 0
        return withLog(JSONObject().put("faults_left", faults).put("units", all), r.lines)
    }
    private suspend fun functions(a: JSONObject): JSONObject {
        val v = model(); val u = unit(v, a)
        val cats = a.optString("category").uppercase(); val q = a.optString("search")
        val fns = Parse.functions(v.quick { Native.nativeFunctions(u.index, "") })
            .filter { (cats.isBlank() || it.cat in cats) && (q.isBlank() || it.name.contains(q, true)) }
        val arr = JSONArray(); fns.take(800).forEach { arr.put(JSONObject().put("function", it.index).put("category", it.cat).put("name", it.name)) }
        return JSONObject().put("unit", u.name).put("count", fns.size).put("functions", arr)
            .apply { if (fns.size > 800) put("note", "Only the first 800; narrow with category or search") }
    }
    private suspend fun inputs(a: JSONObject): JSONObject {
        val v = model(); val u = unit(v, a); val f = fn(v, u, a.opt("function"))
        val (ins, note) = v.quick { Native.nativeInputs(u.index, f.index) to Native.nativeSafetyNote(u.index, f.index) }
        return JSONObject().put("unit", u.name).put("function", f.name).put("category", f.cat)
            .put("inputs", parse(ins)).apply { if (note.isNotBlank()) put("safety", note) }
    }
    private suspend fun fnList(v: MainViewModel, u: UnitRef, a: JSONObject): List<FnRef> {
        val arr = a.optJSONArray("functions") ?: throw ToolError("functions must be a list")
        return (0 until arr.length()).map { fn(v, u, arr.get(it)) }
    }
    private suspend fun readValues(a: JSONObject): JSONObject {
        val v = model(); needCar(v); val u = unit(v, a); val fs = fnList(v, u, a)
        fs.firstOrNull { it.cat !in listOf("L", "I", "C") }?.let { throw ToolError("${it.name} is not a read (category ${it.cat}); use run_function") }
        val r = v.engine("Reading values of ${u.name}") { Native.nativeReadValues(u.index, fs.map { it.index }.toIntArray()) }
        val res = parse(r.value) as? JSONArray ?: JSONArray()
        val names = fs.associate { it.index to it.name }
        for (k in 0 until res.length()) res.getJSONObject(k).let { it.put("function_name", names[it.optInt("i")]) }
        return withLog(JSONObject().put("unit", u.name).put("values", res), r.lines)
    }
    private suspend fun sampleLive(a: JSONObject): JSONObject {
        val v = model(); needCar(v); val u = unit(v, a); val fs = fnList(v, u, a)
        val rounds = a.optInt("rounds", 10).coerceIn(1, 200); val gap = a.optLong("interval_ms", 500).coerceIn(0, 10_000)
        val idx = fs.map { it.index }.toIntArray()
        val times = JSONArray(); val series = LinkedHashMap<String, JSONArray>()
        val r = v.engine("Recording live values of ${u.name}", 30_000) {
            val t0 = System.currentTimeMillis()
            for (k in 0 until rounds) {
                val row = parse(Native.nativeReadValues(u.index, idx)) as? JSONArray ?: JSONArray()
                times.put(System.currentTimeMillis() - t0)
                for (j in 0 until row.length()) { val o = row.getJSONObject(j); val vals = o.optJSONArray("values") ?: JSONArray()
                    for (m in 0 until vals.length()) { val x = vals.getJSONObject(m)
                        val key = x.optString("name").ifBlank { "#${o.optInt("i")}" } + (x.optString("unit").let { if (it.isBlank()) "" else " [$it]" })
                        series.getOrPut(key) { JSONArray() }.put(x.optString("text")) } }
                if (k < rounds - 1 && gap > 0) Thread.sleep(gap)
            }
        }
        val s = JSONObject(); series.forEach { (k, arr) -> s.put(k, arr) }
        return withLog(JSONObject().put("unit", u.name).put("t_ms", times).put("series", s), r.lines.filter { !it.startsWith("[read]") })
    }
    private suspend fun runFunction(a: JSONObject): JSONObject {
        val v = model(); needCar(v); val u = unit(v, a); val f = fn(v, u, a.opt("function"))
        val (nums, texts) = values(v.quick { Native.nativeInputs(u.index, f.index) }, a.optJSONArray("inputs"))
        if (f.cat in listOf("A", "R", "W")) {
            val what = when (f.cat) { "W" -> "write (coding / adaptation)"; "A" -> "actuator test"; else -> "routine" }
            val shown = nums?.let { n -> " with " + n.indices.joinToString(", ") { k -> texts?.get(k)?.ifBlank { null } ?: n[k].toString() } } ?: ""
            val note = v.quick { Native.nativeSafetyNote(u.index, f.index) }
            allow(v, "Run ${f.name}", "The AI wants to run the $what \"${f.name}\" on ${u.name}$shown." + if (note.isNotBlank()) "\n\n$note" else "")
        }
        val r = v.engine("Running ${f.name}", 30_000) { Native.nativeRun(u.index, f.index, nums, texts) }
        return withLog(JSONObject().put("unit", u.name).put("function", f.name).put("category", f.cat).put("ok", r.value), r.lines)
    }
    private suspend fun jobs(search: String): JSONArray {
        val v = model(); needVehicle(v)
        val all = parse(v.quick { Native.nativeJobs() }) as? JSONArray ?: JSONArray()
        return JSONArray().apply { for (k in 0 until all.length()) { val j = all.getJSONObject(k)
            if (search.isBlank() || j.optString("title").contains(search, true) || j.optString("id").contains(search, true)) put(j) } }
    }
    private suspend fun findJob(v: MainViewModel, q: String): JSONObject {
        val all = parse(v.quick { Native.nativeJobs() }) as? JSONArray ?: JSONArray()
        val list = (0 until all.length()).map { all.getJSONObject(it) }
        list.firstOrNull { it.optString("id") == q }?.let { return it }
        list.firstOrNull { it.optString("title").equals(q, true) }?.let { return it }
        val hits = list.filter { it.optString("title").contains(q, true) }
        return when (hits.size) { 1 -> hits[0]; 0 -> throw ToolError("No service procedure matches \"$q\". See list_service_jobs.")
            else -> throw ToolError("\"$q\" matches several: " + hits.take(15).joinToString("; ") { "${it.optString("id")} ${it.optString("title")}" } + ". Use the id.") }
    }
    private suspend fun jobInputs(q: String): JSONObject {
        val v = model(); needVehicle(v); val j = findJob(v, q)
        return JSONObject().put("job", j).put("inputs", parse(v.quick { Native.nativeJobInputs(j.getString("id")) }))
    }
    private suspend fun runJob(a: JSONObject): JSONObject {
        val v = model(); needCar(v); needVehicle(v); val j = findJob(v, a.getString("job")); val id = j.getString("id")
        val (nums, texts) = values(v.quick { Native.nativeJobInputs(id) }, a.optJSONArray("inputs"))
        allow(v, "Run ${j.optString("title")}", "The AI wants to run the service procedure \"${j.optString("title")}\".\n\n${j.optString("note")}")
        val r = v.engine("Running ${j.optString("title")}", 30_000) { Native.nativeJobInputs(id); Native.nativeRunJob(id, nums, texts) }
        return withLog(JSONObject().put("job", j.optString("title")).put("ok", r.value), r.lines)
    }
    // The PDK specialist functions go through the same path as the PDK screen, so the phone shows them too.
    private suspend fun pdkModel(): MainViewModel {
        val v = model(); needCar(v); needVehicle(v)
        if (v.pdk.value.module < 0) throw ToolError("This car has no PDK that OWIS knows in detail (Panamera 970, 911 991, 981, 718, 918).")
        return v
    }
    private suspend fun pdk(cmd: String, arg: String, title: String): JSONObject {
        val v = pdkModel(); val r = v.engine(title, 30_000) { v.pdkRun(cmd, arg) }
        if (!r.value.optBoolean("ok") && r.value.optJSONArray("steps") == null) throw ToolError(r.value.optString("error", "failed") + if (r.value.optBoolean("ignition_off")) " " + r.value.optString("note") else "")
        return r.value
    }
    private suspend fun pdkLive(cmd: String, n: Int): JSONObject {
        val v = pdkModel(); val seen = JSONArray()
        val r = v.engine("Gearbox live data", 30_000) { v.pdkSamples = seen; try { v.pdkRun(cmd, n.coerceIn(1, 600).toString()) } finally { v.pdkSamples = null } }.value
        if (!r.optBoolean("ok")) throw ToolError(r.optString("error", "failed"))
        return r.put("values", seen)
    }
    private suspend fun pdkTeach(part: String): JSONObject {
        if (part !in listOf("all", "rods", "hydraulics", "clutches")) throw ToolError("part must be all, rods, hydraulics or clutches")
        val v = pdkModel()
        allow(v, "Gearbox teach-in", "The AI wants to run the PDK teach-in (${if (part == "all") "shift rods, hydraulics, clutches" else part}).\n\nEngine idling, selector in P, parking brake on, foot off the pedals, oil 60…100 °C, charger connected, nobody in front of or behind the car.")
        return pdk("teach", part, "Gearbox teach-in")
    }
    private suspend fun pdkValve(name: String): JSONObject {
        val names = listOf("EDS1", "EDS2", "EDS3", "EDS4", "EDS5", "EDS6", "EDS7", "MV1", "MV2", "MV3"); val k = names.indexOf(name.trim().uppercase())
        if (k < 0) throw ToolError("valve must be one of ${names.joinToString(", ")}")
        val v = pdkModel(); allow(v, "Gearbox valve test", "The AI wants to move the gearbox valve ${names[k]}. Ignition on, engine off, selector in P, parking brake on.")
        return pdk("valve", "$k", "Testing ${names[k]}")
    }
    private suspend fun pdkBackup(full: Boolean): JSONObject {
        val v = pdkModel()
        allow(v, "Gearbox backup", "The AI wants to read the gearbox control unit into files (${if (full) "whole flash and EEPROM, many minutes" else "EEPROM and calibration block"}). It goes into its programming mode; nothing is written. Engine off, car standing. Afterwards the ignition must be off for 10 seconds.")
        return pdk(if (full) "backup" else "donor", "", "Gearbox backup")
    }
    private fun log(n: Int): JSONObject { val v = model(); return JSONObject().put("lines", JSONArray(v.ui.value.log.takeLast(n.coerceIn(1, 500)))) }
    private fun report(): JSONObject {
        val v = model(); val ref = v.ui.value.reportHtml
        if (ref.isBlank()) throw ToolError("No whole-car check yet. Call full_scan.")
        // the engine writes the report next to the session files and hands back its path (.html; a .txt beside it)
        val f = File(ref)
        if (f.isFile) {
            val txt = File(f.parentFile, f.nameWithoutExtension + ".txt")
            if (txt.isFile) return JSONObject().put("report", txt.readText()).put("file", f.name)
        }
        val html = if (f.isFile) f.readText() else ref
        val text = html.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "").replace(Regex("(?i)<br\\s*/?>|</(p|div|tr|h\\d|li)>"), "\n")
            .replace(Regex("(?i)</t[dh]>"), "\t").replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").lines().map { it.trimEnd() }.filter { it.isNotBlank() }.joinToString("\n")
        return JSONObject().put("report", text)
    }
    private suspend fun importData(url: String): JSONObject {
        val v = model()
        allow(v, "Import vehicle data", "The AI wants to download vehicle data from:\n$url")
        val r = DataImport.Result()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val tmp = File(cacheDir, "ai-import.download")
            try { val name = DataImport.download(url, tmp) { _, _ -> }; tmp.inputStream().use { DataImport.importStream(it, name, v.dataDirPublic(), r) } }
            finally { tmp.delete() }
        }
        if (r.count > 0) { v.refreshData(); delay(1500) }
        return JSONObject().put("result", r.message()).put("lines", JSONArray(r.packs.toList())).put("keys", r.keys)
    }
}
