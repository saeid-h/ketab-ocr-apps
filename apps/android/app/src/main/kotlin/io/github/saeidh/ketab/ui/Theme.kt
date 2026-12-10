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

private val Teal = Color(0xFF0F5257)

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
fun KetabTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
  val dark = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
  }
  val context = LocalContext.current
  val colors = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    dark -> darkColorScheme(primary = Color(0xFF7FD3D8))
    else -> lightColorScheme(primary = Teal)
  }
  // Persian: Vazirmatn throughout (it also carries Latin letters); English: the system font
  val persian = LocalConfiguration.current.locales[0].language == "fa"
  val typography = if (persian) Typography().withFont(Vazirmatn) else Typography()
  MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
