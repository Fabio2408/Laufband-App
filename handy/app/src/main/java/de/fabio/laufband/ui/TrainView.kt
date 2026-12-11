package de.fabio.laufband.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import de.fabio.laufband.Fmt
import de.fabio.laufband.Hg6
import de.fabio.laufband.Prog
import de.fabio.laufband.Video
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Größe des Tachos je nach Bildschirmhöhe; mit laufendem Programm kleiner (wie die Media-Queries der Web-App). */
data class GaugeSize(val width: Dp, val number: TextUnit, val pull: Dp, val top: Dp, val small: Boolean)

fun gaugeSize(screenH: Int, hasProg: Boolean): GaugeSize = when {
    screenH <= 680 -> if (hasProg) GaugeSize(132.dp, 44.8.sp, 18.dp, 12.dp, true) else GaugeSize(164.dp, 54.4.sp, 18.dp, 12.dp, true)
    screenH <= 780 -> if (hasProg) GaugeSize(168.dp, 56.sp, 16.dp, 12.dp, false) else GaugeSize(196.dp, 64.sp, 12.dp, 12.dp, false)
    else -> GaugeSize(220.dp, 73.6.sp, 12.dp, 16.dp, false)
}

/** Ansicht „Training“ wie `#viewTrain` der Web-App: Tacho oder Video, Programmauswahl und -karte, Kennzahlen. */
@Composable
fun TrainView(screenH: Int, onPulse: () -> Unit, player: @Composable (Modifier) -> Unit) {
    val video = Video.mode
    val picker = Prog.pickerOpen
    val card = Prog.card
    val hasProg = card != null && !picker
    val size = gaugeSize(screenH, hasProg)
    Column {
        Modes()
        when {
            picker -> ProgPicker(onPulse)
            video -> VideoCard(player)
            else -> GaugeCard(size)
        }
        if (hasProg) ProgramCard(card!!, compact = video || size.small)
        MetricsCard(compact = video, small = size.small, icons = !video && !(hasProg && size.small))
        if (!hasProg && !video) {
            Muted(
                "Sicherheitsschlüssel anstecken.", Modifier.fillMaxWidth(),
                align = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** Kopfzeile: Tacho/Video und Programm. */
@Composable
private fun Modes() {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Seg(listOf("Tacho", "Video"), selected = if (Video.mode) 1 else 0, modifier = Modifier.weight(1f)) {
            Video.useVideo(it == 1)
        }
        val on = Prog.pickerOpen || Prog.card != null
        Box(
            Modifier
                .clip(RoundedCornerShape(percent = 50))
                .border(1.dp, if (on) C.cyan else C.line, RoundedCornerShape(percent = 50))
                .background(C.glass4)
                .clickable { Prog.toggle() }
                .padding(horizontal = 16.dp, vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Programm", fontSize = 14.4.sp,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                color = if (on) C.cyan else C.muted,
            )
        }
    }
}

/** Tacho: Bogen über 270°, Verlauf #2b78ff → #35e4ff, Knopf am Ende; darunter Ziel mit −/+. */
@Composable
private fun GaugeCard(g: GaugeSize) {
    val width = g.width
    val t = Hg6.treadmill
    val now = Hg6.clock
    val actual = t.actual
    val on = t.ready
    val rolling = on && (actual ?: 0.0) > 0
    val share = if (rolling) min(1.0, actual!! / t.maxKmh).toFloat() else 0f
    val move = on && t.running(now)
    val current = t.current(now)
    val number = g.number

    Card(padding = PaddingValues(start = 20.dp, end = 20.dp, top = g.top, bottom = 18.dp)) {
        Box(
            Modifier.align(Alignment.CenterHorizontally).width(width).height(width * (206f / 240f)),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val s = size.width / 240f
                val r = 104f * s
                val c = Offset(120f * s, 120f * s)
                val topLeft = Offset(c.x - r, c.y - r)
                val box = Size(2 * r, 2 * r)
                val stroke = Stroke(width = 12f * s, cap = StrokeCap.Round)
                drawArc(C.rail, 135f, 270f, false, topLeft, box, style = stroke)
                if (share > 0f) {
                    drawArc(
                        Brush.horizontalGradient(listOf(Color(0xFF2B78FF), Color(0xFF35E4FF)), startX = 16f * s, endX = 224f * s),
                        135f, 270f * share, false, topLeft, box, style = stroke,
                    )
                    val a = Math.toRadians(135.0 + 270.0 * share)
                    val k = Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
                    drawCircle(C.cyan.copy(alpha = 0.32f), radius = 14f * s, center = k)
                    drawCircle(Color(0xFF8CEEFF), radius = 7f * s, center = k)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    Fmt.kmh(actual),
                    fontSize = number,
                    fontWeight = if (actual == null) FontWeight.Normal else FontWeight.Bold,
                    color = if (actual == null) Color(0xFF5A5E68) else C.text,
                    letterSpacing = (-0.02).em,
                    style = TextStyle(
                        lineHeight = number,
                        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                    ),
                )
                Muted("km/h")
            }
        }
        Row(Modifier.fillMaxWidth().pullUp(g.pull), verticalAlignment = Alignment.CenterVertically) {
            RoundStep("−", 60.dp, 28.8.sp, enabled = move && current > t.minKmh) { t.change(-Hg6.STEP) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Muted("Ziel")
                Text(Fmt.kmh(t.target), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            RoundStep("+", 60.dp, 28.8.sp, enabled = move && current < t.maxKmh) { t.change(Hg6.STEP) }
        }
    }
}

/** Kennzahlen mit farbigen Marken und Tagesziel-Balken. */
@Composable
private fun MetricsCard(compact: Boolean, small: Boolean, icons: Boolean) {
    val live = Hg6.live
    val today = Hg6.dayAmount(Hg6.dayStart(Hg6.clock))
    val goal = Hg6.goal
    val dist = Fmt.distance(live.meters).split(" ")
    Card(
        Modifier.padding(top = 10.dp, bottom = 12.dp),
        padding = when {
            compact -> PaddingValues(horizontal = 8.dp, vertical = 10.dp)
            small -> PaddingValues(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 10.dp)
            else -> PaddingValues(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 12.dp)
        },
    ) {
        Row(Modifier.fillMaxWidth()) {
            Metric(Ico.CLOCK, C.cyan, "Zeit", Modifier.weight(1f), icons) {
                Text(Fmt.clock(live.sec), fontSize = 23.2.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            Metric(Ico.ROUTE, C.purple, "Strecke", Modifier.weight(1f), icons) {
                Text(withUnit(dist[0], dist[1], 23.2.sp), fontSize = 23.2.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            Metric(Ico.STEPS, C.green, "Schritte", Modifier.weight(1f), icons) {
                Text(String.format(Locale.GERMANY, "%,d", live.steps.roundToInt()), fontSize = 23.2.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
            Metric(Ico.FLAME, C.flame, "kcal", Modifier.weight(1f), icons) {
                Text(String.format(Locale.GERMANY, "%,d", live.kcal.roundToInt()), fontSize = 23.2.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Heute " + Hg6.goalText(today), fontSize = 12.5.sp, color = C.muted, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.rail)) {
                val f = (today / goal.value).coerceIn(0.0, 1.0).toFloat()
                if (f > 0f) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(RoundedCornerShape(3.dp)).background(C.green))
                }
            }
        }
    }
}

@Composable
private fun Metric(kind: Ico, color: Color, label: String, modifier: Modifier, icon: Boolean, value: @Composable () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (icon) {
            MetricIcon(kind, color)
            Spacer(Modifier.size(8.dp))
        }
        value()
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = C.muted)
    }
}
