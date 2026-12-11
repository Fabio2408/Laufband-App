package de.fabio.laufband

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Töne und Sprachansagen wie in der Web-App. Ansagen senken laufende Musik kurz ab.
 * Stumm (z. B. im Meeting): keine Töne, keine Stimme.
 */
object Sound {
    enum class Voice(val key: String) { AUS("aus"), MIN5("5min"), KM1("1km") }

    private const val RATE = 44_100

    var muted by mutableStateOf(false)
        private set
    var voice by mutableStateOf(Voice.MIN5)
        private set

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var audio: AudioManager? = null
    private var focus: AudioFocusRequest? = null
    private var speaking = 0
    private var serial = 0
    private val pcm = HashMap<Beep, ShortArray>()
    private var annSlot = 0          // zuletzt angesagte 5-Minuten-Marke
    private var annKm = 0            // zuletzt angesagter Kilometer

    private val speech = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun init(ctx: Context) {
        muted = Hg6.prefs.getBoolean("stumm", false)
        voice = Voice.entries.firstOrNull { it.key == Hg6.prefs.getString("ansagen", null) } ?: Voice.MIN5
        audio = ctx.getSystemService(AudioManager::class.java)
        try {
            tts = TextToSpeech(ctx) { status -> Hg6.scope.launch { onTtsReady(status) } }
        } catch (e: Exception) {
            Hg6.log("Sprachausgabe nicht verfügbar: ${e.message}")
        }
    }

    private fun onTtsReady(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            Hg6.log("Sprachausgabe nicht verfügbar")
            return
        }
        val lang = t.setLanguage(Locale.GERMANY)
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            Hg6.log("Sprachausgabe: Deutsch fehlt, Ansagen in Systemsprache")
        }
        t.setAudioAttributes(speech)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                Hg6.scope.launch { finished() }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                Hg6.scope.launch { finished() }
            }
            override fun onStop(id: String?, interrupted: Boolean) {
                Hg6.scope.launch { finished() }
            }
        })
        ttsReady = true
    }

    private fun finished() {
        speaking = (speaking - 1).coerceAtLeast(0)
        if (speaking == 0) focus?.let { audio?.abandonAudioFocusRequest(it) }
    }

    fun setMuted(on: Boolean) {
        muted = on
        Hg6.prefs.edit().putBoolean("stumm", on).apply()
        if (on) stopSpeech()
        Hg6.status(if (on) "Töne und Ansagen aus" else "Töne und Ansagen an")
    }

    fun setVoice(v: Voice) {
        voice = v
        Hg6.prefs.edit().putString("ansagen", v.key).apply()
        if (v != Voice.AUS) say(if (v == Voice.MIN5) "Ansagen alle 5 Minuten." else "Ansagen jeden Kilometer.")
    }

    private fun stopSpeech() {
        try {
            tts?.stop()
        } catch (e: Exception) { /* egal */ }
        speaking = 0
        focus?.let { audio?.abandonAudioFocusRequest(it) }
    }

    fun say(text: String) {
        Hg6.log("Ansage: $text")
        val t = tts
        if (muted || voice == Voice.AUS || t == null || !ttsReady) return
        try {
            if (speaking == 0) {
                val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(speech)
                    .build()
                focus = f
                audio?.requestAudioFocus(f)
            }
            speaking++
            t.speak(text, TextToSpeech.QUEUE_ADD, null, "hg6-" + serial++)
        } catch (e: Exception) {
            Hg6.log("Ansage fehlgeschlagen: ${e.message}")
        }
    }

    // Kurzer Sinuston mit weichem Ein- und Ausklingen wie in der Web-App
    private fun samples(b: Beep): ShortArray {
        val n = ((b.dur + 0.02) * RATE).toInt()
        val out = ShortArray(n)
        for (i in 0 until n) {
            val t = i / RATE.toDouble()
            val g = when {
                t < 0.01 -> 0.0001 * (0.4 / 0.0001).pow(t / 0.01)
                t < b.dur -> 0.4 * (0.0001 / 0.4).pow((t - 0.01) / (b.dur - 0.01))
                else -> 0.0
            }
            out[i] = (sin(2 * PI * b.freq * t) * g * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    fun beep(kind: Beep) {
        if (muted) return
        try {
            val data = pcm.getOrPut(kind) { samples(kind) }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(data.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(data, 0, data.size)
            track.play()
            Hg6.scope.launch {
                delay((kind.dur * 1000).toLong() + 400)
                track.release()
            }
        } catch (e: Exception) {
            Hg6.log("Ton fehlgeschlagen: ${e.message}")
        }
    }

    // ---------- Ansagen während des Trainings ----------

    fun sync(sec: Double, meters: Double) {
        annSlot = (sec / 300).toInt()
        annKm = (meters / 1000).toInt()
    }

    fun announce(sec: Double, meters: Double, kmh: Double, bpm: Int?, goal: String) {
        val slot = (sec / 300).toInt()
        val km = (meters / 1000).toInt()
        val pulse = if (bpm != null) " Puls $bpm." else ""
        val min = (sec / 60).toInt()
        if (slot > annSlot && voice == Voice.MIN5) {
            say("$min Minuten. ${Programs.distSpeech(meters)}. ${Programs.kmhSpeech(kmh)}.$pulse$goal")
        }
        if (km > annKm && voice == Voice.KM1) {
            say("$km Kilometer. $min Minuten. ${Programs.kmhSpeech(kmh)}.$pulse$goal")
        }
        annSlot = slot
        annKm = km
    }
}
