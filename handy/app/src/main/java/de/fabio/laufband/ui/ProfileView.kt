package de.fabio.laufband.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import de.fabio.laufband.BuildConfig
import de.fabio.laufband.Fmt
import de.fabio.laufband.Health
import de.fabio.laufband.Hg6
import de.fabio.laufband.Pulse
import de.fabio.laufband.Sound
import de.fabio.laufband.Training
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ansicht „Profil“ wie `#viewProfile` der Web-App; dazu Health Connect (nur Android). */
fun LazyListScope.profileItems(onPulse: () -> Unit) {
    item { Title("Profil") }
    item { HeightCard() }
    item { AgeCard() }
    item { WeightCard() }
    item { GoalCard() }
    item { VoiceCard() }
    item { PulseCard(onPulse) }
    item { HealthCard() }
    item { BackupCard() }
    item {
        Muted(
            "Sicherheitsschlüssel anstecken. Im Notfall Schlüssel ziehen, nicht auf die App verlassen. " +
                "Höchsttempo laut Band: ${Fmt.kmh(Hg6.treadmill.maxKmh)} km/h. Mehr als 6 km/h gibt das HG6 " +
                "vermutlich nur mit der Fernbedienung in der Halterung frei. Die App geht nie über 12 km/h.",
            Modifier.padding(horizontal = 10.dp),
        )
    }
    item { LogDetails() }
    item {
        Muted(
            "HG6 Laufband, Version ${BuildConfig.VERSION_NAME}",
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 22.dp),
            size = 12.8.sp,
            align = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** Zeile wie `.setting`: links Bezeichnung und Wert, rechts Bedienung. */
@Composable
private fun Setting(label: String, value: String, hint: String? = null, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Muted(label)
            Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
            if (!hint.isNullOrEmpty()) Muted(hint)
        }
        trailing()
    }
}

/** −/+ nebeneinander wie `.agestep`. */
@Composable
private fun AgeStep(onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RoundStep("−", 44.dp, 20.8.sp, onClick = onMinus)
        RoundStep("+", 44.dp, 20.8.sp, onClick = onPlus)
    }
}

/** Zeile wie `.stepline`: −, Wert, +. */
@Composable
private fun StepLine(value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundStep("−", 56.dp, 25.6.sp, onClick = onMinus)
        Text(value, Modifier.weight(1f), fontSize = 22.4.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        RoundStep("+", 56.dp, 25.6.sp, onClick = onPlus)
    }
}

@Composable
private fun HeightCard() {
    var draft by remember { mutableStateOf<Int?>(null) }
    val cm = Hg6.heightCm
    Card(Modifier.padding(bottom = 14.dp)) {
        Setting("Körpergröße", if (cm > 0) "$cm cm" else "nicht angegeben", if (cm > 0) null else "nötig für die Schritte") {
            if (draft == null) Pill("Ändern") { draft = if (cm > 0) cm else 175 }
        }
        draft?.let { d ->
            Spacer(Modifier.height(14.dp))
            StepLine("$d cm", { draft = (d - 1).coerceAtLeast(100) }, { draft = (d + 1).coerceAtMost(230) })
            Primary("Größe speichern") {
                Hg6.heightCm = d
                draft = null
                Hg6.status("Körpergröße: $d cm")
            }
        }
    }
}

@Composable
private fun AgeCard() {
    val a = Hg6.age
    Card(Modifier.padding(bottom = 14.dp)) {
        Setting(
            "Alter, für den Pulsvorschlag",
            if (a > 0) "$a Jahre" else "nicht angegeben",
            if (a > 0) "Maximalpuls grob ${220 - a}" else null,
        ) {
            AgeStep(
                onMinus = { Hg6.age = if (a == 0) 40 else (a - 1).coerceAtLeast(15) },
                onPlus = { Hg6.age = if (a == 0) 40 else (a + 1).coerceAtMost(90) },
            )
        }
    }
}

@Composable
private fun VoiceCard() {
    Card(Modifier.padding(bottom = 14.dp)) {
        Sub("Sprachansagen")
        Seg(
            listOf("Aus", "Alle 5 Min", "Jeder km"), Sound.voice.ordinal,
            Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp),
        ) { Sound.pickVoice(Sound.Voice.entries[it]) }
        Muted(
            "Ansage von Zeit, Strecke und Tempo. Programme kündigen jeden Tempowechsel mit Pieptönen an, " +
                "bei eingeschalteten Ansagen auch mit Stimme.",
            size = 12.8.sp,
        )
    }
}

