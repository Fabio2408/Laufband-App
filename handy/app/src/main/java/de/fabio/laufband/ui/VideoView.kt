package de.fabio.laufband.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import de.fabio.laufband.Fmt
import de.fabio.laufband.Hg6
import de.fabio.laufband.Prog
import de.fabio.laufband.Pulse
import de.fabio.laufband.Treadmill
import de.fabio.laufband.Video
import de.fabio.laufband.YouTube
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ---------- Player ----------

private const val CHECK_JS = "(function(){var e=document.querySelector('.ytp-error');" +
    "if(e&&e.innerText.trim())return 'Fehler: '+e.innerText.replace(/\\s+/g,' ').slice(0,120);" +
    "return document.querySelector('video')?'Player bereit':'kein Player';})()"

/**
 * Darstellung 4: Das Bild des Videos wird laufend in eine Zeichenfläche über dem Video kopiert.
 * Bilder und Zeichenflächen zeigt das Handy an, nur die Videofläche selbst bleibt dort schwarz.
 */
private const val MIRROR_JS = "(function(){if(window.__hg6m)return 'Spiegel schon an';window.__hg6m=1;" +
    "var v=null,c=null,x=null,last=-1,lastT=0;" +
    "function attach(){var n=document.querySelector('video');if(!n||n===v)return;v=n;last=-1;" +
    "if(c)c.remove();c=document.createElement('canvas');c.id='hg6canvas';" +
    "c.style.cssText='position:absolute;pointer-events:none;left:0;top:0;width:0;height:0';" +
    "v.parentNode.insertBefore(c,v.nextSibling);x=c.getContext('2d');}" +
    "function tick(t){requestAnimationFrame(tick);if(!v||!v.videoWidth||t-lastT<30)return;lastT=t;" +
    "var w=v.videoWidth,h=v.videoHeight;if(c.width!==w||c.height!==h){c.width=w;c.height=h;last=-1;}" +
    "c.style.left=v.offsetLeft+'px';c.style.top=v.offsetTop+'px';" +
    "c.style.width=v.offsetWidth+'px';c.style.height=v.offsetHeight+'px';" +
    "if(v.currentTime===last)return;last=v.currentTime;try{x.drawImage(v,0,0,w,h);}catch(e){}}" +
    "setInterval(attach,1000);attach();requestAnimationFrame(tick);return 'Spiegel an';})()"

/**
 * Ein WebView für die ganze App. Er wandert zwischen Karte und Vollbild, ohne neu zu laden.
 * Darstellung 3 legt ihn als klassisches Android-Element über die Oberfläche statt hinein.
 */
class PlayerHolder(private val ctx: Context) {
    private var web: WebView? = null
    private var applied = 0                      // zuletzt eingestellte Darstellung
    private var owner: Any? = null               // welcher Platzhalter den Player gerade trägt (Darstellung 3)
    private val root: ViewGroup? get() = (ctx as? Activity)?.findViewById(android.R.id.content)

