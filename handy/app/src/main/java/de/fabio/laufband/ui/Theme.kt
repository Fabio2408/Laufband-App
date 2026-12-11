package de.fabio.laufband.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.fabio.laufband.R

/** Farben aus dem CSS der Web-App. */
object C {
    val card = Color(0xFF17181C)
    val pill = Color(0xFF3A3C43)
    val line = Color(0x1AFFFFFF)                 // rgba(255,255,255,.1)
    val text = Color(0xFFF2F3F5)
    val muted = Color(0xFFA9ADB6)
    val cyan = Color(0xFF16BFFF)
    val green = Color(0xFF78CF16)
    val purple = Color(0xFFA94CEC)
    val flame = Color(0xFFE0533D)
    val stop = Color(0xFFCF1C0F)
    val warn = Color(0xFFFFB020)
    val rail = Color(0xFF2E3036)
    val step = Color(0xFF2C2E35)                 // runde −/+ Tasten
    val icoInk = Color(0xFF111215)
    val glass5 = Color(0x0DFFFFFF)               // rgba(255,255,255,.05)
    val glass4 = Color(0x0AFFFFFF)               // rgba(255,255,255,.04)
    val glass13 = Color(0x21FFFFFF)              // rgba(255,255,255,.13)
}

/** DM Sans mit gleich breiten Ziffern, wie „HG6 Sans“ + „HG6 Ziffern“ in der Web-App (OFL). */
val Sans = FontFamily(
    Font(R.font.hg6_sans_regular, FontWeight.Normal),
    Font(R.font.hg6_sans_medium, FontWeight.Medium),
    Font(R.font.hg6_sans_bold, FontWeight.Bold),
)

/** Countdown-Ziffern: Inter Display Black Italic (OFL). */
val CountFont = FontFamily(Font(R.font.hg6_count, FontWeight.Black, FontStyle.Italic))

@Composable
fun LaufbandTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.cyan, background = Color(0xFF1B212C), surface = C.card,
            onSurface = C.text, onBackground = C.text, error = C.stop,
        ),
    ) {
        CompositionLocalProvider(
            LocalTextStyle provides TextStyle(fontFamily = Sans, fontSize = 16.sp, color = C.text),
            content = content,
        )
    }
}

/** Zahl groß, Einheit klein (wie <small> in der Web-App: 0,62 em, mittel, grau). */
fun withUnit(value: String, unit: String, size: TextUnit) = buildAnnotatedString {
    append(value)
    append(" ")
    withStyle(SpanStyle(fontSize = size * 0.62f, fontWeight = FontWeight.Medium, color = C.muted)) { append(unit) }
}

/** Abstand nach oben verringern wie ein negativer CSS-Rand. */
fun Modifier.pullUp(by: Dp) = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val d = by.roundToPx()
    layout(p.width, (p.height - d).coerceAtLeast(0)) { p.place(0, -d) }
}

private fun Color.brighter(f: Float) = Color(
    (red * f).coerceAtMost(1f), (green * f).coerceAtMost(1f), (blue * f).coerceAtMost(1f), alpha,
)

/** Pillen-Taste wie `button` in der Web-App: fett, ganz gerundet, beim Drücken heller, deaktiviert 40 %. */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = C.pill,
    textColor: Color = C.text,
    fontSize: TextUnit = 16.sp,
    enabled: Boolean = true,
    padding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(percent = 50))
            .background(if (pressed && enabled) color.brighter(1.25f) else color)
            .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
            .padding(padding),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = fontSize, fontWeight = FontWeight.Bold, color = textColor, textAlign = TextAlign.Center)
    }
}

/** Runde −/+ Taste (Hintergrund #2c2e35, Zeichen normal). */
@Composable
fun RoundStep(text: String, size: Dp, fontSize: TextUnit, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        Modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (pressed && enabled) C.step.brighter(1.25f) else C.step)
            .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = fontSize, fontWeight = FontWeight.Normal)
    }
}

/** `.card`: #17181c, Radius 26, Innenabstand 18/20. */
@Composable
fun Card(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(C.card).padding(padding),
        content = content,
    )
}

/** Grauer Hinweistext (`.muted`: 0,85 rem). */
@Composable
fun Muted(text: String, modifier: Modifier = Modifier, size: TextUnit = 13.6.sp, align: TextAlign? = null) {
    Text(text, modifier, color = C.muted, fontSize = size, textAlign = align, lineHeight = size * 1.35f)
}

/** Umschalter `.seg`: Rahmen, gewählte Taste hell hinterlegt. */
@Composable
fun Seg(options: List<String>, selected: Int, modifier: Modifier = Modifier, enabled: List<Boolean>? = null, onSelect: (Int) -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .border(1.dp, C.line, RoundedCornerShape(percent = 50))
            .background(C.glass4)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            val ok = enabled?.getOrNull(i) ?: true
            Box(
                Modifier
                    .weight(1f)
                    .alpha(if (ok) 1f else 0.4f)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (on) C.glass13 else Color.Transparent)
                    .clickable(enabled = ok) { onSelect(i) }
                    .padding(7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, fontSize = 14.4.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) C.text else C.muted,
                )
            }
        }
    }
}

/** Überschrift einer Ansicht (`h2`). */
@Composable
fun Title(text: String) {
    Text(
        text, fontSize = 21.6.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 14.dp, bottom = 16.dp),
    )
}

/** Kleine Überschrift in Karten (`h3`). */
@Composable
fun Sub(text: String) {
    Text(text, fontSize = 14.4.sp, fontWeight = FontWeight.Medium)
}

/** Volle Breite, 58 hoch (`.primary`). */
@Composable
fun Primary(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Pill(text, modifier.fillMaxWidth().height(58.dp), fontSize = 17.6.sp, padding = PaddingValues(0.dp), onClick = onClick)
}
