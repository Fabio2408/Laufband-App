package de.fabio.laufband.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import de.fabio.laufband.Hg6
import de.fabio.laufband.Pulse
import de.fabio.laufband.Sound
import de.fabio.laufband.Treadmill
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// ---------- Kopfzeile ----------

/** „HG6“ links, rechts Puls-Taste (sobald eine Pulsquelle bekannt ist) und Verbindungs-Chip. */
@Composable
fun Header(onPulse: () -> Unit, onBand: () -> Unit) {
    val t = Hg6.treadmill
    val p = Hg6.pulse
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("HG6", fontSize = 24.8.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val muted = Sound.muted
            val tone = if (muted) C.warn else C.muted
            Box(
                Modifier
                    .size(34.dp, 30.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .border(1.dp, if (muted) C.warn else C.line, RoundedCornerShape(percent = 50))
                    .background(C.glass5)
                    .clickable { Sound.setMuted(!muted) },
                contentAlignment = Alignment.Center,
            ) {
                SoundIcon(muted, tone, 18.dp)
            }
            if (p.known || p.conn != Pulse.Conn.OFF) {
                val on = p.conn == Pulse.Conn.READY
                val bpm = p.fresh(Hg6.clock.coerceAtLeast(p.bpmAt))
                val lit = on && bpm != null
                Row(
                    Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .border(1.dp, C.line, RoundedCornerShape(percent = 50))
                        .background(C.glass5)
                        .clickable(onClick = onPulse)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HeartIcon(if (lit) Color(0xFFFF4B5C) else Color(0xFF6B707B), 14.dp)
                    Text(
                        when {
                            on -> bpm?.toString() ?: "–"
                            p.conn != Pulse.Conn.OFF -> "…"
                            else -> "Puls"
                        },
                        fontSize = 12.8.sp,
                        fontWeight = if (lit) FontWeight.Bold else FontWeight.Medium,
                        color = if (lit) C.text else C.muted,
                    )
                }
            }
            val on = t.ready
            Row(
                Modifier
                    .clip(RoundedCornerShape(percent = 50))
                    .border(1.dp, C.line, RoundedCornerShape(percent = 50))
                    .background(C.glass5)
                    .clickable(onClick = onBand)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (on) Color(0xFF4BE031) else C.muted))
                Text(
                    when {
                        on -> "Verbunden"
                        t.conn == Treadmill.Conn.RECONNECTING -> "Verbinde neu …"
                        t.conn != Treadmill.Conn.OFF -> "Verbinde …"
                        else -> "Getrennt"
                    },
                    fontSize = 12.8.sp, fontWeight = FontWeight.Medium, color = if (on) C.text else C.muted,
                )
            }
        }
    }
}

/** Statuszeile unter dem Kopf (`#status`), Warnungen in Orange. */
@Composable
fun StatusLine() {
    val s = Hg6.status
    val alert = s?.error == true
    Text(
        s?.text ?: "",
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp).heightIn(min = 16.6.dp),
        fontSize = if (alert) 14.4.sp else 12.8.sp,
        color = if (alert) C.warn else C.muted,
        lineHeight = if (alert) 19.sp else 17.sp,
    )
}

// ---------- Große Tasten unten ----------

/** Sperre gegen Doppeltipp: Wechselt die Belegung der Tasten, sind sie 1,2 s gesperrt (Stopp nie). */
@Composable
fun rememberArmed(layoutKey: String): Boolean {
    var armed by remember { mutableStateOf(true) }
    var lastKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(layoutKey) {
        if (lastKey != null && lastKey != layoutKey) {
            armed = false
            delay(1200)
        }
        lastKey = layoutKey
        armed = true
    }
    return armed
}

/**
 * Wie `.actions` der Web-App: Verbinden, Start/Fortsetzen (grau), Stopp/Beenden (rot).
 * Wechselt die Belegung, sind Start und Beenden 1,2 s gesperrt; Stopp nie.
 */
@Composable
fun ActionBar(modifier: Modifier, onConnect: () -> Unit) {
    val t = Hg6.treadmill
    val live = Hg6.live
    val on = t.ready
    val belt = if (on) t.belt(Hg6.clock) else null
    val showStart = belt == Treadmill.Belt.IDLE || belt == Treadmill.Belt.UNKNOWN
    val showStop = belt == Treadmill.Belt.MOVING || belt == Treadmill.Belt.UNKNOWN
    val showClear = live.sec > 0 && (belt == Treadmill.Belt.IDLE || !on)
    val armed = rememberArmed(listOf(on, showStart, showStop, showClear).joinToString())
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.18f to Color(0xF5221E19), 1f to Color(0xF5221E19)))
            .padding(start = 28.dp, end = 28.dp, top = 14.dp, bottom = 88.dp + bottom),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val big = Modifier.weight(1f).height(58.dp)
            val pad = PaddingValues(0.dp)
            if (!on) {
                Pill("Verbinden", big, fontSize = 17.6.sp, padding = pad, enabled = t.conn == Treadmill.Conn.OFF, onClick = onConnect)
            }
            if (showStart) {
                Pill(if (live.sec > 0) "Fortsetzen" else "Start", big, fontSize = 17.6.sp, padding = pad, enabled = armed) { t.start() }
            }
            if (showStop) {
                Pill("Stopp", big, color = C.stop, textColor = Color.White, fontSize = 17.6.sp, padding = pad) { t.stop() }
            }
            if (showClear) {
                Pill("Beenden", big, color = C.stop, textColor = Color.White, fontSize = 17.6.sp, padding = pad, enabled = armed) {
                    Hg6.endTraining()
                }
            }
        }
    }
}

// ---------- Navigation ----------

