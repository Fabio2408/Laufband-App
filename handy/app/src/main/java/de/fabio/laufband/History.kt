package de.fabio.laufband

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/** Ein Training im Verlauf; Felder wie in der Web-App, damit Sicherungen in beide Richtungen passen. */
data class Training(
    val id: Long,                  // Startzeit in ms
    val end: Long,
    val sec: Int,
    val m: Int,
    val steps: Int,
    val kcal: Int,
    val hrAvg: Int = 0,
    val hrMax: Int = 0,
    val hrSec: Int = 0,
    val health: Boolean = false,   // schon in Health Connect gespeichert (nur Android)
    val prog: String? = null,      // Programmname, falls ein Programm lief
    val stepsBand: Boolean = false, // Schritte vom Zähler des Bands statt geschätzt
)

/** Trainings lokal auf dem Handy (neueste zuerst). Pulswerte liegen getrennt, je Training. */
class History(private val prefs: SharedPreferences) {
    companion object {
        private const val KEY = "trainings"
        private const val HR_PREFIX = "puls."
        private const val MAX = 500
        private const val DAY = 86_400_000L
    }

    val list = mutableStateListOf<Training>()

    init {
        load()
    }

    fun get(id: Long): Training? = list.firstOrNull { it.id == id }

    fun upsert(t: Training) {
        val i = list.indexOfFirst { it.id == t.id }
        if (i >= 0) {
            if (list[i] == t) return
            list[i] = t
        } else list.add(0, t)
        while (list.size > MAX) removeAt(list.size - 1)
        save()
    }

    fun markSaved(id: Long) {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list[i] = list[i].copy(health = true)
        save()
    }

    fun remove(id: Long) {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        removeAt(i)
        save()
    }

    private fun removeAt(i: Int) {
        val t = list.removeAt(i)
        prefs.edit().remove(HR_PREFIX + t.id).apply()
    }

    // ---------- Pulswerte je Training (für Health Connect) ----------

    fun saveSamples(id: Long, samples: List<Pair<Long, Int>>) {
        if (samples.isEmpty()) return
        val a = JSONArray()
        for ((at, bpm) in samples) {
            a.put((at - id) / 1000)                  // Sekunden seit Start und Wert im Wechsel
            a.put(bpm)
        }
        prefs.edit().putString(HR_PREFIX + id, a.toString()).apply()
    }

    fun samples(id: Long): List<Pair<Long, Int>> {
        val raw = prefs.getString(HR_PREFIX + id, null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Pair<Long, Int>>(a.length() / 2)
            var j = 0
            while (j + 1 < a.length()) {
                out += (id + a.getLong(j) * 1000) to a.getInt(j + 1)
                j += 2
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ---------- Speichern ----------

    private fun toJson(t: Training, withHealth: Boolean): JSONObject {
        val o = JSONObject().put("id", t.id).put("sec", t.sec).put("m", t.m).put("steps", t.steps)
        if (t.end > t.id) o.put("end", t.end)
        if (t.kcal > 0) o.put("kcal", t.kcal)
        if (t.hrSec >= 30) o.put("hrAvg", t.hrAvg).put("hrMax", t.hrMax).put("hrSec", t.hrSec)
        if (!t.prog.isNullOrBlank()) o.put("prog", t.prog)
        if (t.stepsBand) o.put("stepsBand", true)
        if (withHealth && t.health) o.put("health", true)
        return o
    }

    private fun save() {
        val a = JSONArray()
        for (t in list) a.put(toJson(t, withHealth = true))
        prefs.edit().putString(KEY, a.toString()).apply()
    }

    private fun parse(o: JSONObject): Training? {
        val id = o.optLong("id", -1)
        val sec = o.optDouble("sec", -1.0)
        val m = o.optDouble("m", -1.0)
        val steps = o.optDouble("steps", -1.0)
        val latest = System.currentTimeMillis() + DAY
        // Prüfung wie in der Web-App
        if (id < 1_577_836_800_000L || id > latest) return null
        if (sec !in 0.0..86_400.0 || m !in 0.0..500_000.0 || steps !in 0.0..1e6) return null
        val end = o.optLong("end", id)
        if (end < 0 || end > latest) return null
        val kcal = o.optDouble("kcal", 0.0).takeIf { it in 0.0..100_000.0 } ?: 0.0
        val hrAvg = o.optInt("hrAvg", 0)
        val hrMax = o.optInt("hrMax", 0)
        val hrSec = o.optInt("hrSec", 0)
        val hrOk = hrAvg >= 25 && hrMax in 1..250 && hrSec in 1..86_400
        return Training(
            id = id, end = end, sec = sec.toInt(), m = m.toInt(), steps = steps.toInt(), kcal = kcal.toInt(),
            hrAvg = if (hrOk) hrAvg else 0, hrMax = if (hrOk) hrMax else 0, hrSec = if (hrOk) hrSec else 0,
            health = o.optBoolean("health", false),
            prog = o.optString("prog", "").trim().takeIf { it.isNotEmpty() && it.length <= 80 },
            stepsBand = o.optBoolean("stepsBand", false),
        )
    }

    private fun load() {
        val raw = prefs.getString(KEY, null) ?: return
        try {
            val a = JSONArray(raw)
            val items = ArrayList<Training>()
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> parse(o) }?.let { items += it }
            items.sortByDescending { it.id }
            list.addAll(items)
        } catch (e: Exception) {
            // Unlesbare Daten aufheben, nicht stillschweigend überschreiben
            prefs.edit().putString("$KEY.defekt", raw).apply()
            list.clear()
        }
    }

    // ---------- Sicherung (gleiches Format wie die Web-App) ----------

    fun exportJson(): String {
        val a = JSONArray()
        for (t in list) a.put(toJson(t, withHealth = false))
        return JSONObject()
            .put("app", "HG6 Laufband")
            .put("version", 1)
            .put("exportiert", java.time.Instant.now().toString())
            .put("trainings", a)
            .toString(1)
    }

    /** Liest eine Sicherung; liefert alle gültigen Trainings darin oder null, wenn keins lesbar ist. */
    fun parseBackup(text: String): List<Training>? = try {
        val trimmed = text.trim()
        val a = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed).getJSONArray("trainings")
        val out = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o -> parse(o) } }
        out.ifEmpty { null }
    } catch (e: Exception) {
        null
    }

    fun countNew(items: List<Training>): Int = items.count { t -> list.none { it.id == t.id } }

    /** Einlesen: Neue kommen dazu, bei Doppelten zählt das längere; das laufende Training bleibt unberührt. */
    fun merge(items: List<Training>, running: Long?) {
        val known = LinkedHashMap<Long, Training>()
        for (t in list) known[t.id] = t
        for (t in items) {
            if (t.id == running) continue
            val old = known[t.id]
            if (old == null || t.sec > old.sec) known[t.id] = t.copy(health = old?.health ?: t.health)
        }
        list.clear()
        list.addAll(known.values.sortedByDescending { it.id })
        while (list.size > MAX) removeAt(list.size - 1)
        save()
    }
}
