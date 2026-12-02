package com.owis.diag.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector

/** Friendly presentation of a Porsche control unit: what it is, an icon, and where it sorts in the list. */
data class SystemName(val name: String, val hint: String, val icon: ImageVector, val rank: Int)

object Names {
    private class Rule(val keys: List<String>, val hint: String, val icon: ImageVector, val rank: Int)

    // First match wins; keys are matched against the unit's own (English) name, lower case.
    private val rules = listOf(
        Rule(listOf("dme", "engine", "motor electronics", "motronic"), "Engine management", Icons.Rounded.LocalGasStation, 0),
        Rule(listOf("gear selector", "selector lever", "shift lever"), "Selector lever and shift lock", Icons.Rounded.Tune, 2),
        Rule(listOf("pdk", "transmission", "gearbox", "tiptronic", "transfer box", "all-wheel"), "Gearbox and drivetrain", Icons.Rounded.Settings, 1),
        Rule(listOf("epb", "parking brake"), "Electric parking brake", Icons.Rounded.LocalParking, 4),
        Rule(listOf("psm", "abs", "stability", "brake"), "Brakes and stability control", Icons.Rounded.Album, 3),
        Rule(listOf("pasm", "pdcc", "damper", "suspension", "level", "air spring", "chassis", "roll"), "Suspension and ride height", Icons.Rounded.Height, 5),
        Rule(listOf("rdk", "tyre", "tire", "tpms"), "Tyre pressure monitoring", Icons.Rounded.TireRepair, 6),
        Rule(listOf("steering", "klsm", "column"), "Steering and column switches", Icons.Rounded.DonutLarge, 7),
        Rule(listOf("airbag", "restraint", "belt"), "Airbags and belt tensioners", Icons.Rounded.HealthAndSafety, 8),
        Rule(listOf("instrument", "cluster", "kombi"), "Gauges, warning lights and service display", Icons.Rounded.Speed, 9),
        Rule(listOf("gateway", "network"), "Vehicle network", Icons.Rounded.Hub, 10),
        Rule(listOf("parking assist", "park assist", "parking aid", "camera", "pdc"), "Parking assistance", Icons.Rounded.Sensors, 18),
        Rule(listOf("headlamp", "headlight", "light"), "Lights", Icons.Rounded.Lightbulb, 12),
        Rule(listOf("bke", "climate", "air condition", "a/c", "heater", "hvac", "heating"), "Climate control", Icons.Rounded.AcUnit, 13),
        Rule(listOf("door"), "Door", Icons.Rounded.SensorDoor, 14),
        Rule(listOf("seat"), "Seat", Icons.Rounded.Weekend, 15),
        Rule(listOf("plg", "rear lid", "tailgate", "trunk", "roof", "spoiler", "convertible"), "Rear lid, roof and spoiler", Icons.Rounded.Roofing, 16),
        Rule(listOf("headunit", "pcm", "radio", "navi", "infotainment", "audio", "amplifier", "sound", "telephone", "phone", "tv"), "Infotainment and sound", Icons.Rounded.Speaker, 17),
        Rule(listOf("bcm", "body", "comfort", "central electric", "wiper"), "Body electronics: lights, locks, wipers", Icons.Rounded.DirectionsCar, 11),
        Rule(listOf("battery", "charger", "high-voltage", "hv ", "dc/dc", "dcdc"), "Battery and charging", Icons.Rounded.BatteryChargingFull, 19),
        Rule(listOf("immobil", "key", "access", "kessy", "alarm"), "Access, keys and alarm", Icons.Rounded.Key, 20),
    )

    /** "Airbag (Airbag)" -> "Airbag"; "Instrument cluster (Kombiinstrument)" -> "Instrument cluster": a single-word
     *  parenthetical is the original name or a repeat; a longer one ("PASM (damper control)") explains and stays. */
    fun clean(raw: String): String {
        val m = Regex("""^(.*?)\s*\((.*)\)\s*$""").matchEntire(raw.trim()) ?: return raw.trim()
        val a = m.groupValues[1].trim(); val b = m.groupValues[2].trim()
        return when {
            a.isEmpty() -> b
            a.equals(b, true) || !b.contains(' ') -> a
            else -> raw.trim()
        }
    }

