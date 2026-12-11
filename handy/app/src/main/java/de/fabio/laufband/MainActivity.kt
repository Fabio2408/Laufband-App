package de.fabio.laufband

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import de.fabio.laufband.ui.ActionBar
import de.fabio.laufband.ui.Backdrop
import de.fabio.laufband.ui.C
import de.fabio.laufband.ui.Countdown
import de.fabio.laufband.ui.Header
import de.fabio.laufband.ui.LaufbandTheme
import de.fabio.laufband.ui.NavBar
import de.fabio.laufband.ui.PulsePicker
import de.fabio.laufband.ui.StatusLine
import de.fabio.laufband.ui.TrainView
import de.fabio.laufband.ui.historyItems
import de.fabio.laufband.ui.profileItems

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val start = Demo.apply(intent) ?: 0
        setContent { LaufbandTheme { Root(start) } }
    }
}

/** Bluetooth-Berechtigungen (ohne Standort) und Benachrichtigungen. */
private object Perms {
    fun needed(): Array<String> = buildList {
        add(Manifest.permission.BLUETOOTH_SCAN)
        add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    fun ble(ctx: Context): Boolean = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        .all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    fun bluetoothOn(ctx: Context): Boolean =
        ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
}

@Composable
private fun Root(startTab: Int) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    var picker by remember { mutableStateOf(false) }
    var bandMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Training?>(null) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Perms.bluetoothOn(ctx)) pending?.invoke() else Hg6.status("Bluetooth ist aus.", true)
        pending = null
    }
    val askPerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Perms.ble(ctx)) {
            Hg6.onPermissions()
            val next = pending
            pending = null
            if (next != null) {
                if (Perms.bluetoothOn(ctx)) next() else {
                    pending = next
                    enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }
            }
        } else {
            pending = null
            Hg6.status("Ohne Bluetooth-Berechtigung findet die App weder Band noch Puls.", true)
        }
    }
    // Erst Berechtigung, dann Bluetooth einschalten, dann die eigentliche Aktion
    val withBluetooth: (() -> Unit) -> Unit = { action ->
        when {
            !Perms.ble(ctx) -> {
                pending = action
                askPerms.launch(Perms.needed())
            }
            !Perms.bluetoothOn(ctx) -> {
                pending = action
                enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
            else -> action()
        }
    }
    LaunchedEffect(Unit) {
        if (Perms.ble(ctx)) Hg6.onPermissions() else askPerms.launch(Perms.needed())
    }

    // Läuft das Band, bleibt die Ansicht beim Training und der Bildschirm an (wie in der Web-App)
    val t = Hg6.treadmill
    val moving = t.ready && t.belt(Hg6.clock) == Treadmill.Belt.MOVING
    LaunchedEffect(moving) { if (moving) tab = 0 }
    val view = LocalView.current
    DisposableEffect(moving) {
        view.keepScreenOn = moving
        onDispose { view.keepScreenOn = false }
    }

    val height = LocalConfiguration.current.screenHeightDp
    val gauge = when {
        height <= 680 -> 164.dp
        height <= 780 -> 196.dp
        else -> 220.dp
    }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val onPulse: () -> Unit = { withBluetooth { picker = true } }
    val onBand: () -> Unit = { if (t.ready) bandMenu = true else withBluetooth { t.connect() } }

    Box(Modifier.fillMaxSize()) {
        Backdrop()
        // Jede Ansicht hat ihre eigene Liste; Kopf und Statuszeile scrollen mit wie in der Web-App
        val lists = listOf(rememberLazyListState(), rememberLazyListState(), rememberLazyListState())
        LazyColumn(
            Modifier.align(Alignment.TopCenter).widthIn(max = 440.dp).fillMaxSize(),
            state = lists[tab],
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = top + 14.dp, bottom = bottom + 172.dp),
        ) {
            item { Header(onPulse = onPulse, onBand = onBand) }
            item { StatusLine() }
            when (tab) {
                0 -> item { TrainView(gauge) }
                1 -> historyItems { deleting = it }
                else -> profileItems(onPulse)
            }
        }
        if (tab == 0) {
            ActionBar(Modifier.align(Alignment.BottomCenter).widthIn(max = 440.dp)) { withBluetooth { t.connect() } }
        }
        NavBar(Modifier.align(Alignment.BottomCenter), tab, locked = moving) { tab = it }
        Countdown(Modifier.align(Alignment.TopCenter))
    }

    if (picker) PulsePicker { picker = false }
    if (bandMenu) {
        AlertDialog(
            onDismissRequest = { bandMenu = false },
            containerColor = C.card,
            title = { Text(t.name ?: "Laufband") },
            text = { Text("Trennen beendet nur die Verbindung. Das Band selbst stoppt dabei nicht.", color = C.muted) },
            confirmButton = { TextButton(onClick = { bandMenu = false; t.disconnect() }) { Text("Trennen", color = C.cyan) } },
            dismissButton = { TextButton(onClick = { bandMenu = false }) { Text("Abbrechen", color = C.muted) } },
        )
    }
    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = C.card,
            text = { Text("Dieses Training löschen?") },
            confirmButton = {
                TextButton(onClick = { Hg6.removeTraining(d.id); deleting = null }) { Text("Löschen", color = C.stop) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Abbrechen", color = C.muted) } },
        )
    }
}
