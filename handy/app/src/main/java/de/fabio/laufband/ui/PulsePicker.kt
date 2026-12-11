package de.fabio.laufband.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.fabio.laufband.Hg6
import de.fabio.laufband.Pulse
import de.fabio.laufband.ble.Uuids

/** Pulsquelle wählen: sucht Geräte mit Herzfrequenz (Uhr-App „HG6 Puls“, Brustgurte). */
@Composable
fun PulsePicker(onDismiss: () -> Unit) {
    val p = Hg6.pulse
    val scanner = Hg6.scanner
    DisposableEffect(Unit) {
        val off = scanner.listen { }
        onDispose { off() }
    }
    val list = scanner.found
        .filter { Uuids.HR in it.services || it.name.contains("HG6", ignoreCase = true) }
        .sortedByDescending { it.rssi }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.card,
        title = { Text("Pulsquelle", color = C.text) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                if (p.conn != Pulse.Conn.OFF) {
                    Text("Verbunden: ${p.name ?: "Pulsquelle"}", color = C.text)
                    Spacer(Modifier.height(10.dp))
                }
                if (list.isEmpty()) {
                    Text(
                        "Suche läuft … Starte auf der Uhr „HG6 Puls“ oder lege den Brustgurt an.",
                        color = C.muted,
                    )
                }
                for (f in list) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(C.pill)
                            .clickable {
                                p.connect(f.device, f.name)
                                onDismiss()
                            }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(f.name.ifBlank { "Unbenanntes Gerät" }, color = C.text, fontSize = 16.sp)
                            Text(f.device.address, color = C.muted, fontSize = 12.sp)
                        }
                        Text("${f.rssi} dBm", color = C.muted, fontSize = 12.sp, style = Num)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Schließen", color = C.cyan) }
        },
        dismissButton = {
            if (p.conn != Pulse.Conn.OFF) {
                TextButton(onClick = { p.disconnect(); onDismiss() }) { Text("Trennen", color = C.muted) }
            } else if (p.known) {
                TextButton(onClick = { p.connectKnown(); onDismiss() }) { Text("Letzte verbinden", color = C.muted) }
            }
        },
    )
}
