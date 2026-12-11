package de.fabio.laufband

import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Video-Modus: YouTube-Video statt Tacho, wie in der Web-App. */
object Video {
    private const val KEY = "video"
    private const val PAUSE_JS = "(function(){var f=document.querySelector('iframe');" +
        "if(f)f.contentWindow.postMessage('{\"event\":\"command\",\"func\":\"pauseVideo\",\"args\":[]}'," +
        "'https://www.youtube.com');})()"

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
