package ch.rolfwalker.hauszentrale.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.unit.em
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import ch.rolfwalker.hauszentrale.R

object Hz {
    val ground = Color(0xFF07090D)
    val glass = Color(0x9E161C26)
    val glassBorder = Color(0x17FFFFFF)
    val text = Color(0xFFEEF1F5)
    val muted = Color(0xFFA9B2BE)
    val faint = Color(0xFF7D8796)
    val accent = Color(0xFFF2A541)
    val ok = Color(0xFF47C68A)
    val okText = Color(0xFF8BE8BC)
    val warn = Color(0xFFFF8A3D)
    val warnText = Color(0xFFFFBE8C)
    val blue = Color(0xFF5B9BFF)
    val violet = Color(0xFFA98BFF)
    val teal = Color(0xFF4FD1C5)
    val track = Color(0x1AFFFFFF)
    val deepBlue = Color(0xFF1A3F73)
}

// Barlow: Barlow Semi Condensed: technical, tall letters, five weights (static files, OFL).
private val Barlow = FontFamily(
    Font(R.font.barlow_light, FontWeight.Light), Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_bold, FontWeight.Bold),
)
val Grotesk = Barlow
val Inter = Barlow

@Composable
fun HauszentraleTheme(content: @Composable () -> Unit) {
    val base = Typography()
    fun TextStyle.i() = copy(fontFamily = Inter)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Hz.accent, onPrimary = Color(0xFF1A1206),
            secondary = Hz.blue, background = Hz.ground, surface = Color(0xFF12161D), onSurface = Hz.text,
            surfaceVariant = Color(0xFF1C222B), onSurfaceVariant = Hz.muted, error = Hz.warn,
            surfaceContainer = Color(0xFF161B23), surfaceContainerHigh = Color(0xFF1C222B), surfaceContainerHighest = Color(0xFF232A35),
            outline = Color(0xFF3A4452),
        ),
        typography = Typography(
            displayLarge = base.displayLarge.copy(fontFamily = Grotesk), displayMedium = base.displayMedium.copy(fontFamily = Grotesk),
            displaySmall = base.displaySmall.copy(fontFamily = Grotesk), headlineLarge = base.headlineLarge.copy(fontFamily = Grotesk),
            headlineMedium = base.headlineMedium.copy(fontFamily = Grotesk), headlineSmall = base.headlineSmall.copy(fontFamily = Grotesk),
            titleLarge = base.titleLarge.i(), titleMedium = base.titleMedium.i(), titleSmall = base.titleSmall.i(),
            bodyLarge = base.bodyLarge.i(), bodyMedium = base.bodyMedium.i(), bodySmall = base.bodySmall.i(),
            labelLarge = base.labelLarge.i(), labelMedium = base.labelMedium.i(), labelSmall = base.labelSmall.i(),
        ),
        content = {
            // Barlow Semi Condensed is narrower than Inter at the same size: scale all text up a little.
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, d.fontScale * 1.06f)) {
                ProvideTextStyle(TextStyle(fontFamily = Inter, lineHeight = 1.25.em, color = Hz.text), content)
            }
        },
    )
}