    @SuppressLint("SetJavaScriptEnabled")
    fun get(): WebView = web ?: WebView(ctx).apply {
        setBackgroundColor(android.graphics.Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
            // Links aus dem Player (z. B. „Auf YouTube ansehen“) in der YouTube-App öffnen, nicht hier
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame || request.isRedirect) return false
                if (request.url.path?.startsWith("/embed/") == true) return false
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { /* keine App dafür */ }
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) Hg6.log("Video: Fehler ${error.errorCode} ${error.description}")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) Hg6.log("Video: HTTP ${response.statusCode}")
            }

            // Nach dem Laden einmal nachsehen, ob der Player läuft oder einen Fehler zeigt (fürs Protokoll)
            override fun onPageFinished(view: WebView, url: String?) {
                if (url?.contains("/embed/") != true) return
                if (Video.look == 4) view.evaluateJavascript(MIRROR_JS) { Hg6.log("Video: " + it.trim('"')) }
                if (Video.autoplay) {
                    view.postDelayed({
                        view.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){v.muted=true;v.play();}})()", null)
                    }, 2000)
                }
                view.postDelayed({
                    try {
                        view.evaluateJavascript(CHECK_JS) { Hg6.log("Video: " + it.trim('"')) }
                    } catch (e: Exception) { /* Player schon weg */ }
                }, 5000)
            }
        }
    }.also {
        web = it
        Video.player = it
        WebView.getCurrentWebViewPackage()?.let { p -> Hg6.log("Video: WebView ${p.versionName}") }
    }

    /** Video laden, wenn es noch nicht geladen ist. */
    fun show(w: WebView, link: YouTube.Link?, look: Int) {
        // 1: eigene Grafikebene. 2: direkt und durchsichtig. 3: klassisches Element über der Oberfläche.
        // 4: wie 2, dazu wird das Bild in eine Zeichenfläche kopiert.
        if (applied != look) {
            applied = look
            w.setLayerType(if (look == 1) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE, null)
            w.setBackgroundColor(
                if (look == 2 || look == 4) android.graphics.Color.TRANSPARENT else android.graphics.Color.BLACK,
            )
            w.tag = null                                 // neu laden, damit das Video die neue Darstellung nutzt
        }
        val url = link?.let { YouTube.embedUrl(it) }
        if (w.tag == url) return
        w.tag = url
        // Der Player läuft direkt, nicht in einem Rahmen. YouTube verlangt dafür einen Referer.
        if (url != null) w.loadUrl(url, mapOf("Referer" to YouTube.ORIGIN + "/"))
        else w.loadUrl("about:blank")
    }

    /** Darstellung 3: Player über den Platzhalter legen, auf den sichtbaren Teil zugeschnitten. */
    fun place(token: Any, c: LayoutCoordinates) {
        val r = root ?: return
        val w = get()
        owner = token
        val width = c.size.width
        val height = c.size.height
        if (w.parent !== r) {
            (w.parent as? ViewGroup)?.removeView(w)
            r.addView(w, FrameLayout.LayoutParams(width, height))
        } else if (w.layoutParams.width != width || w.layoutParams.height != height) {
            w.layoutParams = FrameLayout.LayoutParams(width, height)
        }
        val pos = c.positionInWindow()
        val at = IntArray(2)
        r.getLocationInWindow(at)
        w.translationX = pos.x - at[0]
        w.translationY = pos.y - at[1]
        val vis = c.boundsInWindow()
        val clip = Rect(
            (vis.left - pos.x).roundToInt(), (vis.top - pos.y).roundToInt(),
            (vis.right - pos.x).roundToInt(), (vis.bottom - pos.y).roundToInt(),
        )
        if (clip.isEmpty) {
            w.visibility = View.INVISIBLE
        } else {
            w.visibility = View.VISIBLE
            w.clipBounds = clip
        }
    }

    /** Darstellung 3: Platzhalter verschwindet, Player aus der Oberfläche nehmen. */
    fun unplace(token: Any) {
        if (owner !== token) return
        owner = null
        val w = web ?: return
        if (w.parent === root) root?.removeView(w)
        w.clipBounds = null
        w.translationX = 0f
        w.translationY = 0f
        w.visibility = View.VISIBLE
    }

    fun destroy() {
        web?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
        web = null
        Video.player = null
    }
}

@Composable
fun PlayerView(holder: PlayerHolder, modifier: Modifier) {
    if (Video.look == 3) {
        val token = remember { Any() }
        val link = Video.link
        Box(modifier.background(Color.Black).onGloballyPositioned { holder.place(token, it) })
        LaunchedEffect(link) { holder.show(holder.get(), link, 3) }
        DisposableEffect(token) { onDispose { holder.unplace(token) } }
        return
    }
    AndroidView(
        factory = { holder.get().also { (it.parent as? ViewGroup)?.removeView(it) } },
        modifier = modifier,
        update = { holder.show(it, Video.link, Video.look) },
    )
}

/** Über den seitlichen Rand hinaus bis an den Bildschirmrand (`margin: 0 -14px`). */
private fun Modifier.bleed(by: Dp) = layout { measurable, constraints ->
    val extra = (by * 2).roundToPx()
    val p = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, p.height) { p.place(-by.roundToPx(), 0) }
}

