package com.owis.diag.data

import org.json.JSONArray
import org.json.JSONObject

data class PackInfo(val id: String, val title: String, val path: String)
data class Vehicle(val vin: String, val packId: String, val title: String)
/** sev: 2 = happening now, 1 = stored / earlier. */
data class Fault(val code: String, val text: String, val status: String, val detail: String, val sev: Int, val env: String)
data class UnitScan(val mod: Int, val name: String, val id: Int, val present: Boolean, val proto: String, val ident: String, val faults: List<Fault>)
/** A control unit of the loaded vehicle, with how many functions of each kind it has. link: 0 CAN, 1 K-line, 2 VW TP 2.0. */
data class ModuleRef(val index: Int, val key: String, val name: String, val link: Int,
                     val live: Int, val tests: Int, val routines: Int, val coding: Int, val ids: Int, val dtcs: Int)
data class Fn(val index: Int, val cat: String, val name: String)
data class Job(val id: String, val title: String, val note: String, val units: String = "", val asks: Int = 0, val steps: Int = 1)
/** What a function asks for: kind number | choice | text | bytes. */
data class InputDef(val name: String, val unit: String, val kind: String, val choices: List<Pair<Long, String>>, val min: Double, val max: Double)

object Parse {
    private inline fun <T> list(json: String, f: (JSONObject) -> T): List<T> =
        runCatching { val a = JSONArray(json); (0 until a.length()).map { f(a.getJSONObject(it)) } }.getOrDefault(emptyList())

    fun packs(json: String) = list(json) { PackInfo(it.getString("id"), it.getString("title"), it.getString("path")) }

    fun unit(o: JSONObject): UnitScan {
        val fa = o.optJSONArray("faults") ?: JSONArray()
        return UnitScan(o.optInt("mod", -1), o.optString("name"), o.optInt("id"), o.optBoolean("present", true), o.optString("proto"), o.optString("ident"),
            (0 until fa.length()).map { j -> val f = fa.getJSONObject(j)
                Fault(f.optString("code"), f.optString("text"), f.optString("status"), f.optString("detail"), f.optInt("sev", 1), f.optString("env")) })
    }
    fun scan(json: String) = list(json) { unit(it) }
    fun unitOne(json: String): UnitScan? = runCatching { val o = JSONObject(json); if (!o.has("mod")) null else unit(o) }.getOrNull()

    fun modules(json: String) = list(json) {
        ModuleRef(it.getInt("i"), it.optString("key"), it.optString("name"), it.optInt("link"), it.optInt("live"), it.optInt("tests"),
            it.optInt("routines"), it.optInt("coding"), it.optInt("ids"), it.optInt("dtcs"))
    }
    fun functions(json: String) = list(json) { Fn(it.getInt("i"), it.optString("cat"), it.optString("name")) }
    fun jobs(json: String) = list(json) { Job(it.getString("id"), it.optString("title"), it.optString("note"), it.optString("units"), it.optInt("asks"), it.optInt("steps", 1)) }
    fun inputs(json: String) = list(json) { o ->
        val ch = o.optJSONArray("choices") ?: JSONArray()
        InputDef(o.optString("name"), o.optString("unit"), o.optString("kind", "number"),
            (0 until ch.length()).map { k -> ch.getJSONObject(k).let { it.getLong("v") to it.optString("label") } },
            o.optDouble("min", 0.0), o.optDouble("max", 0.0))
    }
    fun vehicle(json: String): Vehicle? = runCatching {
        val o = JSONObject(json); if (!o.has("packId")) null else Vehicle(o.optString("vin"), o.getString("packId"), o.optString("title"))
    }.getOrNull()
}
