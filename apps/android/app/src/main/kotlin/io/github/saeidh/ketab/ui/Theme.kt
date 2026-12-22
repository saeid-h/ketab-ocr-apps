package io.github.saeidh.ketab.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.ThemeMode

/**
 * The colours of "Proofread" (docs/decisions/0012-proofread-design.md), light and dark. The tertiary colour, a yellow,
 * only ever means "check this", also when the phone's wallpaper colours (Android 12+, an option in Settings) are used.
 */
private val LightColors = lightColorScheme(
  primary = Color(0xFF2346B0), onPrimary = Color.White,
  primaryContainer = Color(0xFFE2E8FA), onPrimaryContainer = Color(0xFF2346B0),
  secondary = Color(0xFF59607A), onSecondary = Color.White,
  secondaryContainer = Color(0xFFE2E8FA), onSecondaryContainer = Color(0xFF13182A),
  tertiary = Color(0xFFC27A00), onTertiary = Color.White,
  tertiaryContainer = Color(0xFFFFE2A8), onTertiaryContainer = Color(0xFF13182A),
  background = Color(0xFFF5F6F8), onBackground = Color(0xFF13182A),
  surface = Color(0xFFF5F6F8), onSurface = Color(0xFF13182A),
  surfaceVariant = Color(0xFFE2E8FA), onSurfaceVariant = Color(0xFF59607A),
  surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
  surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
  surfaceContainerHighest = Color(0xFFDFE3EA),
  outline = Color(0xFF8A91A6), outlineVariant = Color(0xFFD9DDE5),
)

private val DarkColors = darkColorScheme(
  primary = Color(0xFF9DB4FF), onPrimary = Color(0xFF0C1536),
  primaryContainer = Color(0xFF252F50), onPrimaryContainer = Color(0xFF9DB4FF),
  secondary = Color(0xFFA5ADC3), onSecondary = Color(0xFF10131B),
  secondaryContainer = Color(0xFF252F50), onSecondaryContainer = Color(0xFFE8EBF5),
  tertiary = Color(0xFFF0B04D), onTertiary = Color(0xFF10131B),
  tertiaryContainer = Color(0xFFFFE2A8), onTertiaryContainer = Color(0xFF13182A),
  background = Color(0xFF10131B), onBackground = Color(0xFFE8EBF5),
  surface = Color(0xFF10131B), onSurface = Color(0xFFE8EBF5),
  surfaceVariant = Color(0xFF252F50), onSurfaceVariant = Color(0xFFA5ADC3),
  surfaceContainerLowest = Color(0xFF191E2A), surfaceContainerLow = Color(0xFF191E2A),
  surfaceContainer = Color(0xFF191E2A), surfaceContainerHigh = Color(0xFF191E2A),
  surfaceContainerHighest = Color(0xFF090B10),
  outline = Color(0xFF6E768D), outlineVariant = Color(0xFF323A4C),
)

/** "Check this" over the print, which stays readable (multiplied). */
val CheckFill = Color(0xFFFFE2A8)
val CheckInk = Color(0xFFC27A00)
val Corner = RoundedCornerShape(9.dp)

/** Vazirmatn (SIL OFL 1.1): a Persian typeface made for screens; used for the whole interface in Persian. */
private val Vazirmatn = FontFamily(
  Font(R.font.vazirmatn_regular, FontWeight.Normal),
  Font(R.font.vazirmatn_medium, FontWeight.Medium),
  Font(R.font.vazirmatn_bold, FontWeight.Bold),
  Font(R.font.vazirmatn_bold, FontWeight.SemiBold),
)

private fun Typography.withFont(family: FontFamily) = Typography(
  displayLarge = displayLarge.copy(fontFamily = family),
  displayMedium = displayMedium.copy(fontFamily = family),
  displaySmall = displaySmall.copy(fontFamily = family),
  headlineLarge = headlineLarge.copy(fontFamily = family),
  headlineMedium = headlineMedium.copy(fontFamily = family),
  headlineSmall = headlineSmall.copy(fontFamily = family),
  titleLarge = titleLarge.copy(fontFamily = family),
  titleMedium = titleMedium.copy(fontFamily = family),
  titleSmall = titleSmall.copy(fontFamily = family),
  bodyLarge = bodyLarge.copy(fontFamily = family),
  bodyMedium = bodyMedium.copy(fontFamily = family),
  bodySmall = bodySmall.copy(fontFamily = family),
  labelLarge = labelLarge.copy(fontFamily = family),
  labelMedium = labelMedium.copy(fontFamily = family),
  labelSmall = labelSmall.copy(fontFamily = family),
)

@Composable
fun KetabTheme(mode: ThemeMode = ThemeMode.SYSTEM, wallpaper: Boolean = false, content: @Composable () -> Unit) {
  val dark = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
  }
  val context = LocalContext.current
  val own = if (dark) DarkColors else LightColors
  val colors = when {
    wallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
      (if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).copy(
        tertiary = own.tertiary, tertiaryContainer = own.tertiaryContainer, onTertiaryContainer = own.onTertiaryContainer,
      )
    else -> own
  }
  // Persian: Vazirmatn throughout (it also carries Latin letters); English: the system font
  val persian = LocalConfiguration.current.locales[0].language == "fa"
  val typography = if (persian) Typography().withFont(Vazirmatn) else Typography()
  MaterialTheme(colorScheme = colors, typography = typography, shapes = Shapes(small = Corner, medium = Corner), content = content)
}
