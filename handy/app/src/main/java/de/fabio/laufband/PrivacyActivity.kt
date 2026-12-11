package de.fabio.laufband

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.fabio.laufband.ui.C
import de.fabio.laufband.ui.LaufbandTheme
import de.fabio.laufband.ui.Backdrop
import de.fabio.laufband.ui.Pill

/** Erklärt in Health Connect, wofür die App Gesundheitsdaten schreibt. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LaufbandTheme {
                Box(Modifier.fillMaxSize()) { Backdrop() }
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                ) {
                    Text("Datenschutz", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = C.text)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "HG6 Laufband schreibt nach jedem Training eine Trainingseinheit in Health Connect: " +
                            "Dauer, Strecke, Kalorien, geschätzte Schritte und – falls eine Pulsquelle verbunden war – " +
                            "den Puls. Die App liest keine Gesundheitsdaten und gibt nichts an Dritte weiter. " +
                            "Alle Trainings liegen außerdem nur lokal auf diesem Handy.",
                        fontSize = 16.sp, color = C.text, lineHeight = 23.sp,
                    )
                    Spacer(Modifier.height(28.dp))
                    Pill("Schließen", Modifier.fillMaxWidth()) { finish() }
                }
            }
        }
    }
}
