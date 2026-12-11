package de.fabio.laufband.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** SVG-Pfade der Web-App, im 24er-Raster. */
private fun svg(d: String): Path = PathParser().parsePathString(d).toPath()

private val clockHand = svg("M12 7v5l4 2")
private val route = svg("M9 18h6a3 3 0 0 0 0-6H9a3 3 0 0 1 0-6h6")
private val flame = svg("M13 2c1 4-2 5-2 8a3 3 0 0 0 5 2c1 4-2 7-4 7a6 6 0 0 1-5-9c1 4 3 2 3 0 0-3 2-5 3-8z")
private val heart = svg(
    "M12 21s-7.4-4.5-9.4-9.1C1.2 8.6 3.3 5 6.8 5c2 0 3.4 1.1 4.2 2.4h2C13.8 6.1 15.2 5 17.2 5c3.5 0 5.6 3.6 4.2 6.9C19.4 16.5 12 21 12 21z",
)
private val navTrain = svg("M3 12h4l3-7 4 14 3-7h4")
private val navHistory = svg("M6 20v-7M12 20V5M18 20V10")
private val navBody = svg("M4 21c1.5-4 4.5-6 8-6s6.5 2 8 6")
private val speaker = svg("M4 9h4l5-4v14l-5-4H4z")
private val waves = svg("M16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12")
private val cross = svg("M16 9l6 6M22 9l-6 6")

enum class Ico { CLOCK, ROUTE, STEPS, FLAME }

/** Im 24er-Raster zeichnen, auf die Fläche skaliert. */
private fun DrawScope.grid(block: DrawScope.() -> Unit) {
    val s = size.minDimension / 24f
    withTransform({ scale(s, s, pivot = Offset.Zero) }, block)
}

private fun DrawScope.line(p: Path, color: Color, width: Float) =
    drawPath(p, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))

/** Runde farbige Kennzahl-Marke (`.ico`: 30 dp, 6 dp Innenabstand, Strich #111215 2,6). */
@Composable
fun MetricIcon(kind: Ico, background: Color) {
    Box(Modifier.size(30.dp).clip(CircleShape).background(background).padding(6.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            grid {
                val ink = C.icoInk
                when (kind) {
                    Ico.CLOCK -> {
                        drawCircle(ink, radius = 9f, center = Offset(12f, 12f), style = Stroke(2.6f))
                        line(clockHand, ink, 2.6f)
                    }
                    Ico.ROUTE -> {
                        drawCircle(ink, radius = 3f, center = Offset(6f, 18f), style = Stroke(2.6f))
                        drawCircle(ink, radius = 3f, center = Offset(18f, 6f), style = Stroke(2.6f))
                        line(route, ink, 2.6f)
                    }
                    Ico.STEPS -> {
                        drawOval(ink, topLeft = Offset(3.7f, 1.8f), size = Size(7.6f, 10.4f))
                        drawCircle(ink, radius = 2.7f, center = Offset(7.5f, 17f))
                        drawOval(ink, topLeft = Offset(12.7f, 5.8f), size = Size(7.6f, 10.4f))
                        drawCircle(ink, radius = 2.7f, center = Offset(16.5f, 21f))
                    }
                    Ico.FLAME -> line(flame, ink, 2.6f)
                }
            }
        }
    }
}

@Composable
fun HeartIcon(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) { grid { drawPath(heart, color) } }
}

/** Lautsprecher der Stumm-Taste: mit Schallwellen oder durchgestrichen. */
@Composable
fun SoundIcon(muted: Boolean, color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        grid {
            drawPath(speaker, color)
            line(if (muted) cross else waves, color, 2f)
        }
    }
}

enum class Nav { TRAIN, HISTORY, PROFILE }

/** Symbole der Navigationsleiste (22 dp, Strich 1,8 bzw. 2,5 für die aktive Ansicht). */
@Composable
fun NavIcon(kind: Nav, color: Color, bold: Boolean) {
    Canvas(Modifier.size(22.dp)) {
        grid {
            val w = if (bold) 2.5f else 1.8f
            when (kind) {
                Nav.TRAIN -> line(navTrain, color, w)
                Nav.HISTORY -> line(navHistory, color, w)
                Nav.PROFILE -> {
                    drawCircle(color, radius = 4f, center = Offset(12f, 8f), style = Stroke(w))
                    line(navBody, color, w)
                }
            }
        }
    }
}

/** Hintergrund der Web-App: Nachtblau oben, warmer Schein unten (fest, scrollt nicht mit). */
@Composable
fun Backdrop(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize()) {
        drawRect(
            Brush.verticalGradient(
                0f to Color(0xFF0F2447), 0.28f to Color(0xFF15233C),
                0.55f to Color(0xFF1C212C), 1f to Color(0xFF221E19),
            ),
        )
        // radial-gradient(130% 30% at 50% 66%, rgba(166,92,10,.55), transparent 72%)
        val c = Offset(size.width * 0.5f, size.height * 0.66f)
        val rx = size.width * 1.3f
        val ry = size.height * 0.30f
        val glow = Color(0xFFA65C0A)
        withTransform({ scale(1f, ry / rx, pivot = c) }) {
            drawCircle(
                Brush.radialGradient(
                    0f to glow.copy(alpha = 0.55f), 0.72f to glow.copy(alpha = 0f),
                    center = c, radius = rx,
                ),
                radius = rx, center = c,
            )
        }
    }
}
