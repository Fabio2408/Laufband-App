package de.fabio.laufband.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Farben der Web-App, damit beide gleich aussehen. */
object C {
    val bg = Color(0xFF1B212C)
    val card = Color(0xFF17181C)
    val pill = Color(0xFF3A3C43)
    val line = Color(0x1AFFFFFF)
    val text = Color(0xFFF2F3F5)
    val muted = Color(0xFFA9ADB6)
    val cyan = Color(0xFF16BFFF)
    val green = Color(0xFF78CF16)
    val purple = Color(0xFFA94CEC)
    val stop = Color(0xFFCF1C0F)
    val warn = Color(0xFFFFB020)
}

/** Ziffern gleich breit, damit Zahlen beim Hochzählen nicht springen. */
val Num = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun LaufbandTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.cyan,
            onPrimary = Color.Black,
            secondary = C.green,
            background = C.bg,
            onBackground = C.text,
            surface = C.card,
            onSurface = C.text,
            surfaceVariant = C.pill,
            onSurfaceVariant = C.muted,
            error = C.stop,
        ),
        content = content,
    )
}

/** Große Pillen-Taste wie in Samsung Health. */
@Composable
fun PillButton(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    textColor: Color = Color.White,
    enabled: Boolean = true,
    height: Int = 64,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(height.dp)
            .clip(RoundedCornerShape((height / 2).dp))
            .background(if (enabled) color else C.pill)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = if (height >= 60) 20.sp else 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) textColor else C.muted,
        )
    }
}

/** Runde Taste für schneller/langsamer. */
@Composable
fun RoundButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(C.pill)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 32.sp, fontWeight = FontWeight.Medium, color = if (enabled) C.text else C.muted)
    }
}
