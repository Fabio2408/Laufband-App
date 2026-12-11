package de.fabio.laufband.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.fabio.laufband.Fmt
import de.fabio.laufband.Hg6
import de.fabio.laufband.Pulse
import de.fabio.laufband.Treadmill

/** Trainingsbildschirm: Geräte oben, Tacho in der Mitte, Kennzahlen und Steuerung unten. */
@Composable
fun TrainScreen(onConnectBand: () -> Unit, onPickPulse: () -> Unit) {
    val rev = Hg6.rev
    val t = Hg6.treadmill
    val p = Hg6.pulse
    val w = Hg6.workout
    val now = System.currentTimeMillis()
    var bandMenu by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DeviceChip(
                title = "Laufband",
                value = bandText(t),
                dot = bandColor(t),
                modifier = Modifier.weight(1f),
            ) {
                if (t.conn == Treadmill.Conn.OFF) onConnectBand() else bandMenu = true
            }
            DeviceChip(
                title = "Puls",
                value = pulseText(p, now),
                dot = pulseColor(p),
                modifier = Modifier.weight(1f),
                onClick = onPickPulse,
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Gauge(
                kmh = t.actual,
                max = t.maxKmh,
                connected = t.ready,
                modifier = Modifier.fillMaxHeight(0.94f).aspectRatio(1f, matchHeightConstraintsFirst = true),
            )
        }
        Text(targetLine(t, now), color = C.muted, fontSize = 15.sp, style = Num)
        Spacer(Modifier.height(14.dp))

        Metrics(
            time = Fmt.clock(w.sec),
            distance = Fmt.distance(w.meters),
            steps = if (Hg6.heightCm > 0) w.steps.toInt().toString() else "–",
            kcal = if (w.kcal > 0 || w.hasKcal) w.kcal.toInt().toString() else "–",
        )
        StatusLine(now)
        Spacer(Modifier.height(12.dp))
        Controls(rev, onConnectBand)
    }

    if (bandMenu) {
        AlertDialog(
            onDismissRequest = { bandMenu = false },
            containerColor = C.card,
            title = { Text(t.name ?: "Laufband", color = C.text) },
            text = {
                Text(
                    "Trennen beendet nur die Verbindung. Das Band selbst stoppt dabei nicht.",
                    color = C.muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { bandMenu = false; t.disconnect() }) { Text("Trennen", color = C.cyan) }
            },
            dismissButton = {
                TextButton(onClick = { bandMenu = false }) { Text("Abbrechen", color = C.muted) }
            },
        )
    }
}

private fun bandText(t: Treadmill): String = when (t.conn) {
    Treadmill.Conn.OFF -> "Verbinden"
    Treadmill.Conn.SEARCHING -> "Suche …"
    Treadmill.Conn.CONNECTING -> "Verbinde …"
    Treadmill.Conn.RECONNECTING -> "Verbinde neu …"
    Treadmill.Conn.READY -> t.name ?: "Verbunden"
}

private fun bandColor(t: Treadmill): Color = when (t.conn) {
    Treadmill.Conn.READY -> C.green
    Treadmill.Conn.OFF -> C.pill
    Treadmill.Conn.RECONNECTING -> C.warn
    else -> C.cyan
}

private fun pulseText(p: Pulse, now: Long): String = when (p.conn) {
    Pulse.Conn.OFF -> if (p.known) "Verbinden" else "Wählen"
    Pulse.Conn.CONNECTING -> "Verbinde …"
    Pulse.Conn.RECONNECTING -> "Verbinde neu …"
    Pulse.Conn.READY -> p.fresh(now)?.let { "♥ $it" } ?: "kein Wert"
}

private fun pulseColor(p: Pulse): Color = when (p.conn) {
    Pulse.Conn.READY -> C.purple
    Pulse.Conn.OFF -> C.pill
    Pulse.Conn.RECONNECTING -> C.warn
    else -> C.cyan
}

private fun targetLine(t: Treadmill, now: Long): String {
    if (!t.ready) return " "
    t.countdown(now)?.let { return "Band startet in $it s …" }
    val target = t.target
    if (t.running(now) && target != null) return "Ziel ${Fmt.kmh(target)} km/h"
    return "Bereich ${Fmt.kmh(t.minKmh)} – ${Fmt.kmh(t.maxKmh)} km/h"
}