    fun system(raw: String): SystemName {
        val low = raw.lowercase()
        val r = rules.firstOrNull { rule -> rule.keys.any { low.contains(it) } }
        return if (r != null) SystemName(clean(raw), r.hint, r.icon, r.rank) else SystemName(clean(raw), "Control unit", Icons.Rounded.Memory, 50)
    }

    /** Choice labels the database left untranslated ("ja", "nein", "aus" …). */
    private val words = mapOf("ja" to "Yes", "nein" to "No", "ein" to "On", "aus" to "Off", "an" to "On", "aktiv" to "Active",
        "inaktiv" to "Inactive", "nicht aktiv" to "Not active", "vorhanden" to "Fitted", "nicht vorhanden" to "Not fitted",
        "links" to "Left", "rechts" to "Right", "vorne" to "Front", "hinten" to "Rear", "offen" to "Open", "geschlossen" to "Closed",
        "codiert" to "Coded", "nicht codiert" to "Not coded", "gültig" to "Valid", "ungültig" to "Invalid")
    fun choice(label: String): String = words[label.trim().lowercase()] ?: label

    private val nameWords = mapOf("Tag" to "Day", "Jahr" to "Year", "Monat" to "Month", "Stunde" to "Hour", "Minute" to "Minute",
        "Sekunde" to "Second", "Wert" to "Value", "Zähler" to "Counter", "Datum" to "Date", "Uhrzeit" to "Time")
    /** A value or function name for people: "ApplicationSoftwareDate" -> "Application software date", "Tag" -> "Day". */
    fun pretty(raw: String): String {
        val t = raw.trim(); nameWords[t]?.let { return it }
        val hump = Regex("[A-Z]+(?![a-z])|[A-Z][a-z0-9]*|[a-z0-9]+")
        // split only tokens that are CamelCase words ("ShortTermAdjustment", "ControlState"), keep "PSM", "Bank", "ABS"
        val out = t.split(' ').mapIndexed { ti, tok ->
            val parts = hump.findAll(tok).map { it.value }.toList()
            val camel = parts.size >= 2 && parts.joinToString("") == tok && tok.any { it.isLowerCase() } && tok.length >= 8
            if (!camel) tok else parts.mapIndexed { i, w -> if ((ti == 0 && i == 0) || w.length > 1 && w.all { it.isUpperCase() }) w else w.lowercase() }.joinToString(" ")
        }
        return out.joinToString(" ")
    }

    /** "Instrument cluster (Kombiinstrument) · PSM (Stability Management)" -> cleaned unit names. */
    fun units(s: String): String = s.split(" · ").filter { it.isNotBlank() }.joinToString(" · ") { clean(it) }

    /** A fault's headline; codes the data has no text for say so plainly. */
    fun faultText(f: com.owis.diag.data.Fault): String {
        val t = f.text.trim()
        return if (t.isBlank() || t.startsWith("(code not in")) "Fault ${f.code} (no description in the data)" else t
    }

    /** Fault severity as words, matching the pill colours. */
    fun faultState(sev: Int): String = if (sev >= 2) "Happening now" else "Stored"

    fun category(cat: String): Pair<String, ImageVector> = when (cat) {
        "L" -> "Live value" to Icons.Rounded.Speed
        "I" -> "Identification" to Icons.Rounded.Badge
        "A" -> "Actuator test" to Icons.Rounded.PlayCircleOutline
        "R" -> "Routine / basic setting" to Icons.Rounded.Handyman
        "C" -> "Coding (read)" to Icons.Rounded.Code
        "W" -> "Coding / adaptation (write)" to Icons.Rounded.EditNote
        else -> "Function" to Icons.Rounded.Bolt
    }
}
