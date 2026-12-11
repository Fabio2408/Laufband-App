package de.fabio.laufband

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/** Ein abgeschlossenes oder laufendes Training im Verlauf. */
data class Training(
    val id: Long,                  // Startzeit in ms
    val end: Long,
    val sec: Int,
    val m: Int,
    val steps: Int,
    val kcal: Int,
    val hrAvg: Int,
    val hrMax: Int,
    val health: Boolean,           // schon in Health Connect gespeichert
    val hr: List<Pair<Long, Int>> = emptyList(),
)

/** Trainings lokal auf dem Handy speichern (neueste zuerst). */
class History(private val prefs: SharedPreferences) {
    companion object {
        private const val KEY = "trainings"
        private const val MAX = 300
    }

    val list = mutableStateListOf<Training>()

    init {
        load()
    }

    fun get(id: Long): Training? = list.firstOrNull { it.id == id }

    fun upsert(t: Training) {
        val i = list.indexOfFirst { it.id == t.id }
        if (i >= 0) list[i] = t else list.add(0, t)
        while (list.size > MAX) list.removeAt(list.size - 1)
        save()
    }

    fun markSaved(id: Long) {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list[i] = list[i].copy(health = true)
        save()
    }

    fun remove(id: Long) {
        list.removeAll { it.id == id }
        save()
    }

    private fun save() {
        val a = JSONArray()
        for (t in list) {
            val o = JSONObject()
                .put("id", t.id).put("end", t.end).put("sec", t.sec).put("m", t.m)
                .put("steps", t.steps).put("kcal", t.kcal).put("hrAvg", t.hrAvg).put("hrMax", t.hrMax)
                .put("health", t.health)
            if (t.hr.isNotEmpty()) {
                // Puls kompakt: Sekunden seit Start und Wert im Wechsel
                val hr = JSONArray()
                for ((at, bpm) in t.hr) {
                    hr.put((at - t.id) / 1000)
                    hr.put(bpm)
                }
                o.put("hr", hr)
            }
            a.put(o)
        }
        prefs.edit().putString(KEY, a.toString()).apply()
    }

    private fun load() {
        val raw = prefs.getString(KEY, null) ?: return
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val id = o.getLong("id")
                val hr = ArrayList<Pair<Long, Int>>()
                o.optJSONArray("hr")?.let { h ->
                    var j = 0
                    while (j + 1 < h.length()) {
                        hr += (id + h.getLong(j) * 1000) to h.getInt(j + 1)
                        j += 2
                    }
                }
                list += Training(
                    id = id,
                    end = o.optLong("end", id),
                    sec = o.optInt("sec"),
                    m = o.optInt("m"),
                    steps = o.optInt("steps"),
                    kcal = o.optInt("kcal"),
                    hrAvg = o.optInt("hrAvg"),
                    hrMax = o.optInt("hrMax"),
                    health = o.optBoolean("health"),
                    hr = hr,
                )
            }
        } catch (e: Exception) {
            // Unlesbare Daten aufheben, nicht stillschweigend überschreiben
            prefs.edit().putString("$KEY.defekt", raw).apply()
            list.clear()
        }
    }
}
