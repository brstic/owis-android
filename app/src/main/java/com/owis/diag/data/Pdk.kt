package com.owis.diag.data

import org.json.JSONArray
import org.json.JSONObject

/** One value of a freeze frame. */
data class PdkItem(val name: String, val value: String, val unit: String)
data class PdkFault(val code: String, val text: String, val hint: String, val status: String, val present: Boolean, val frames: List<List<PdkItem>>)
data class PdkCond(val ok: Boolean, val text: String)
data class PdkTeachStep(val name: String, val ok: Boolean, val status: String, val conditions: List<PdkCond>)
/** What the gearbox has learned. rods: per rod neutral, end +, synchro +, end −, synchro − in mm. */
data class PdkLearned(val source: String, val vin: String, val sw: String, val variant: String, val market: String, val part: String, val hardware: String, val programmed: String,
                      val rodsTaught: Boolean, val hydraulics: Boolean, val clutches: Boolean, val rods: List<List<Double>>, val launch: List<Int>, val summary: String,
                      val need: List<String>, val clutchLines: List<String>, val usageLines: List<String>, val checks: List<String>)
data class PdkLive(val t: Long, val mark: Int, val valid: Boolean, val duty: List<Double>, val pos: List<Double>, val stat: List<Int>, val press: List<Double>, val supply: List<Double>,
                   val hss: List<Double>, val eds: List<Double>, val kl30: Double?, val rpm: Int?, val kmh: Double?, val oil: Int?)

/** Everything the PDK screen shows. platform: 0 = Panamera 970 PDK 3000 (all functions), 1 = 991 / 981 / 718, 2 = 918 (faults and teach-in). */
data class PdkState(
    val module: Int = -1, val platform: Int = -1, val key: Boolean = false, val elm: Boolean = false, val demo: Boolean = false,
    val job: String? = null, val progress: Float? = null, val progressText: String = "",
    val faults: List<PdkFault>? = null, val ident: String = "", val learned: PdkLearned? = null,
    val live: PdkLive? = null, val history: List<List<Float>> = emptyList(), val ranges: List<String> = emptyList(),
    val teach: List<PdkTeachStep>? = null, val result: String? = null, val error: String? = null,
    /** The control unit is still in its programming mode after a backup: ignition off for 10 s. */
    val ignitionOff: Boolean = false, val files: List<String> = emptyList())

object PdkParse {
    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
    private fun JSONArray?.doubles(): List<Double> = if (this == null) emptyList() else (0 until length()).map { optDouble(it, 0.0) }
    private fun JSONArray?.ints(): List<Int> = if (this == null) emptyList() else (0 until length()).map { optInt(it) }

    fun faults(o: JSONObject) = o.optJSONArray("faults").objects().map { f ->
        PdkFault(f.optString("code"), f.optString("text"), f.optString("hint"), f.optString("status"), f.optBoolean("present"),
            f.optJSONArray("frames").objects().map { fr -> fr.optJSONArray("items").objects().map { PdkItem(it.optString("name"), it.optString("value"), it.optString("unit")) } }) }
    fun learned(o: JSONObject?): PdkLearned? = if (o == null || o.optString("kind") != "learned") null else PdkLearned(
        o.optString("source"), o.optString("vin"), o.optString("sw"), o.optString("variant"), o.optString("market"), o.optString("part"), o.optString("hardware"), o.optString("programmed"),
        o.optBoolean("rods_taught"), o.optBoolean("hydraulics_learned"), o.optBoolean("clutches_learned"),
        o.optJSONArray("rods").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.optJSONArray(it).doubles() } },
        o.optJSONArray("launch").ints(), o.optString("summary"), o.optJSONArray("need").strings(), o.optJSONArray("clutch").strings(), o.optJSONArray("usage").strings(), o.optJSONArray("checks").strings())
    fun teach(o: JSONObject) = o.optJSONArray("steps").objects().map { s ->
        PdkTeachStep(s.optString("name"), s.optBoolean("ok"), s.optString("status"), s.optJSONArray("conditions").objects().map { PdkCond(it.optBoolean("ok"), it.optString("text")) }) }
    fun live(o: JSONObject) = PdkLive(o.optLong("t"), o.optInt("mark"), o.optBoolean("valid"), o.optJSONArray("duty").doubles(), o.optJSONArray("pos").doubles(), o.optJSONArray("stat").ints(),
        o.optJSONArray("press").doubles(), o.optJSONArray("supply").doubles(), o.optJSONArray("hss").doubles(), o.optJSONArray("eds").doubles(),
        if (o.has("kl30")) o.optDouble("kl30") else null, if (o.has("rpm")) o.optInt("rpm") else null, if (o.has("kmh")) o.optDouble("kmh") else null, if (o.has("oil")) o.optInt("oil") else null)
    fun ranges(o: JSONObject) = o.optJSONArray("ranges").objects().map { "Rod ${it.optInt("rod")}: ${it.optDouble("min_mm")} … ${it.optDouble("max_mm")} mm, duty ${it.optDouble("min_duty")} … ${it.optDouble("max_duty")} %" }
    /** Every file a result names (also in its parts). */
    fun files(o: JSONObject): List<String> = (listOf(o.optString("file")) + o.optJSONArray("parts").objects().map { it.optString("file") } +
        listOf(o.optJSONObject("learned")?.optString("file") ?: "")).filter { it.isNotBlank() }.distinct()
}