/** Schwebende Leiste (`nav`): Training, Verlauf, Profil. Läuft das Band, bleibt es beim Training. */
@Composable
fun NavBar(modifier: Modifier, tab: Int, locked: Boolean, onTab: (Int) -> Unit) {
    val width = min(330, LocalConfiguration.current.screenWidthDp - 56).dp
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Row(
        modifier
            .padding(bottom = 12.dp + bottom)
            .width(width)
            .height(66.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(Color(0xE626272D))
            .border(1.dp, C.line, RoundedCornerShape(percent = 50))
            .padding(5.dp),
    ) {
        val items = listOf(Triple(Nav.TRAIN, "Training", 0), Triple(Nav.HISTORY, "Verlauf", 1), Triple(Nav.PROFILE, "Profil", 2))
        for ((icon, label, i) in items) {
            val current = tab == i
            val enabled = i == 0 || !locked
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .alpha(if (enabled) 1f else 0.4f)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (current) C.glass13 else Color.Transparent)
                    .clickable(enabled = enabled) { onTab(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                NavIcon(icon, C.text, current)
                Text(label, fontSize = 11.5.sp, fontWeight = if (current) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

// ---------- Start-Countdown ----------

/** Farbverlauf in CSS-Winkel (0° = nach oben, 90° = nach rechts), passend zur Fläche. */
private class AngleGradient(private val deg: Float, private val stops: List<Pair<Float, Color>>) : ShaderBrush() {
    override fun createShader(size: Size): Shader {
        val a = Math.toRadians(deg.toDouble())
        val dx = sin(a).toFloat()
        val dy = -cos(a).toFloat()
        val half = (abs(size.width * dx) + abs(size.height * dy)) / 2f
        val c = Offset(size.width / 2f, size.height / 2f)
        return LinearGradientShader(
            from = Offset(c.x - dx * half, c.y - dy * half),
            to = Offset(c.x + dx * half, c.y + dy * half),
            colors = stops.map { it.second },
            colorStops = stops.map { it.first },
        )
    }
}

private data class CountLook(val c1: Color, val c2: Color, val glow: Color)

private fun lookOf(n: String) = when (n) {
    "3" -> CountLook(Color(0xFFFF7A63), Color(0xFFE8141E), Color(0x8CFF2D2D))
    "2" -> CountLook(Color(0xFFFFC061), Color(0xFFFF6A00), Color(0x8CFF7D00))
    "1" -> CountLook(Color(0xFFFFF59A), Color(0xFFFFC300), Color(0x73FFD200))
    else -> CountLook(Color(0xFFC4FF72), Color(0xFF16C75A), Color(0x8C3CE15F))
}

// Zwei diagonale Schnitte wie auf dem Zifferblatt (Maske der Web-App)
private val cutStops = listOf(
    0f to Color.Transparent, 0.47f to Color.Transparent, 0.47f to Color.Black, 0.505f to Color.Black,
    0.505f to Color.Transparent, 0.63f to Color.Transparent, 0.63f to Color.Black, 0.644f to Color.Black,
    0.644f to Color.Transparent, 1f to Color.Transparent,
)

/** 3 – 2 – 1 – GO über dem Tacho, ab der Startmeldung des Bands. Der Bereich der Stopp-Taste bleibt frei. */
@Composable
fun Countdown(modifier: Modifier) {
    val text = Hg6.treadmill.countShown
    if (text.isEmpty()) return

    val look = lookOf(text)
    val width = LocalConfiguration.current.screenWidthDp
    val px = if (text == "GO") min(width * 0.58f, 256f) else min(width * 0.88f, 384f)
    val size = with(LocalDensity.current) { px.dp.toSp() }
    val glowPx = with(LocalDensity.current) { 28.dp.toPx() }
    val slam = remember(text) { Animatable(0f) }
    LaunchedEffect(text) { slam.animateTo(1f, tween(200, easing = CubicBezierEasing(0.15f, 0.9f, 0.25f, 1f))) }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier
            .fillMaxSize()
            .padding(bottom = 160.dp + bottom)
            .background(Color(0xDB060A14))
            .background(
                object : ShaderBrush() {
                    override fun createShader(size: Size): Shader {
                        // radial-gradient(60% 45% at 50% 50%, glow, transparent 70%) als Ellipse
                        val m = android.graphics.Matrix()
                        val sx = size.width * 0.6f
                        val sy = size.height * 0.45f
                        val shader = android.graphics.RadialGradient(
                            0f, 0f, 1f,
                            intArrayOf(look.glow.toArgbInt(), look.glow.copy(alpha = 0f).toArgbInt()),
                            floatArrayOf(0f, 0.7f), android.graphics.Shader.TileMode.CLAMP,
                        )
                        m.setScale(sx, sy)
                        m.postTranslate(size.width / 2f, size.height / 2f)
                        shader.setLocalMatrix(m)
                        return shader
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val p = slam.value
        Text(
            text,
            Modifier
                .graphicsLayer {
                    alpha = p
                    val sc = 1.3f - 0.3f * p
                    scaleX = sc
                    scaleY = sc
                    translationX = (1f - p) * 0.18f * this.size.width
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    drawRect(AngleGradient(118f, cutStops), blendMode = BlendMode.DstOut)
                }
                .padding(start = (px * 0.02f).dp, end = (px * 0.1f).dp),
            style = TextStyle(
                fontFamily = CountFont,
                fontWeight = FontWeight.Black,
                fontStyle = FontStyle.Italic,
                fontSize = size,
                lineHeight = 0.86.em,
                letterSpacing = (-0.02).em,
                brush = AngleGradient(165f, listOf(0.15f to look.c1, 0.85f to look.c2)),
                shadow = Shadow(look.glow, Offset.Zero, glowPx),
            ),
        )
    }
}

private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(),
)
