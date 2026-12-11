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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import de.fabio.laufband.ui.C
import de.fabio.laufband.ui.LaufbandTheme
import de.fabio.laufband.ui.ProfileScreen
import de.fabio.laufband.ui.PulsePicker
import de.fabio.laufband.ui.TrainScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { LaufbandTheme { Root() } }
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
private fun Root() {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf(false) }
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

    // Bildschirm an lassen, solange das Band läuft
    Hg6.rev
    val moving = Hg6.treadmill.ready && Hg6.treadmill.belt() == Treadmill.Belt.MOVING
    val view = LocalView.current
    DisposableEffect(moving) {
        view.keepScreenOn = moving
        onDispose { view.keepScreenOn = false }
    }

    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = C.cyan, selectedTextColor = C.cyan, indicatorColor = C.pill,
        unselectedIconColor = C.muted, unselectedTextColor = C.muted,
    )
    Scaffold(
        containerColor = C.bg,
        bottomBar = {
            NavigationBar(containerColor = C.card) {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 }, colors = itemColors,
                    icon = { TachoIcon() }, label = { Text("Training") },
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 }, colors = itemColors,
                    icon = { PersonIcon() }, label = { Text("Profil") },
                )
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (tab == 0) {
                TrainScreen(
                    onConnectBand = { withBluetooth { Hg6.treadmill.connect() } },
                    onPickPulse = { withBluetooth { picker = true } },
                )
            } else {
                ProfileScreen()
            }
        }
    }
    if (picker) PulsePicker { picker = false }
}

@Composable
private fun TachoIcon() {
    val color = androidx.compose.material3.LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val s = size.minDimension
        val w = s * 0.11f
        drawArc(
            color = color, startAngle = 150f, sweepAngle = 240f, useCenter = false,
            topLeft = Offset(w, w), size = Size(s - 2 * w, s - 2 * w),
            style = Stroke(width = w, cap = StrokeCap.Round),
        )
        drawLine(color, Offset(s / 2, s / 2), Offset(s * 0.72f, s * 0.32f), strokeWidth = w, cap = StrokeCap.Round)
    }
}

@Composable
private fun PersonIcon() {
    val color = androidx.compose.material3.LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val s = size.minDimension
        drawCircle(color, radius = s * 0.2f, center = Offset(s / 2, s * 0.32f))
        drawArc(
            color = color, startAngle = 180f, sweepAngle = 180f, useCenter = true,
            topLeft = Offset(s * 0.18f, s * 0.6f), size = Size(s * 0.64f, s * 0.64f),
        )
    }
}
