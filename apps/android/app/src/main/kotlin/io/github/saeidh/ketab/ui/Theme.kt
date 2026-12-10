package io.github.saeidh.ketab.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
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
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.ThemeMode

/**
 * Ketab's own colours, taken from the icon: deep teal with an amber accent, on warm paper-like surfaces in light
 * mode and soft ink-dark ones in dark mode. The phone's wallpaper colours (Android 12+) are an option in Settings.
 */
private val LightColors = lightColorScheme(
  primary = Color(0xFF0F6168), onPrimary = Color.White,
  primaryContainer = Color(0xFFB4ECEE), onPrimaryContainer = Color(0xFF002022),
  secondary = Color(0xFF4A6365), onSecondary = Color.White,
  secondaryContainer = Color(0xFFD3E6E4), onSecondaryContainer = Color(0xFF071F21),
  tertiary = Color(0xFF8A5100), onTertiary = Color.White,
  tertiaryContainer = Color(0xFFFFDDB8), onTertiaryContainer = Color(0xFF2C1600),
  background = Color(0xFFFBF8F3), onBackground = Color(0xFF1C1B18),
  surface = Color(0xFFFBF8F3), onSurface = Color(0xFF1C1B18),
  surfaceVariant = Color(0xFFE6E2D8), onSurfaceVariant = Color(0xFF4A473F),
  surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F2EB),
  surfaceContainer = Color(0xFFF0ECE4), surfaceContainerHigh = Color(0xFFEAE6DE),
  surfaceContainerHighest = Color(0xFFE4E0D8),
  outline = Color(0xFF7B776D), outlineVariant = Color(0xFFCCC6BA),
)

private val DarkColors = darkColorScheme(
  primary = Color(0xFF83D3D9), onPrimary = Color(0xFF003739),
  primaryContainer = Color(0xFF004F54), onPrimaryContainer = Color(0xFFB4ECEE),
  secondary = Color(0xFFB0CBCD), onSecondary = Color(0xFF1B3436),
  secondaryContainer = Color(0xFF2E4547), onSecondaryContainer = Color(0xFFCCE8E9),
  tertiary = Color(0xFFFFB95F), onTertiary = Color(0xFF4A2800),
  tertiaryContainer = Color(0xFF6A3C00), onTertiaryContainer = Color(0xFFFFDDB8),
  background = Color(0xFF111413), onBackground = Color(0xFFE2E3E0),
  surface = Color(0xFF111413), onSurface = Color(0xFFE2E3E0),
  surfaceVariant = Color(0xFF3F4948), onSurfaceVariant = Color(0xFFBFC8C7),
  surfaceContainerLowest = Color(0xFF0C0F0E), surfaceContainerLow = Color(0xFF191C1B),
  surfaceContainer = Color(0xFF1D2020), surfaceContainerHigh = Color(0xFF272B2A),
  surfaceContainerHighest = Color(0xFF323635),
  outline = Color(0xFF899392), outlineVariant = Color(0xFF3F4948),
)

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
  val colors = when {
    wallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
      if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    dark -> DarkColors
    else -> LightColors
  }
  // Persian: Vazirmatn throughout (it also carries Latin letters); English: the system font
  val persian = LocalConfiguration.current.locales[0].language == "fa"
  val typography = if (persian) Typography().withFont(Vazirmatn) else Typography()
  MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
