package io.github.saeidh.ketab.ui

import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import io.github.saeidh.ketab.OcrViewModel
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.Settings
import io.github.saeidh.ketab.ThemeMode

@Composable
fun SettingsScreen(model: OcrViewModel, modifier: Modifier, onInfo: (Info) -> Unit) {
  val context = LocalContext.current
  val settings = remember { Settings.get(context) }
  val theme by settings.theme.collectAsState()
  val history by settings.history.collectAsState()
  val wallpaper by settings.wallpaper.collectAsState()
  val recent by model.recent.collectAsState()
  val persian = LocalConfiguration.current.locales[0].language == "fa"
  var historyBytes by remember { mutableLongStateOf(0L) }
  var confirmClear by remember { mutableStateOf(false) }
  LaunchedEffect(recent) { historyBytes = model.historySize() }

  Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Section(R.string.settings_appearance) {
      Text(stringResource(R.string.language), style = MaterialTheme.typography.bodyMedium)
      Choice(
        listOf(R.string.language_fa, R.string.language_en),
        selected = if (persian) 0 else 1,
      ) { i -> AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(if (i == 0) "fa" else "en")) }
      Text(stringResource(R.string.theme), style = MaterialTheme.typography.bodyMedium)
      Choice(
        listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark),
        selected = theme.ordinal,
      ) { i -> settings.setTheme(ThemeMode.entries[i]) }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ListItem(
          headlineContent = { Text(stringResource(R.string.wallpaper_colors)) },
          supportingContent = { Text(stringResource(R.string.wallpaper_colors_detail)) },
          trailingContent = { Switch(checked = wallpaper, onCheckedChange = settings::setWallpaper) },
        )
      }
    }

    Section(R.string.settings_privacy) {
      ListItem(
        headlineContent = { Text(stringResource(R.string.keep_recent)) },
        supportingContent = { Text(stringResource(R.string.keep_recent_detail)) },
        trailingContent = { Switch(checked = history, onCheckedChange = settings::setHistory) },
      )
      OutlinedButton(onClick = { confirmClear = true }, enabled = recent.isNotEmpty()) {
        Text(stringResource(R.string.clear_recent, megabytesText(historyBytes)))
      }
    }

    Section(R.string.book_models) { BookModelsCard(title = false) }

    Section(R.string.settings_help) {
      ListItem(
        headlineContent = { Text(stringResource(R.string.help)) },
        leadingContent = { Icon(Icons.AutoMirrored.Filled.HelpOutline, null) },
        modifier = Modifier.clickableRow { onInfo(Info.HELP) },
      )
      ListItem(
        headlineContent = { Text(stringResource(R.string.full_manual)) },
        leadingContent = { Icon(Icons.AutoMirrored.Filled.MenuBook, null) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
        modifier = Modifier.clickableRow {
          openUrl(context, "$REPO/blob/main/docs/manuals/android/${if (persian) "fa" else "en"}.md")
        },
      )
      ListItem(
        headlineContent = { Text(stringResource(R.string.about)) },
        supportingContent = { Text(stringResource(R.string.about_short)) },
        leadingContent = { Icon(Icons.Filled.Info, null) },
        modifier = Modifier.clickableRow { onInfo(Info.ABOUT) },
      )
    }
  }

  if (confirmClear) {
    AlertDialog(
      onDismissRequest = { confirmClear = false },
      text = { Text(stringResource(R.string.clear_recent_confirm)) },
      confirmButton = {
        TextButton(onClick = { confirmClear = false; model.clearHistory() }) { Text(stringResource(R.string.delete)) }
      },
      dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
    )
  }
}

@Composable
private fun Section(title: Int, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    content()
    HorizontalDivider(Modifier.padding(top = 8.dp))
  }
}

@Composable
private fun Choice(options: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
  SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    options.forEachIndexed { i, label ->
      SegmentedButton(
        selected = i == selected,
        onClick = { onSelect(i) },
        shape = SegmentedButtonDefaults.itemShape(i, options.size),
      ) { Text(stringResource(label)) }
    }
  }
}

private fun Modifier.clickableRow(onClick: () -> Unit) = this.clickable(onClick = onClick)

@Composable
private fun megabytesText(bytes: Long): String =
  stringResource(R.string.megabytes, String.format(LocalConfiguration.current.locales[0], "%.1f", bytes / 1e6))
