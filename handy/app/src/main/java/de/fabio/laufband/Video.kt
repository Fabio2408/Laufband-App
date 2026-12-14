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
    // Fürs Protokoll: Werden Bilder dekodiert, obwohl die Anzeige schwarz bleibt?
    private const val STATS_JS = "(function(){var v=document.querySelector('video');if(!v)return 'kein Video';" +
        "var q=v.getVideoPlaybackQuality?v.getVideoPlaybackQuality():null;" +
        "return v.videoWidth+'x'+v.videoHeight+(v.paused?', pausiert':', läuft')+(q?', '+q.totalVideoFrames+' Bilder':'');})()"
    private const val LOOK_KEY = "video.darstellung"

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

    /**
     * Darstellung des Players. 1: eigene Grafikebene (Standard). 2: direkt, mit durchsichtigem Hintergrund.
     * Auf manchen Geräten bleibt das Bild in einer der beiden schwarz, während der Ton läuft.
     */
    var look by mutableIntStateOf(1)
        private set
    private var lastStats = ""

    fun init() {
        look = Hg6.prefs.getInt(LOOK_KEY, 1).takeIf { it in 1..2 } ?: 1
    }

    fun switchLook() {
        look = if (look == 1) 2 else 1
        Hg6.prefs.edit().putInt(LOOK_KEY, look).apply()
        Hg6.log("Video: Darstellung $look")
        Hg6.status("Video-Darstellung $look. Bitte das Video neu starten.")
    }

    /** Zustand des Videos ins Protokoll, nur wenn er sich geändert hat. */
    fun stats() {
        try {
            player?.evaluateJavascript(STATS_JS) {
                val s = it.trim('"')
                if (s != lastStats && s != "null") {
                    lastStats = s
                    Hg6.log("Video: $s (Darstellung $look)")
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
