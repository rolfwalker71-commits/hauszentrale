package ch.rolfwalker.hauszentrale.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ch.rolfwalker.hauszentrale.ui.theme.Grotesk
import kotlinx.coroutines.delay
import java.time.LocalTime

private val CardTop = Color(0xFF242B36)
private val CardBottom = Color(0xFF1A2029)
private val Digits = Color(0xFFF1F3F6)

/**
 * Flip clock (split-flap): hours and minutes on two cards. It changes once a minute; only then does a card
 * flip for half a second, so it costs next to nothing between flips.
 */
@Composable
fun FlipClock(height: Dp) {
    var time by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            time = LocalTime.now()
            delay(60_000L - (System.currentTimeMillis() % 60_000L) + 20)
        }
    }
    val cardW = height * 1.02f
    Row(
        Modifier.semantics { contentDescription = "Uhr ${time.hour}:${"%02d".format(time.minute)}" },
        horizontalArrangement = Arrangement.spacedBy(height * 0.07f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlipCard("%02d".format(time.hour), cardW, height)
        FlipCard("%02d".format(time.minute), cardW, height)
    }
}

@Composable
private fun FlipCard(value: String, w: Dp, h: Dp) {
    var shown by remember { mutableStateOf(value) }   // value the card had before the flip
    var target by remember { mutableStateOf(value) }
    val p = remember { Animatable(1f) }
    LaunchedEffect(value) {
        if (value == target) return@LaunchedEffect
        shown = target; target = value
        p.snapTo(0f)
        p.animateTo(0.5f, tween(240, easing = FastOutLinearInEasing))
        p.animateTo(1f, tween(260, easing = LinearOutSlowInEasing))
        shown = value
    }
    val prog = p.value
    val half = h / 2
    val density = LocalDensity.current
    Box(Modifier.size(w, h)) {
        // static halves: top shows the new value, bottom the old one until the flap lands
        Half(target, w, h, top = true)
        Half(if (prog >= 1f) target else shown, w, h, top = false)
        // falling flap: old top half, then new bottom half
        if (prog < 0.5f) Half(shown, w, h, top = true, Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(0.5f, 1f); rotationX = -180f * prog; cameraDistance = 12 * density.density
        })
        else if (prog < 1f) Half(target, w, h, top = false, Modifier.graphicsLayer {
            transformOrigin = TransformOrigin(0.5f, 0f); rotationX = 180f * (1f - prog); cameraDistance = 12 * density.density
        })
        // hinge
        Box(Modifier.offset(y = half - 1.dp).width(w).height(2.dp).background(Color(0xFF0B0E12)))
    }
}

@Composable
private fun Half(text: String, w: Dp, h: Dp, top: Boolean, modifier: Modifier = Modifier) {
    val half = h / 2
    val shape = if (top) RoundedCornerShape(topStart = h * 0.07f, topEnd = h * 0.07f) else RoundedCornerShape(bottomStart = h * 0.07f, bottomEnd = h * 0.07f)
    Box(
        modifier.offset(y = if (top) 0.dp else half).size(w, half).clipToBounds()
            .background(Brush.verticalGradient(if (top) listOf(CardTop, CardTop.copy(red = 0.13f)) else listOf(CardBottom, CardBottom.copy(red = 0.09f))), shape),
    ) {
        Column(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(y = if (top) 0.dp else -half).size(w, h), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            val fs = with(LocalDensity.current) { (h * 0.84f).toSp() }
            Text(text, fontFamily = Grotesk, fontWeight = FontWeight.SemiBold, fontSize = fs / LocalDensity.current.fontScale, color = Digits, maxLines = 1, style = androidx.compose.ui.text.TextStyle(lineHeight = fs / LocalDensity.current.fontScale, platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false), lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.Both)), softWrap = false, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
