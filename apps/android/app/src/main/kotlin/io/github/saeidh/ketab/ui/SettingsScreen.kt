package io.github.saeidh.ketab.ui

import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.AppUpdater
import io.github.saeidh.ketab.BuildConfig
import io.github.saeidh.ketab.OcrViewModel
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.Settings
import io.github.saeidh.ketab.ThemeMode

/** Settings, help, credits and licences on one page. */
@Composable
fun SettingsScreen(model: OcrViewModel) {
  val context = LocalContext.current
  val settings = remember { Settings.get(context) }
  val theme by settings.theme.collectAsStateWithLifecycle()
  val history by settings.history.collectAsStateWithLifecycle()
  val wallpaper by settings.wallpaper.collectAsStateWithLifecycle()
  val recent by model.recent.collectAsStateWithLifecycle()
  var historyBytes by remember { mutableLongStateOf(0L) }
  var confirmClear by remember { mutableStateOf(false) }
  LaunchedEffect(recent) { historyBytes = model.historySize() }

  Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Panel {
      Text(stringResource(R.string.language))
      Choice(listOf(R.string.language_fa, R.string.language_en), selected = if (persian()) 0 else 1) { i ->
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(if (i == 0) "fa" else "en"))
      }
      Text(stringResource(R.string.theme))
      Choice(listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark), selected = theme.ordinal) { i ->
        settings.setTheme(ThemeMode.entries[i])
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Toggle(R.string.wallpaper_colors, wallpaper, settings::setWallpaper)
        Note(stringResource(R.string.wallpaper_colors_detail))
      }
    }
    AppUpdatesPanel()
    AppUpdateCard()
    Panel {
      Heading(R.string.models_title)
      ModelUpdatesRows()
    }
    Panel {
      Heading(R.string.book_models)
      BookModelsRows()
    }
    Panel {
      Toggle(R.string.keep_recent, history, settings::setHistory)
      Note(stringResource(R.string.keep_recent_detail))
      SideButton(
        stringResource(R.string.clear_recent, stringResource(R.string.megabytes, String.format(LocalConfiguration.current.locales[0], "%.1f", historyBytes / 1e6))),
        enabled = recent.isNotEmpty(),
      ) { confirmClear = true }
    }
    Fold(R.string.help) { HelpRows() }
    Fold(R.string.about) { AboutRows() }
    Panel {
      Heading(R.string.about_privacy_title)
      Text(stringResource(R.string.about_privacy))
    }
  }
  if (confirmClear) Confirm(stringResource(R.string.clear_recent_confirm), R.string.delete, { confirmClear = false }) { model.clearHistory() }
}

@Composable
private fun AppUpdatesPanel() {
  val context = LocalContext.current
  val settings = remember { Settings.get(context) }
  val weekly by settings.appWeekly.collectAsStateWithLifecycle()
  val state by AppUpdater.state.collectAsStateWithLifecycle()
  val answer = (state as? AppUpdater.State.Idle)?.answer ?: 0
  Panel {
    Heading(R.string.app_updates)
    Text(stringResource(R.string.app_version, BuildConfig.VERSION_NAME))
    if (state is AppUpdater.State.Idle) {
      SideButton(stringResource(R.string.app_check), enabled = answer != R.string.app_checking) { AppUpdater.check(context) }
    }
    if (answer != 0) Text(stringResource(answer))
    Toggle(R.string.app_weekly, weekly, settings::setAppWeekly)
    Note(stringResource(R.string.app_privacy))
  }
}

/** The new version, on the first screen and in Settings, until the user takes it or says later. */
@Composable
fun AppUpdateCard() {
  val context = LocalContext.current
  val state by AppUpdater.state.collectAsStateWithLifecycle()
  val update = when (val s = state) {
    is AppUpdater.State.Idle -> return
    is AppUpdater.State.Offer -> s.update
    is AppUpdater.State.Downloading -> s.update
    is AppUpdater.State.Ready -> s.update
  }
  Panel {
    Text(stringResource(R.string.app_offer, update.version, maxOf(1, Math.round(update.size / 1e6).toInt())), fontWeight = FontWeight.SemiBold)
    update.news[if (persian()) "fa" else "en"]?.let { Text(it) }
    when (val s = state) {
      is AppUpdater.State.Downloading -> {
        LinearProgressIndicator(progress = { if (update.size > 0) s.done.toFloat() / update.size else 0f }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(R.string.book_models_progress, megabytes(s.done), megabytes(update.size)), Modifier.weight(1f))
          TextButton(AppUpdater::cancel) { Text(stringResource(R.string.cancel)) }
        }
      }
      else -> {
        if (s is AppUpdater.State.Offer && s.failed) Warning(stringResource(R.string.app_failed))
        Note(stringResource(R.string.app_offer_note))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          if (s is AppUpdater.State.Ready) MainButton(stringResource(R.string.app_install)) { AppUpdater.install(context, s) }
          else MainButton(stringResource(R.string.app_get)) { AppUpdater.download(context, update) }
          SideButton(stringResource(R.string.app_later)) { AppUpdater.later() }
        }
      }
    }
  }
}

@Composable
fun Heading(title: Int) = Text(stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

@Composable
fun Toggle(label: Int, on: Boolean, set: (Boolean) -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Text(stringResource(label), Modifier.weight(1f))
    Switch(on, set)
  }
}

@Composable
private fun Fold(title: Int, content: @Composable () -> Unit) {
  var open by rememberSaveable { mutableStateOf(false) }
  Panel {
    Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
      Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
    }
    if (open) content()
  }
}

@Composable
private fun Choice(options: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
  SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    options.forEachIndexed { i, label ->
      SegmentedButton(i == selected, { onSelect(i) }, SegmentedButtonDefaults.itemShape(i, options.size, Corner)) { Text(stringResource(label)) }
    }
  }
}