@Composable
private fun WeightCard() {
    val kg = Hg6.weightKg
    Card(Modifier.padding(bottom = 14.dp)) {
        Setting(
            "Gewicht, für die Kalorien",
            if (kg > 0) "$kg kg" else "nicht angegeben",
            if (kg > 0) null else "nur nötig, falls das Band keine Kalorien meldet",
        ) {
            AgeStep(
                onMinus = { Hg6.weightKg = if (kg == 0) 75 else (kg - 1).coerceAtLeast(30) },
                onPlus = { Hg6.weightKg = if (kg == 0) 75 else (kg + 1).coerceAtMost(200) },
            )
        }
    }
}

@Composable
private fun GoalCard() {
    var draft by remember { mutableStateOf<Hg6.Goal?>(null) }
    val goal = Hg6.goal
    Card(Modifier.padding(bottom = 14.dp)) {
        Setting("Tagesziel", goal.label) {
            if (draft == null) Pill("Ändern") { draft = goal }
        }
        draft?.let { d ->
            Seg(listOf("Minuten", "Schritte"), if (d.minutes) 0 else 1, Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp)) { i ->
                val minutes = i == 0
                if (minutes != d.minutes) draft = Hg6.Goal(minutes, if (minutes) 30 else 5000)
            }
            val (step, lo, hi) = if (d.minutes) Triple(5, 5, 240) else Triple(500, 500, 30_000)
            StepLine(
                d.label,
                { draft = d.copy(value = (d.value - step).coerceIn(lo, hi)) },
                { draft = d.copy(value = (d.value + step).coerceIn(lo, hi)) },
            )
            Primary("Ziel speichern") {
                Hg6.saveGoal(d)
                draft = null
            }
        }
    }
}

@Composable
private fun PulseCard(onPulse: () -> Unit) {
    val p = Hg6.pulse
    val ctx = LocalContext.current
    Card(Modifier.padding(bottom = 14.dp)) {
        Sub("Puls")
        Muted(
            "Ein Brustgurt mit Bluetooth lässt sich direkt verbinden. Die Galaxy Watch sendet ihren Puls mit der " +
                "Uhr-App „HG6 Puls“: auf der Uhr Start tippen, dann hier verbinden. Andere Uhren brauchen eine " +
                "Puls-App wie „Heart for Bluetooth“.",
            Modifier.padding(top = 6.dp), size = 12.8.sp,
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val connected = p.conn != Pulse.Conn.OFF
            Pill(if (connected) "Puls trennen" else "Puls verbinden", Modifier.weight(1f)) {
                if (connected) p.disconnect() else onPulse()
            }
            Pill("Protokoll kopieren", Modifier.weight(1f)) { copyLog(ctx) }
        }
    }
}

