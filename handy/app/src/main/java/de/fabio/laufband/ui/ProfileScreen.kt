package de.fabio.laufband.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import de.fabio.laufband.Fmt
import de.fabio.laufband.Health
import de.fabio.laufband.Hg6
import de.fabio.laufband.Training
import kotlinx.coroutines.launch

/** Profil: Körperdaten, Health Connect, Verlauf und Geräte. */
@Composable
fun ProfileScreen() {
    val rev = Hg6.rev
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var health by remember { mutableStateOf<Health.State?>(null) }
    LaunchedEffect(refresh) { health = Health.state(ctx) }
    val askHealth = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { refresh++ }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Title("Profil") }
        item {
            val cm = Hg6.heightCm
            Stepper(
                label = "Körpergröße",
                value = if (cm > 0) "$cm cm" else "nicht angegeben",
                hint = if (cm > 0) null else "nötig für die Schritte",
                onMinus = { Hg6.heightCm = if (cm == 0) 175 else (cm - 1).coerceAtLeast(120) },
                onPlus = { Hg6.heightCm = if (cm == 0) 175 else (cm + 1).coerceAtMost(220) },
            )
        }
        item {
            val kg = Hg6.weightKg
            Stepper(
                label = "Gewicht",
                value = if (kg > 0) "$kg kg" else "nicht angegeben",
                hint = if (kg > 0) null else "nur nötig, falls das Band keine Kalorien meldet",
                onMinus = { Hg6.weightKg = if (kg == 0) 75 else (kg - 1).coerceAtLeast(30) },
                onPlus = { Hg6.weightKg = if (kg == 0) 75 else (kg + 1).coerceAtMost(200) },
            )
        }
        item {
            HealthCard(health) {
                when (health) {
                    Health.State.INSTALL, Health.State.UNAVAILABLE -> openHealthStore(ctx)
                    else -> askHealth.launch(Health.PERMISSIONS)
                }
            }
        }

        item { Title("Verlauf") }
        val list = Hg6.history.list
        if (list.isEmpty()) {
            item { Text("Noch keine Trainings. Gespeichert wird ab 30 Sekunden Laufzeit.", color = C.muted) }
        }
        items(list, key = { it.id }) { t ->
            TrainingRow(t, canSave = health == Health.State.ALL || health == Health.State.PARTIAL) {
                scope.launch { Hg6.saveHealth(t, auto = false) }
            }
        }

        item { Title("Geräte") }
        item {
            Card {
                Text("Laufband: ${Hg6.treadmill.name ?: if (Hg6.treadmill.known) "bekannt" else "noch keins"}", color = C.text)
                Text("Puls: ${Hg6.pulse.name ?: "noch keine Quelle"}", color = C.text)
                Spacer(Modifier.height(10.dp))
                Row {
                    PillButton("Geräte vergessen", C.pill, Modifier.weight(1f), height = 48) {
                        Hg6.treadmill.forget()
                        Hg6.pulse.forget()
                    }
                    Spacer(Modifier.width(10.dp))
                    PillButton("Protokoll kopieren", C.pill, Modifier.weight(1f), height = 48) {
                        copyLog(ctx)
                    }
                }
            }
        }
        item {
            val version = try {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            } catch (e: Exception) {
                null
            }
            Text("HG6 Laufband ${version ?: ""} · Stand $rev", color = C.muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.text, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(C.card)
            .padding(16.dp),
    ) { content() }
}

@Composable
private fun Stepper(label: String, value: String, hint: String?, onMinus: () -> Unit, onPlus: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, color = C.muted, fontSize = 13.sp)
                Text(value, color = C.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, style = Num)
                if (hint != null) Text(hint, color = C.muted, fontSize = 12.sp)
            }
            RoundButton("−", Modifier.size(52.dp), onClick = onMinus)
            Spacer(Modifier.width(10.dp))
            RoundButton("+", Modifier.size(52.dp), onClick = onPlus)
        }
    }
}

@Composable
private fun HealthCard(state: Health.State?, onAction: () -> Unit) {
    Card {
        Text("Health Connect", color = C.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        val (text, button) = when (state) {
            null -> "Wird geprüft …" to null
            Health.State.ALL -> "Trainings werden nach dem Beenden automatisch gespeichert." to "Zugriff ändern"
            Health.State.PARTIAL -> "Nur ein Teil ist erlaubt. Fehlendes wird nicht gespeichert." to "Alles erlauben"
            Health.State.NONE -> "Noch nicht erlaubt. Danach landen Trainings in Health Connect." to "Zugriff erlauben"
            Health.State.INSTALL -> "Health Connect muss installiert oder aktualisiert werden." to "Im Play Store öffnen"
            Health.State.UNAVAILABLE -> "Health Connect ist auf diesem Handy nicht verfügbar." to null
        }
        Text(text, color = C.muted, fontSize = 14.sp)
        Text(
            "Damit Trainings in Samsung Health erscheinen, dort die Verbindung mit Health Connect einschalten.",
            color = C.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
        )
        if (button != null) {
            Spacer(Modifier.height(12.dp))
            PillButton(button, C.cyan, Modifier.fillMaxWidth(), textColor = Color.Black, height = 48, onClick = onAction)
        }
    }
}

@Composable
private fun TrainingRow(t: Training, canSave: Boolean, onSave: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(Fmt.date(t.id), color = C.muted, fontSize = 13.sp)
                Text(
                    "${Fmt.clock(t.sec.toDouble())} · ${Fmt.distance(t.m.toDouble())}" +
                        (if (t.kcal > 0) " · ${t.kcal} kcal" else ""),
                    color = C.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, style = Num,
                )
                val extra = buildList {
                    if (t.steps > 0) add("${t.steps} Schritte")
                    if (t.hrAvg > 0) add("♥ Ø ${t.hrAvg}, max ${t.hrMax}")
                }
                if (extra.isNotEmpty()) Text(extra.joinToString(" · "), color = C.muted, fontSize = 13.sp, style = Num)
            }
            if (t.health) {
                Text("✓ Health", color = C.green, fontSize = 13.sp)
            } else if (canSave && t.id != Hg6.workout.id) {
                PillButton("Speichern", C.pill, Modifier.width(110.dp), height = 40, onClick = onSave)
            }
        }
    }
}

private fun openHealthStore(ctx: Context) {
    val uri = Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding")
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.android.vending").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Hg6.status("Play Store nicht erreichbar", true)
    }
}

private fun copyLog(ctx: Context) {
    val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText("HG6-Protokoll", "HG6 Laufband – Protokoll\n" + Hg6.logText()))
    Hg6.status("Protokoll kopiert")
}
