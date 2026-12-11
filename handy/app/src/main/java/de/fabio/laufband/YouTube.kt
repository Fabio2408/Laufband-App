package de.fabio.laufband

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** YouTube-Links prüfen und in eine Player-Adresse umwandeln, wie in der Web-App. */
object YouTube {
    /** Herkunft der Player-Seite. YouTube verlangt eine; es ist dieselbe wie die der Web-App. */
    const val ORIGIN = "https://fabio2408.github.io"

    data class Link(val id: String?, val list: String?, val start: Int)

    private val FIND = Regex(
        """(?<![\w.-])(?:https?://)?(?:[a-z-]+\.)*(?:youtube(?:-nocookie)?\.com|youtu\.be)/\S+""",
        RegexOption.IGNORE_CASE,
    )
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val LIST = Regex("^[A-Za-z0-9_-]{10,}$")
    private val TIME = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s?)?$")

    private fun query(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in raw.split('&')) {
            if (part.isEmpty()) continue
            val k = part.substringBefore('=')
            val v = if ('=' in part) part.substringAfter('=') else ""
            val key = URLDecoder.decode(k, "UTF-8")
            if (key !in out) out[key] = URLDecoder.decode(v, "UTF-8")
        }
        return out
    }

    /** Nur geprüfte Kennungen gelangen in die Player-Adresse. */
    fun parse(text: String?): Link? {
        val found = FIND.find(text ?: return null)?.value ?: return null
        val uri = try {
            URI(if (Regex("^https?:", RegexOption.IGNORE_CASE).containsMatchIn(found)) found else "https://$found")
        } catch (e: Exception) {
            return null
        }
        val host = (uri.host ?: return null).lowercase().replace(Regex("^(www|m|music)\\."), "")
        val path = uri.rawPath ?: ""
        val q = try {
            query(uri.rawQuery)
        } catch (e: Exception) {
            return null
        }
        var id: String? = null
        if (host == "youtu.be") {
            id = path.split('/').getOrNull(1)
        } else if (host == "youtube.com" || host == "youtube-nocookie.com") {
            val parts = path.split('/')
            val kind = parts.getOrNull(1)
            if (kind == "watch") id = q["v"]
            else if (kind in listOf("shorts", "live", "embed")) id = parts.getOrNull(2)
        } else return null
        if (!ID.matches(id ?: "") || id == "videoseries") id = null
        var list = q["list"]
        // „Mix“-Listen (RD…) lassen sich nicht einbetten
        if (!LIST.matches(list ?: "") || list!!.startsWith("RD")) list = null
        val t = TIME.find(q["t"] ?: q["start"] ?: "")
        val start = if (t != null) {
            (t.groupValues[1].toIntOrNull() ?: 0) * 3600 + (t.groupValues[2].toIntOrNull() ?: 0) * 60 +
                (t.groupValues[3].toIntOrNull() ?: 0)
        } else 0
        return if (id != null || list != null) Link(id, list, start) else null
    }

    fun embedUrl(v: Link): String {
        val q = linkedMapOf("playsinline" to "1", "fs" to "0", "rel" to "0", "enablejsapi" to "1", "origin" to ORIGIN)
        if (v.start > 0) q["start"] = v.start.toString()
        v.list?.let { q["list"] = it }
        return "https://www.youtube.com/embed/" + (v.id ?: "videoseries") + "?" +
            q.entries.joinToString("&") { it.key + "=" + URLEncoder.encode(it.value, "UTF-8") }
    }

    /**
     * Kleine Seite mit dem eingebetteten Player; als Herkunft dient [ORIGIN].
     * Meldungen des Players (bereit, Fehlercode) landen über die Konsole im Protokoll der App.
     */
    fun page(v: Link): String = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{position:absolute;inset:0;width:100%;height:100%;border:0}
p{position:absolute;top:50%;width:100%;margin:-9px 0 0;text-align:center;color:#a9adb6;font:14px sans-serif}</style>
</head><body><p>Video lädt …</p><iframe src="${embedUrl(v).replace("&", "&amp;")}" title="YouTube-Video" allow="autoplay; encrypted-media" referrerpolicy="strict-origin-when-cross-origin"></iframe>
<script>
var f=document.querySelector('iframe');
f.addEventListener('load',function(){console.log('HG6 Player geladen '+innerWidth+'x'+innerHeight);
f.contentWindow.postMessage(JSON.stringify({event:'listening',id:1,channel:'widget'}),'https://www.youtube.com');});
addEventListener('message',function(e){if(e.origin.indexOf('youtube')<0)return;var d=String(e.data);
if(d.indexOf('onReady')>=0||d.indexOf('onError')>=0)console.log('HG6 YouTube '+d.slice(0,120));});
</script></body></html>"""
}
