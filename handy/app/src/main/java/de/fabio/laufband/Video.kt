package de.fabio.laufband

import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Video-Modus: YouTube-Video statt Tacho, wie in der Web-App. */
object Video {
    private const val KEY = "video"
    private const val PAUSE_JS = "(function(){var v=document.querySelector('video');if(v)v.pause();})()"
    // Fürs Protokoll: Werden Bilder dekodiert, und haben sie Inhalt, obwohl die Anzeige schwarz bleibt?
    private const val STATS_JS = "(function(){var v=document.querySelector('video');if(!v)return 'kein Video';" +
        "var q=v.getVideoPlaybackQuality?v.getVideoPlaybackQuality():null,h='';" +
        "try{var c=document.createElement('canvas');c.width=16;c.height=16;var x=c.getContext('2d');" +
        "x.drawImage(v,0,0,16,16);var d=x.getImageData(0,0,16,16).data,s=0;" +
        "for(var i=0;i<d.length;i+=4)s+=d[i]+d[i+1]+d[i+2];h=', Helligkeit '+Math.round(s/768);}catch(e){h=', Helligkeit ?';}" +
        "return v.videoWidth+'x'+v.videoHeight+(v.paused?', pausiert':', läuft')+(q?', '+q.totalVideoFrames+' Bilder':'')+h" +
        "+(document.getElementById('hg6canvas')?', Spiegel':'');})()"

    var mode by mutableStateOf(false)
        private set
    var full by mutableStateOf(false)
        private set
    var link by mutableStateOf<YouTube.Link?>(null)
        private set
    var pickerShown by mutableStateOf(true)
        private set
    var lastShown by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    /** Zählt geteilte Links, damit die App zum Training wechselt. */
    var shared by mutableIntStateOf(0)
        private set

    /** Der Player, sobald die Oberfläche ihn angelegt hat. */
    var player: WebView? = null

    private var lastStats = ""

    /**
     * Zustand des Videos ins Protokoll (Auflösung, läuft/pausiert, Spiegel), nur wenn er sich ändert.
     * Bildzahl und Helligkeit stehen dabei, lösen aber allein keinen neuen Eintrag aus.
     */
    fun stats() {
        try {
            player?.evaluateJavascript(STATS_JS) {
                val s = it.trim('"')
                val key = s.replace(Regex(", \\d+ Bilder|, Helligkeit [\\d?]+"), "")
                if (key != lastStats && s != "null") {
                    lastStats = key
                    Hg6.log("Video: $s")
                }
            }
        } catch (e: Exception) { /* Player noch nicht bereit */ }
    }

    fun last(): String? = Hg6.prefs.getString(KEY, null)

    fun useVideo(on: Boolean) {
        if (!on) {
            pause()
            exitFull()
        }
        mode = on
        Prog.close()
        lastShown = YouTube.parse(last()) != null
    }

    fun open(text: String?) {
        val v = YouTube.parse(text)
        if (v == null) {
            error = "Das ist kein Link zu einem YouTube-Video oder einer öffentlichen Playlist."
            return
        }
        error = null
        link = v
        pickerShown = false
        Hg6.prefs.edit().putString(KEY, text).apply()
    }

    /** „Anderes Video“: Auswahl ein- oder ausblenden, Video anhalten. */
    fun other() {
        pause()
        pickerShown = !pickerShown
        lastShown = false
    }

    fun pause() {
        try {
            player?.evaluateJavascript(PAUSE_JS, null)
        } catch (e: Exception) { /* Player noch nicht bereit */ }
    }

    fun enterFull() {
        if (link != null) full = true
    }

    fun exitFull() {
        full = false
    }

    /** Aus YouTube geteilt: Video-Modus an und Link laden. */
    fun share(text: String) {
        shared++
        useVideo(true)
        open(text)
    }
}