@Composable
private fun DeviceChip(title: String, value: String, dot: Color, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(C.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontSize = 12.sp, color = C.muted)
            Text(value, fontSize = 15.sp, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Num)
        }
    }
}

/** Tacho: Bogen über 240°, gefüllt bis zum aktuellen Tempo. */
@Composable
fun Gauge(kmh: Double?, max: Double, connected: Boolean, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.07f
            val d = size.minDimension - stroke
            val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
            val arcSize = Size(d, d)
            drawArc(
                color = C.pill, startAngle = 150f, sweepAngle = 240f, useCenter = false,
                topLeft = topLeft, size = arcSize, style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            val frac = ((kmh ?: 0.0) / max).coerceIn(0.0, 1.0).toFloat()
            if (frac > 0f) {
                drawArc(
                    color = C.cyan, startAngle = 150f, sweepAngle = 240f * frac, useCenter = false,
                    topLeft = topLeft, size = arcSize, style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (connected) Fmt.kmh(kmh ?: 0.0) else "–",
                fontSize = 84.sp, fontWeight = FontWeight.Bold, color = C.text, style = Num,
            )
            Text("km/h", fontSize = 17.sp, color = C.muted)
        }
    }
}

@Composable
private fun Metrics(time: String, distance: String, steps: String, kcal: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(C.card)
            .padding(vertical = 14.dp),
    ) {
        Metric("Zeit", time, Modifier.weight(1f))
        Metric("Strecke", distance, Modifier.weight(1f))
        Metric("Schritte", steps, Modifier.weight(1f))
        Metric("kcal", kcal, Modifier.weight(1f))
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = C.text, style = Num, maxLines = 1)
        Text(label, fontSize = 12.sp, color = C.muted)
    }
}

@Composable
private fun StatusLine(now: Long) {
    val s = Hg6.status
    val show = s != null && (s.error || now - s.at < 10_000)
    Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
        if (show && s != null) {
            Text(
                s.text,
                color = if (s.error) C.warn else C.muted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { Hg6.clearStatus() },
            )
        }
    }
}

/**
 * Steuerung unten. Wechselt die Belegung, sind Start, +/− und Beenden kurz gesperrt,
 * damit ein Doppeltipp nicht die neue Taste trifft. Stopp ist nie gesperrt.
 */
@Composable
private fun Controls(rev: Int, onConnectBand: () -> Unit) {
    val t = Hg6.treadmill
    val w = Hg6.workout
    val now = System.currentTimeMillis()
    val belt = t.belt(now)
    val mode = when {
        !t.ready -> "aus"
        belt == Treadmill.Belt.MOVING -> "laeuft"
        w.id != null -> "pause"
        belt == Treadmill.Belt.UNKNOWN -> "unklar"
        else -> "bereit"
    }
    val since = remember(mode) { System.currentTimeMillis() }
    val armed = { System.currentTimeMillis() - since > 1200 }
    val full = Modifier.fillMaxWidth()

    when (mode) {
        "aus" -> {
            val busy = t.conn != Treadmill.Conn.OFF
            PillButton(
                if (busy) "Verbinde …" else "Laufband verbinden",
                C.cyan, full, textColor = Color.Black, enabled = !busy,
            ) { onConnectBand() }
        }
        "bereit" -> PillButton("Start", C.green, full, textColor = Color.Black) { if (armed()) t.start() }
        "laeuft" -> Row(full, verticalAlignment = Alignment.CenterVertically) {
            RoundButton("−", enabled = t.running(now)) { if (armed()) t.change(-Hg6.STEP) }
            Spacer(Modifier.width(14.dp))
            PillButton("Stopp", C.stop, Modifier.weight(1f)) { t.stop() }
            Spacer(Modifier.width(14.dp))
            RoundButton("+", enabled = t.running(now) && t.current(now) < t.maxKmh) { if (armed()) t.change(Hg6.STEP) }
        }
        "pause" -> Row(full) {
            PillButton("Weiter", C.green, Modifier.weight(1f), textColor = Color.Black) { if (armed()) t.start() }
            Spacer(Modifier.width(14.dp))
            PillButton("Beenden", C.pill, Modifier.weight(1f)) { if (armed()) Hg6.endTraining() }
        }
        else -> Row(full) {
            PillButton("Start", C.green, Modifier.weight(1f), textColor = Color.Black) { if (armed()) t.start() }
            Spacer(Modifier.width(14.dp))
            PillButton("Stopp", C.stop, Modifier.weight(1f)) { t.stop() }
        }
    }
}
