package io.github.saeidh.ketab

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** The user's choices, kept on the phone. The interface language is kept by AppCompat (per-app language). */
class Settings private constructor(context: Context) {
  private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

  private val _theme = MutableStateFlow(ThemeMode.entries[prefs.getInt("theme", 0).coerceIn(0, 2)])
  val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

  /** Use the phone's wallpaper colours (Android 12+) instead of Ketab's own. */
  private val _wallpaper = MutableStateFlow(prefs.getBoolean("wallpaper_colors", false))
  val wallpaper: StateFlow<Boolean> = _wallpaper.asStateFlow()

  /** Keep opened images, PDFs and their text under Recent (on the phone only). */
  private val _history = MutableStateFlow(prefs.getBoolean("history", true))
  val history: StateFlow<Boolean> = _history.asStateFlow()

  /** Look for model updates once a week (off at first). */
  private val _modelsWeekly = MutableStateFlow(prefs.getBoolean("models_weekly", false))
  val modelsWeekly: StateFlow<Boolean> = _modelsWeekly.asStateFlow()

  /** When the app last looked for model updates (ms since 1970). */
  val modelsChecked: Long get() = prefs.getLong("models_checked", 0L)

  /** Look for a new version of the app once a week (off at first). */
  private val _appWeekly = MutableStateFlow(prefs.getBoolean("app_weekly", false))
  val appWeekly: StateFlow<Boolean> = _appWeekly.asStateFlow()

  val appChecked: Long get() = prefs.getLong("app_checked", 0L)

  private val _onboarded = MutableStateFlow(prefs.getBoolean("onboarded", false))
  val onboarded: StateFlow<Boolean> = _onboarded.asStateFlow()

  fun setTheme(mode: ThemeMode) {
    prefs.edit().putInt("theme", mode.ordinal).apply()
    _theme.value = mode
  }

  fun setWallpaper(on: Boolean) {
    prefs.edit().putBoolean("wallpaper_colors", on).apply()
    _wallpaper.value = on
  }

  fun setHistory(keep: Boolean) {
    prefs.edit().putBoolean("history", keep).apply()
    _history.value = keep
  }

  fun setModelsWeekly(on: Boolean) {
    prefs.edit().putBoolean("models_weekly", on).apply()
    _modelsWeekly.value = on
  }

  fun setModelsChecked(time: Long) {
    prefs.edit().putLong("models_checked", time).apply()
  }

  fun setAppWeekly(on: Boolean) {
    prefs.edit().putBoolean("app_weekly", on).apply()
    _appWeekly.value = on
  }

  fun setAppChecked(time: Long) {
    prefs.edit().putLong("app_checked", time).apply()
  }

  fun setOnboarded() {
    prefs.edit().putBoolean("onboarded", true).apply()
    _onboarded.value = true
  }

  companion object {
    @Volatile private var instance: Settings? = null

    fun get(context: Context): Settings =
      instance ?: synchronized(this) { instance ?: Settings(context.applicationContext).also { instance = it } }
  }
}