@Composable
private fun HealthCard() {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<Health.State?>(null) }
    LaunchedEffect(refresh) { state = Health.state(ctx) }
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { refresh++ }
    Card(Modifier.padding(bottom = 14.dp)) {
        Sub("Health Connect")
        val (text, button) = when (state) {
            null -> "Wird geprüft …" to null
            Health.State.ALL -> "Trainings werden nach dem Beenden automatisch gespeichert." to "Zugriff ändern"
            Health.State.PARTIAL -> "Nur ein Teil ist erlaubt. Fehlendes wird nicht gespeichert." to "Alles erlauben"
            Health.State.NONE -> "Noch nicht erlaubt. Danach landen Trainings in Health Connect." to "Zugriff erlauben"
            Health.State.INSTALL -> "Health Connect muss installiert oder aktualisiert werden." to "Im Play Store öffnen"
            Health.State.UNAVAILABLE -> "Health Connect ist auf diesem Handy nicht verfügbar." to null
        }
        Muted(
            "$text Health Connect ist ab Android 14 fest eingebaut und hat kein eigenes App-Symbol. " +
                "Damit Trainings in Samsung Health erscheinen, muss Samsung Health sie lesen dürfen: " +
                "in Samsung Health unter Einstellungen › Health Connect › App-Berechtigungen › Samsung Health.",
            Modifier.padding(top = 6.dp), size = 12.8.sp,
        )
        val available = state != null && state != Health.State.UNAVAILABLE && state != Health.State.INSTALL
        if (button != null || available) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (button != null) {
                    Pill(button, Modifier.weight(1f)) {
                        when (state) {
                            Health.State.INSTALL -> openHealthStore(ctx)
                            // Ist schon alles erlaubt, zeigt Android keine Abfrage: dann die Einstellungen öffnen
                            Health.State.ALL -> if (!Health.open(ctx, appPermissions = true)) {
                                Hg6.status("Health Connect lässt sich nicht öffnen", true)
                            }
                            else -> ask.launch(Health.PERMISSIONS)
                        }
                    }
                }
                if (available && state != Health.State.ALL) {
                    Pill("Health Connect öffnen", Modifier.weight(1f)) {
                        if (!Health.open(ctx, appPermissions = false)) Hg6.status("Health Connect lässt sich nicht öffnen", true)
                    }
                } else if (available) {
                    Pill("Daten ansehen", Modifier.weight(1f)) {
                        if (!Health.open(ctx, appPermissions = false)) Hg6.status("Health Connect lässt sich nicht öffnen", true)
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var savedAt by remember { mutableStateOf(Hg6.prefs.getLong("gesichert", 0L)) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<List<Training>?>(null) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        Hg6.persist()
        try {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(Hg6.history.exportJson().toByteArray()) }
            val now = System.currentTimeMillis()
            Hg6.prefs.edit().putLong("gesichert", now).apply()
            savedAt = now
            val n = Hg6.history.list.size
            Hg6.status("Sicherung gespeichert: $n ${if (n == 1) "Training" else "Trainings"}")
        } catch (e: Exception) {
            error = "Sichern nicht möglich: ${e.message}"
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        error = null
        scope.launch {
            val text = try {
                ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            } catch (e: Exception) {
                null
            }
            val items = text?.let { Hg6.history.parseBackup(it) }
            if (items == null) error = "In dieser Datei sind keine lesbaren Trainings. Wähle eine Sicherung der HG6-App."
            else pending = items
        }
    }

    Card(Modifier.padding(bottom = 14.dp)) {
        Sub("Datensicherung")
        Muted(
            if (savedAt > 0) "Zuletzt gesichert am ${SimpleDateFormat("d. MMMM, HH:mm", Locale.GERMANY).format(Date(savedAt))}."
            else "Noch nie gesichert. Den Speicherort wählst du beim Sichern. Sicherungen der Web-App lassen sich einlesen.",
            Modifier.padding(top = 6.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pill("Sichern", Modifier.weight(1f)) {
                exporter.launch("HG6 Trainings " + SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date()) + ".json")
            }
            Pill("Einlesen", Modifier.weight(1f)) { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }
        }
        error?.let { Text(it, color = C.warn, fontSize = 13.6.sp, modifier = Modifier.padding(top = 6.dp)) }
    }

    pending?.let { items ->
        val fresh = Hg6.history.countNew(items)
        AlertDialog(
            onDismissRequest = { pending = null },
            containerColor = C.card,
            text = {
                Text(
                    "${items.size} ${if (items.size == 1) "Training" else "Trainings"} in der Datei, davon $fresh neu. Einlesen?",
                    color = C.text,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Hg6.history.merge(items, Hg6.workout.id)
                    pending = null
                    Hg6.status("Sicherung eingelesen: $fresh neu")
                }) { Text("Einlesen", color = C.cyan) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Abbrechen", color = C.muted) } },
        )
    }
}

@Composable
private fun LogDetails() {
    var open by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 22.dp)) {
        Text(
            (if (open) "▼ " else "▶ ") + "Protokoll für die Fehlersuche",
            fontSize = 13.6.sp, color = C.muted, modifier = Modifier.clickable { open = !open },
        )
        if (open) {
            Pill("Protokoll kopieren", Modifier.padding(top = 10.dp)) { copyLog(ctx) }
            Text(
                Hg6.logText(),
                Modifier
                    .padding(top = 12.dp)
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(C.card)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                fontSize = 11.2.sp, fontFamily = FontFamily.Monospace, color = C.text,
            )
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

fun copyLog(ctx: Context) {
    val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText("HG6-Protokoll", "HG6 Laufband – Protokoll\n" + Hg6.logText()))
    Hg6.status("Protokoll kopiert")
}
