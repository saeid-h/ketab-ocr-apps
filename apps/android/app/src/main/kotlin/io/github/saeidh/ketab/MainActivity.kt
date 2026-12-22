package io.github.saeidh.ketab

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.graphics.Color
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.ui.KetabApp
import io.github.saeidh.ketab.ui.KetabTheme
import io.github.saeidh.ketab.ui.ModelUpdateDialogs

class MainActivity : AppCompatActivity() {
  private val model: OcrViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    CrashLog.start(applicationContext)
    ActiveModels.updates(applicationContext)  // gives up an update the app crashed with twice
    if (savedInstanceState == null) {
      ActiveModels.weeklyCheck(applicationContext)
      AppUpdater.weeklyCheck(applicationContext)
    }
    // the app starts in Farsi whatever the phone's language; a language chosen in Settings (or in the
    // system's per-app language setting) is stored and kept. Called after super.onCreate: on Android 13+ AppCompat
    // needs a created activity to reach the system; the activity is recreated in Farsi once, on first launch.
    if (AppCompatDelegate.getApplicationLocales().isEmpty) {
      AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fa"))
    }
    enableEdgeToEdge()
    if (savedInstanceState == null) handleShare(intent)
    setContent {
      val theme by Settings.get(this).theme.collectAsStateWithLifecycle()
      val dark = when (theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
      }
      // status and navigation bar icons follow the app's theme, not only the phone's
      DisposableEffect(dark) {
        val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        onDispose {}
      }
      val wallpaper by Settings.get(this).wallpaper.collectAsStateWithLifecycle()
      KetabTheme(theme, wallpaper) {
        KetabApp(model)
        ModelUpdateDialogs()
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleShare(intent)
  }

  /** An image or PDF shared to the app ("Share" → Ketab OCR) or opened with it ("Open with") opens straight away. */
  private fun handleShare(intent: Intent?) {
    when (intent?.action) {
      Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(model::open)
      Intent.ACTION_VIEW -> intent.data?.let(model::open)
    }
  }
}