/** Countdown-Farben der Tempo-Anzeige im Video-Modus (`.counting`). */
private fun countColor(n: String) = when (n) {
    "3" -> Color(0xFFFF4B3E)
    "2" -> Color(0xFFFF8A1F)
    "1" -> Color(0xFFFFD21F)
    else -> Color(0xFF3DDC6A)
}

@Composable
private fun SpeedText(size: TextUnit) {
    val t = Hg6.treadmill
    val count = t.countShown
    if (count.isNotEmpty()) {
        Text(
            count, fontSize = size, color = countColor(count), lineHeight = size * 1.1f,
            style = TextStyle(fontFamily = CountFont, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic),
        )
    } else {
        Text(Fmt.kmh(t.actual), fontSize = size, fontWeight = FontWeight.Bold, lineHeight = size * 1.1f)
    }
}

// ---------- Video-Karte ----------

/** Video-Modus wie `#videoCard`: Player, Tempo mit −/+, Link-Auswahl. */
@Composable
fun VideoCard(player: @Composable (Modifier) -> Unit) {
    val t = Hg6.treadmill
    val now = Hg6.clock
    val move = t.ready && t.running(now)
    val current = t.current(now)
    val link = Video.link
    val width = LocalConfiguration.current.screenWidthDp
    val screenH = max(200f, min(width, 440) * 9f / 16f).dp
    val ctx = LocalContext.current
    Column {
        Box(Modifier.bleed(14.dp).height(screenH).background(Color.Black), contentAlignment = Alignment.Center) {
            if (link != null && !Video.full) player(Modifier.fillMaxSize())
            else if (link == null) {
                Muted(
                    "Tippe in YouTube auf Teilen und dann auf HG6 Laufband. Oder kopiere den Link und füge ihn hier ein.",
                    Modifier.padding(horizontal = 28.dp), align = TextAlign.Center,
                )
            }
        }
        Card(Modifier.padding(top = 10.dp), padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RoundStep("−", 56.dp, 27.2.sp, enabled = move && current > t.minKmh) { t.change(-Hg6.STEP) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    SpeedText(35.2.sp)
                    Muted("km/h, Ziel ${Fmt.kmh(t.target)}")
                }
                RoundStep("+", 56.dp, 27.2.sp, enabled = move && current < t.maxKmh) { t.change(Hg6.STEP) }
            }
        }
        if (link != null) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Vollbild", Modifier.weight(1f)) { Video.enterFull() }
                Pill("Anderes Video", Modifier.weight(1f)) { Video.other() }
            }
            Text(
                "Bild bleibt schwarz? Darstellung ${Video.look % Video.LOOKS + 1} probieren",
                Modifier.fillMaxWidth().clickable { Video.switchLook() }.padding(top = 10.dp, bottom = 4.dp),
                fontSize = 12.8.sp, color = C.muted, textAlign = TextAlign.Center,
            )
        }
        if (Video.pickerShown) {
            var text by remember { mutableStateOf("") }
            val load = {
                Video.open(text)
                if (Video.error == null) text = ""
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Link einfügen", Modifier.weight(1f)) {
                    val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
                    val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
                    if (pasted.isNullOrBlank()) Video.error = "In der Zwischenablage ist kein Link. Kopiere ihn in YouTube über Teilen und „Link kopieren“."
                    else Video.open(pasted)
                }
                Pill("YouTube öffnen", Modifier.weight(1f)) { openYouTube(ctx) }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LinkField(text, { text = it }, Modifier.weight(1f), onGo = load)
                Pill("Laden", onClick = load)
            }
            if (Video.lastShown) {
                Pill("Letztes Video laden", Modifier.fillMaxWidth().padding(top = 10.dp)) { Video.open(Video.last()) }
            }
        }
        Video.error?.let {
            Text(it, Modifier.padding(start = 10.dp, end = 10.dp, top = 10.dp), color = C.warn, fontSize = 13.6.sp)
        }
    }
}

