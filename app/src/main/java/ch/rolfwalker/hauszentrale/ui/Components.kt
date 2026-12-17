package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import ch.rolfwalker.hauszentrale.ui.theme.Hz

/**
 * Focusable and clickable for remote and touch. Focus = slight zoom and a white ring.
 * OK held down (or the menu key) calls [onLongClick].
 */
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(14.dp),
    focusScale: Float = 1.04f,
    ring: Color = Hz.accent,
    onLongClick: (() -> Unit)? = null,
    onFocus: (Boolean) -> Unit = {},
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var longFired by remember { mutableStateOf(false) }
    Box(
        modifier
            .onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
            .graphicsLayer { val s = if (focused) focusScale else 1f; scaleX = s; scaleY = s }
            .drawWithContent {
                drawContent()
                if (focused) {
                    // ring outside the element with a small gap: clearly visible on light and dark tiles
                    val gap = 3.dp.toPx(); val w = 2.dp.toPx()
                    val o = shape.createOutline(Size(size.width + 2 * gap, size.height + 2 * gap), layoutDirection, this)
                    translate(-gap, -gap) { drawOutline(o, ring.copy(alpha = ring.alpha * 0.75f), style = Stroke(w)) }
                }
            }
            .clip(shape)
            .onPreviewKeyEvent { e ->
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                when {
                    onLongClick != null && e.key == Key.Menu && e.type == KeyEventType.KeyUp -> { onLongClick(); true }
                    onLongClick != null && ok && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.isLongPress -> { longFired = true; onLongClick(); true }
                    ok && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0 -> true
                    ok && e.type == KeyEventType.KeyUp && longFired -> { longFired = false; true }
                    else -> false
                }
            }
            .clickable(onClick = onClick),
    ) { content(focused) }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, focused: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .background(if (focused) Color(0xE62C3542) else Hz.glass, RoundedCornerShape(14.dp))
            .border(1.dp, Hz.glassBorder, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun CardHeader(icon: ImageVector, title: String, tag: String? = null, warnings: Int = 0) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Color(0xFFC9D1DC), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(7.dp))
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, modifier = Modifier.weight(1f))
        if (warnings > 0) Row(
            Modifier.background(Hz.warn.copy(alpha = 0.16f), RoundedCornerShape(50)).border(1.dp, Hz.warn.copy(alpha = 0.55f), RoundedCornerShape(50)).padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(Hz.warn, 6.dp); Spacer(Modifier.width(4.dp))
            Text(if (warnings == 1) "1 Warnung" else "$warnings Warnungen", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Hz.warnText)
        }
        if (tag != null) Text(
            tag, fontSize = 8.5.sp, color = Hz.muted,
            modifier = Modifier.border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

/** Ring gauge 0–100 with a label in the middle. */
@Composable
fun Ring(percent: Double, color: Color, label: String, size: Dp = 46.dp, stroke: Dp = 4.5.dp, caption: String? = null, labelSize: Int = 11) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val sw = stroke.toPx()
                val inset = sw / 2
                val arcSize = Size(this.size.width - sw, this.size.height - sw)
                drawArc(Hz.track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(sw))
                drawArc(color, -90f, (360 * (percent / 100.0).coerceIn(0.0, 1.0)).toFloat(), false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round))
            }
            Text(label, fontSize = labelSize.sp, fontWeight = FontWeight.SemiBold, color = Hz.text, textAlign = TextAlign.Center)
        }
        if (caption != null) Text(caption, fontSize = 9.sp, color = Hz.muted)
    }
}

@Composable
fun Dot(color: Color, size: Dp = 6.dp) = Box(Modifier.size(size).background(color, CircleShape))

@Composable
fun StatusLine(ok: Boolean?, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(when (ok) { true -> Hz.ok; false -> Hz.warn; null -> Hz.faint })
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 10.sp, color = if (ok == false) Hz.warnText else Hz.text.copy(alpha = 0.85f), maxLines = 1)
    }
}

@Composable
fun Pill(text: String, warn: Boolean) {
    val c = if (warn) Hz.warn else Hz.ok
    Row(
        Modifier.background(c.copy(alpha = 0.15f), RoundedCornerShape(50)).border(1.dp, c.copy(alpha = 0.4f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(c)
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (warn) Hz.warnText else Hz.okText)
    }
}

@Composable
fun BigNumber(text: String, color: Color = Hz.text, size: Int = 18) =
    Text(text, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = size.sp, color = color, maxLines = 1)

/** A screen with a title, used for details and settings (TV and phone). */
@Composable
fun Page(title: String, onBack: () -> Unit, tv: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Hz.ground).padding(horizontal = if (tv) 48.dp else 16.dp, vertical = if (tv) 24.dp else 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!tv) Focusable(onBack, shape = CircleShape) {
                Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, "Zurück", tint = Hz.text, modifier = Modifier.padding(10.dp))
            }
            Text(title, fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = if (tv) 26.sp else 22.sp, color = Hz.text, modifier = Modifier.padding(start = if (tv) 0.dp else 4.dp))
        }
        Spacer(Modifier.size(if (tv) 14.dp else 8.dp))
        Column(Modifier.fillMaxWidth().weight(1f), content = content)
    }
}

@Composable
fun ActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, icon: ImageVector? = null) {
    Focusable(onClick, modifier, shape = RoundedCornerShape(10.dp), focusScale = 1.06f) { f ->
        Row(
            Modifier.background(
                when { f -> Hz.accent; primary -> Color.White; else -> Color(0x1AFFFFFF) }, RoundedCornerShape(10.dp),
            ).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) { Icon(icon, null, tint = if (primary || f) Color(0xFF0B0E13) else Hz.text, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(6.dp)) }
            Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (primary || f) Color(0xFF0B0E13) else Hz.text)
        }
    }
}
