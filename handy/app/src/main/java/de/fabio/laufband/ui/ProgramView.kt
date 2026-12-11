package de.fabio.laufband.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.fabio.laufband.Hg6
import de.fabio.laufband.ProgCard
import de.fabio.laufband.Prog
import de.fabio.laufband.Programs
import de.fabio.laufband.Pulse

/** Programmauswahl wie `#progPicker`: Liste, Einstellungen für „Eigenes Intervall“ und „Pulszone“. */
@Composable
fun ProgPicker(onPulse: () -> Unit) {
    val defs = Prog.defs()
    val picked = Prog.picked
    val zoneSet = picked == "zone"
    val pulseOn = Hg6.pulse.conn == Pulse.Conn.READY
    val needsPulse = zoneSet && !pulseOn
    Card {
        Sub("Programm wählen")
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in defs) Choice(d.name, d.label, d.id == picked) { Prog.picked = d.id }
        }
        val fields = when (picked) {
            "eigen" -> Programs.CUSTOM_FIELDS
            "zone" -> Programs.ZONE_FIELDS
            else -> null
        }
        if (fields != null) {
            val values = if (zoneSet) Prog.zone else Prog.custom
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (needsPulse) {
                    Tip("Für die Pulszone zuerst den Puls verbinden.")
                    Pill("Puls verbinden", Modifier.fillMaxWidth(), onClick = onPulse)
                }
                if (zoneSet) {
                    val age = Hg6.age
                    val s = Programs.zoneSuggestion(age)
                    if (s == null) {
                        Tip("Tipp: Mit deinem Alter im Profil schlägt die App einen Bereich vor.")
                    } else {
                        Tip("Vorschlag für $age Jahre: ${s.lo}–${s.hi} /min, also 60–70 % von grob ${s.top} (220 minus Alter).")
                        if (s.lo != values.getValue("lo").toInt() || s.hi != values.getValue("hi").toInt()) {
                            Pill("Vorschlag übernehmen", Modifier.fillMaxWidth()) { Prog.takeSuggestion(s) }
                        }
                    }
                }
                for (f in fields) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(f.label, Modifier.weight(1f), fontSize = 14.4.sp)
                        RoundStep("−", 44.dp, 20.8.sp) { Prog.changeField(zoneSet, f.key, -1) }
                        Text(
                            Programs.fieldText(f.key, values.getValue(f.key)),
                            Modifier.width(88.dp), fontSize = 14.4.sp, fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center, maxLines = 1,
                        )
                        RoundStep("+", 44.dp, 20.8.sp) { Prog.changeField(zoneSet, f.key, 1) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill("Abbrechen", Modifier.weight(1f)) { Prog.close() }
            Pill("Übernehmen", Modifier.weight(1f), enabled = !needsPulse) { Prog.start(picked) }
        }
    }
}

@Composable
private fun Tip(text: String) {
    Muted(text, Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp), size = 12.8.sp)
}

@Composable
private fun Choice(name: String, info: String, checked: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xFF24262C))
            .border(2.dp, if (checked) C.cyan else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(info, fontSize = 12.8.sp, fontWeight = FontWeight.Medium, color = C.muted)
    }
}

/**
 * Laufendes Programm wie `.prog`: Phase, nächster Schritt, Restzeit, ×, Fortschritt unten.
 * Automatische Tempowechsel färben die Karte (schneller grün, langsamer orange).
 */
@Composable
fun ProgramCard(card: ProgCard, compact: Boolean) {
    val shape = RoundedCornerShape(26.dp)
    val ring = when (card.dir) {
        1 -> C.green
        -1 -> C.warn
        else -> null
    }
    Box(
        Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(C.card)
            .then(if (ring != null) Modifier.border(2.dp, ring, shape) else Modifier),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = 20.dp, end = 16.dp,
                top = if (compact) 8.dp else 12.dp, bottom = if (compact) 10.dp else 14.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(card.title, fontSize = 16.8.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp)
                if (!compact) {
                    Text(
                        card.next, Modifier.padding(top = 2.dp), fontSize = 12.8.sp,
                        color = ring ?: C.muted, lineHeight = 17.sp,
                    )
                }
            }
            Text(card.left, fontSize = 28.8.sp, fontWeight = FontWeight.Bold, color = if (card.soon) C.warn else C.text)
            RoundStep("×", 40.dp, 19.2.sp) { Prog.end() }
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(C.rail)) {
            if (card.progress > 0f) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(card.progress)
                        .background(Brush.horizontalGradient(listOf(Color(0xFF2B78FF), Color(0xFF35E4FF)))),
                )
            }
        }
    }
}