/** Eingabefeld wie `.row input`: Pille mit Rahmen. */
@Composable
private fun LinkField(value: String, onChange: (String) -> Unit, modifier: Modifier, onGo: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        singleLine = true,
        textStyle = TextStyle(fontFamily = Sans, fontSize = 14.4.sp, color = C.text),
        cursorBrush = SolidColor(C.cyan),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        decorationBox = { inner ->
            Box(
                Modifier
                    .clip(shape)
                    .background(C.card)
                    .border(1.dp, C.line, shape)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text("oder Link hier eintippen", fontSize = 14.4.sp, color = C.muted, maxLines = 1)
                inner()
            }
        },
    )
}

private fun openYouTube(ctx: Context) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Hg6.status("YouTube lässt sich nicht öffnen", true)
    }
}

// ---------- Vollbild ----------

/** Vollbild quer: Video oben, darunter eine Leiste mit Werten, −/+ und Start/Stopp (`.stage.full`). */
@Composable
fun FullPlayer(player: @Composable (Modifier) -> Unit) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth()) { player(Modifier.fillMaxSize()) }
        FullBar(landscape)
    }
}

@Composable
private fun FullBar(landscape: Boolean) {
    val t = Hg6.treadmill
    val now = Hg6.clock
    val live = Hg6.live
    val on = t.ready
    val belt = if (on) t.belt(now) else null
    val showStart = belt == Treadmill.Belt.IDLE || belt == Treadmill.Belt.UNKNOWN
    val showStop = belt == Treadmill.Belt.MOVING || belt == Treadmill.Belt.UNKNOWN
    val showClear = live.sec > 0 && (belt == Treadmill.Belt.IDLE || !on)
    val armed = rememberArmed(listOf(on, showStart, showStop, showClear, true).joinToString())
    val move = on && t.running(now)
    val current = t.current(now)
    val card = Prog.card
    val p = Hg6.pulse

    val values: @Composable (Modifier) -> Unit = { m ->
        Row(m, horizontalArrangement = if (landscape) Arrangement.spacedBy(22.dp) else Arrangement.SpaceBetween) {
            BarValue("Zeit") { BarText(Fmt.clock(live.sec)) }
            BarValue("km/h") { SpeedText(20.8.sp) }
            BarValue("Strecke") { BarText(Fmt.distance(live.meters)) }
            BarValue("kcal") { BarText(String.format(Locale.GERMANY, "%,d", live.kcal.roundToInt())) }
            if (p.conn == Pulse.Conn.READY) BarValue("Puls") { BarText(p.fresh(now)?.toString() ?: "–") }
            if (card != null) {
                BarValue(card.fsPhase) {
                    BarText(card.fsLeft, color = if (card.dir > 0) C.green else if (card.dir < 0) C.warn else C.text)
                }
            }
        }
    }
    val buttons: @Composable (Modifier) -> Unit = { m ->
        Row(m, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            BarRound("−", enabled = move && current > t.minKmh) { t.change(-Hg6.STEP) }
            BarRound("+", enabled = move && current < t.maxKmh) { t.change(Hg6.STEP) }
            val wide = if (landscape) Modifier.widthIn(min = 130.dp).height(48.dp) else Modifier.weight(1f).height(48.dp)
            if (showStart) {
                Pill(if (live.sec > 0) "Fortsetzen" else "Start", wide, padding = PaddingValues(horizontal = 20.dp), enabled = armed) { t.start() }
            }
            if (showStop) {
                Pill("Stopp", wide, color = C.stop, textColor = Color.White, padding = PaddingValues(horizontal = 20.dp)) { t.stop() }
            }
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(C.card)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (landscape) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                BarRound("×") { Video.exitFull() }
                values(Modifier.weight(1f).padding(horizontal = 8.dp))
                buttons(Modifier)
            }
        } else {
            values(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                BarRound("×") { Video.exitFull() }
                buttons(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun BarValue(label: String, value: @Composable () -> Unit) {
    Column {
        value()
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = C.muted, maxLines = 1)
    }
}

@Composable
private fun BarText(text: String, color: Color = C.text) {
    Text(text, fontSize = 20.8.sp, fontWeight = FontWeight.Bold, color = color, lineHeight = 25.sp, maxLines = 1)
}

@Composable
private fun BarRound(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Pill(text, Modifier.size(48.dp), fontSize = 24.sp, padding = PaddingValues(0.dp), enabled = enabled, onClick = onClick)
}
