package de.fabio.laufband.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.fabio.laufband.Fmt
import de.fabio.laufband.Hg6
import de.fabio.laufband.Training
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

private val de = Locale.GERMANY
private val dayFormat = SimpleDateFormat("EEEE, d. MMMM", de)
private val timeFormat = SimpleDateFormat("HH:mm", de)

/** Ansicht „Verlauf“ wie `#viewHistory` der Web-App, als Einträge einer Liste. */
fun LazyListScope.historyItems(onDelete: (Training) -> Unit) {
    item { Title("Trainings (${Hg6.history.list.size})") }
    item { TodayCard() }
    item { WeekCard() }
    item {
        if (Hg6.history.list.isEmpty()) {
            Muted(
                "Noch keine Trainings. Ab 30 Sekunden Laufzeit speichert die App automatisch.",
                Modifier.padding(horizontal = 10.dp, vertical = 18.dp),
            )
        }
    }
    items(Hg6.history.list, key = { it.id }) { t ->
        TrainingCard(t, Modifier.padding(bottom = 10.dp)) { onDelete(t) }
    }
}

private fun mondayOf(now: Long): Long {
    val c = Calendar.getInstance()
    c.timeInMillis = Hg6.dayStart(now)
    val shift = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7     // Montag = 0
    c.add(Calendar.DAY_OF_MONTH, -shift)
    return c.timeInMillis
}

@Composable
private fun TodayCard() {
    val today = Hg6.dayStart(Hg6.clock)
    val amount = Hg6.dayAmount(today)
    val goal = Hg6.goal
    Card(Modifier.padding(bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Canvas(Modifier.size(78.dp)) {
                val s = size.width / 80f
                val stroke = Stroke(9f * s, cap = StrokeCap.Round)
                val c = Offset(40f * s, 40f * s)
                drawCircle(C.rail, radius = 33f * s, center = c, style = stroke)
                if (amount > 0) {
                    val f = (amount / goal.value).coerceIn(0.0, 1.0).toFloat()
                    drawArc(
                        C.green, -90f, 360f * f, false,
                        topLeft = Offset(c.x - 33f * s, c.y - 33f * s),
                        size = androidx.compose.ui.geometry.Size(66f * s, 66f * s), style = stroke,
                    )
                }
            }
            Column {
                Sub("Heute")
                Text(
                    if (goal.minutes) "${amount.toInt()} Min" else String.format(de, "%,d Schritte", amount.roundToInt()),
                    fontSize = 30.4.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                )
                Muted((if (amount >= goal.value) "Ziel erreicht: " else "Ziel: ") + goal.label)
            }
        }
    }
}

@Composable
private fun WeekCard() {
    val now = Hg6.clock
    val monday = mondayOf(now)
    val today = Hg6.dayStart(now)
    val goal = Hg6.goal
    val week = Hg6.history.list.filter { it.id >= monday }
    val dist = Fmt.distance(week.sumOf { it.m }.toDouble()).split(" ")
    val secs = week.sumOf { it.sec }
    val days = (0 until 7).map { i ->
        val c = Calendar.getInstance()
        c.timeInMillis = monday
        c.add(Calendar.DAY_OF_MONTH, i)
        c.timeInMillis
    }
    val values = days.map { Hg6.dayAmount(it) }
    val top = max(goal.value.toDouble(), values.maxOrNull() ?: 0.0) * 1.15
    val names = listOf("M", "D", "M", "D", "F", "S", "S")

    Card(Modifier.padding(bottom = 10.dp)) {
        Sub("Diese Woche")
        Text(
            withUnit(dist[0], dist[1], 41.6.sp), fontSize = 41.6.sp, fontWeight = FontWeight.Bold,
            lineHeight = 48.sp, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
        )
        Muted("${week.size} ${if (week.size == 1) "Training" else "Trainings"}, ${Fmt.clock(secs.toDouble())} Laufzeit")
        Box(Modifier.fillMaxWidth().padding(top = 18.dp).height(118.dp)) {
            Row(Modifier.fillMaxSize()) {
                days.forEachIndexed { i, d ->
                    val hit = values[i] >= goal.value
                    Column(
                        Modifier.weight(1f).fillMaxHeight().alpha(if (d > today) 0.4f else 1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.weight(1f).width(14.dp), contentAlignment = Alignment.BottomCenter) {
                            val f = (values[i] / top).coerceIn(0.0, 1.0).toFloat()
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 6.dp)
                                    .fillMaxHeight(f)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (hit) C.cyan else Color(0xFF3A3F4B)),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            names[i], fontSize = 12.sp, modifier = Modifier.height(16.dp),
                            color = if (d == today) C.text else C.muted,
                            fontWeight = if (d == today) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
            // Gestrichelte Linie auf Höhe des Tagesziels
            Canvas(Modifier.fillMaxSize()) {
                val base = 22.dp.toPx()
                val y = size.height - (base + (size.height - base) * (goal.value / top).toFloat())
                drawLine(
                    Color(0x4DFFFFFF), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                )
            }
        }
        Muted(
            (if (goal.minutes) "Minuten" else "Schritte") + " pro Tag, gestrichelt: Tagesziel",
            Modifier.padding(top = 8.dp), size = 12.sp,
        )
    }
}

@Composable
private fun TrainingCard(t: Training, modifier: Modifier, onDelete: () -> Unit) {
    val day = dayFormat.format(Date(t.id))
    val dist = Fmt.distance(t.m.toDouble()).split(" ")
    Card(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Muted(
                if (t.end > t.id) "$day, ${timeFormat.format(Date(t.id))}–${timeFormat.format(Date(t.end))}"
                else "$day um ${timeFormat.format(Date(t.id))}",
                Modifier.weight(1f),
            )
            Text(
                "Löschen", fontSize = 12.8.sp, fontWeight = FontWeight.Medium, color = C.muted,
                modifier = Modifier.clickable(onClick = onDelete).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
            )
        }
        Text(
            withUnit(dist[0], dist[1], 32.sp), fontSize = 32.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
        )
        val extra = buildList {
            t.prog?.let { add(it) }
            if (t.hrAvg > 0) add("Ø Puls ${t.hrAvg} (max ${t.hrMax})")
            if (t.health) add("in Health Connect")
        }
        if (extra.isNotEmpty()) Muted(extra.joinToString(", "), Modifier.padding(bottom = 10.dp))
        Row(Modifier.fillMaxWidth()) {
            Stat("Dauer", Fmt.clock(t.sec.toDouble()), Modifier.weight(1f))
            Stat(if (t.stepsBand) "Schritte" else "Schritte, ca.", String.format(de, "%,d", t.steps), Modifier.weight(1f))
            Stat("Ø km/h", if (t.sec > 0) Fmt.kmh(t.m.toDouble() / t.sec * 3.6) else "–", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, fontSize = 16.8.sp, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = C.muted)
    }
}
