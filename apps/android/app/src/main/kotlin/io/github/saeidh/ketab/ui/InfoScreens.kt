package io.github.saeidh.ketab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.saeidh.ketab.ActiveModels
import io.github.saeidh.ketab.BuildConfig
import io.github.saeidh.ketab.CrashLog
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.Settings

const val REPO = "https://github.com/saeid-h/ketab-ocr-apps"

@Composable
fun HelpScreen(modifier: Modifier) {
  val context = LocalContext.current
  val persian = LocalConfiguration.current.locales[0].language == "fa"
  Column(
    modifier.verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(stringResource(R.string.help_title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.help_1))
    Text(stringResource(R.string.help_2))
    Text(stringResource(R.string.help_3))
    Text(stringResource(R.string.help_4))
    Text(stringResource(R.string.help_tips_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.help_tip_1))
    Text(stringResource(R.string.help_tip_2))
    Text(stringResource(R.string.help_tip_3))
    Text(stringResource(R.string.help_limits_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.help_limits))
    Button(onClick = { openUrl(context, "$REPO/blob/main/docs/manuals/android/${if (persian) "fa" else "en"}.md") }) {
      Text(stringResource(R.string.full_manual))
    }
    Text(stringResource(R.string.crash_title), style = MaterialTheme.typography.titleMedium)
    val report = remember { CrashLog.read() }
    Text(stringResource(if (report == null) R.string.crash_none else R.string.crash_some))
    if (report != null) {
      val clipboard = LocalClipboardManager.current
      OutlinedButton(onClick = { clipboard.setText(AnnotatedString(report)) }) { Text(stringResource(R.string.crash_copy)) }
    }
    ModelUpdatesSection()
  }
}

/** Help's "Model updates": which models the app reads with, the check, the weekly setting, the way back. */
@Composable
private fun ModelUpdatesSection() {
  val context = LocalContext.current
  val updates = remember { ActiveModels.updates(context) }
  val generation by ActiveModels.generation.collectAsState()
  val status by ActiveModels.status.collectAsState()
  val weekly by Settings.get(context).modelsWeekly.collectAsState()
  val set = remember(generation) { updates.active }
  Text(stringResource(R.string.models_title), style = MaterialTheme.typography.titleMedium)
  Text(stringResource(if (updates.updated) R.string.models_updated else R.string.models_builtin, set.reader, set.tag))
  if (updates.fellBack.isNotEmpty()) Text(stringResource(R.string.models_back, updates.fellBack))
  Text(stringResource(R.string.models_privacy), style = MaterialTheme.typography.bodySmall)
  Button(onClick = { ActiveModels.check(context, fromHelp = true) }, enabled = status != R.string.models_checking) {
    Text(stringResource(R.string.models_check))
  }
  if (status != 0) Text(stringResource(status))
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    Text(stringResource(R.string.models_weekly), Modifier.weight(1f))
    Switch(checked = weekly, onCheckedChange = { Settings.get(context).setModelsWeekly(it) })
  }
  if (updates.updated) {
    OutlinedButton(onClick = { ActiveModels.useBuiltIn(context) }) { Text(stringResource(R.string.models_builtin_button)) }
  }
}

/** The model update's dialogs, over every screen: the offer, the progress, the result. */
@Composable
fun ModelUpdateDialogs() {
  val context = LocalContext.current
  val prompt by ActiveModels.prompt.collectAsState()
  when (val p = prompt) {
    null -> {}
    is ActiveModels.Prompt.Offer -> AlertDialog(
      onDismissRequest = ActiveModels::dismiss,
      title = { Text(stringResource(R.string.models_title)) },
      text = {
        val mb = maxOf(1, Math.round(p.offer.size / 1e6).toInt())
        Text(stringResource(R.string.models_offer, p.offer.models.reader, p.offer.models.tag, mb))
      },
      confirmButton = { TextButton(onClick = { ActiveModels.install(context, p.offer) }) { Text(stringResource(R.string.book_models_download)) } },
      dismissButton = { TextButton(onClick = ActiveModels::dismiss) { Text(stringResource(R.string.cancel)) } },
    )
    is ActiveModels.Prompt.Installing -> AlertDialog(
      onDismissRequest = {},
      title = { Text(stringResource(R.string.models_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          if (p.total < 0) {
            Text(stringResource(R.string.models_testing))
            LinearProgressIndicator(Modifier.fillMaxWidth())
          } else {
            Text(stringResource(R.string.models_downloading, Math.round(p.done / 1e6).toInt(), maxOf(1, Math.round(p.total / 1e6).toInt())))
            LinearProgressIndicator(progress = { if (p.total > 0) p.done.toFloat() / p.total else 0f }, modifier = Modifier.fillMaxWidth())
          }
        }
      },
      confirmButton = {},
      dismissButton = { TextButton(onClick = ActiveModels::cancel) { Text(stringResource(R.string.cancel)) } },
    )
    is ActiveModels.Prompt.Done -> AlertDialog(
      onDismissRequest = ActiveModels::dismiss,
      title = { Text(stringResource(R.string.models_title)) },
      text = { Text(stringResource(R.string.models_done, p.set.reader, p.set.tag)) },
      confirmButton = { TextButton(onClick = ActiveModels::dismiss) { Text(stringResource(R.string.ok)) } },
    )
    is ActiveModels.Prompt.Failed -> AlertDialog(
      onDismissRequest = ActiveModels::dismiss,
      title = { Text(stringResource(R.string.models_title)) },
      text = { Text(stringResource(R.string.models_failed, p.message)) },
      confirmButton = { TextButton(onClick = ActiveModels::dismiss) { Text(stringResource(R.string.ok)) } },
    )
  }
}

@Composable
fun AboutScreen(modifier: Modifier) {
  val context = LocalContext.current
  Column(
    modifier.verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Card(Modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.about_credit_title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.about_credit))
        Text(stringResource(R.string.about_links), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { openUrl(context, "https://github.com/iw4p/ketab-ocr") }) { Text("github.com/iw4p/ketab-ocr") }
        TextButton(onClick = { openUrl(context, "https://huggingface.co/iw4p/ketab-ocr") }) {
          Text("huggingface.co/iw4p/ketab-ocr")
        }
        TextButton(onClick = { openUrl(context, "https://iw4p.medium.com/i-solved-persian-ocr-heres-the-proof-76aa1c1841b7") }) {
          Text("I Solved Persian OCR (Here’s the Proof)")
        }
      }
    }
    Text(stringResource(R.string.about_privacy))
    Text(stringResource(R.string.about_app))
    TextButton(onClick = { openUrl(context, REPO) }) { Text("github.com/saeid-h/ketab-ocr-apps") }
    val generation by ActiveModels.generation.collectAsState()
    val set = remember(generation) { ActiveModels.updates(context).active }
    Text(
      stringResource(
        R.string.about_versions,
        BuildConfig.VERSION_NAME, set.reader, BuildConfig.UPSTREAM_VERSION, "${set.tag} ${set.revision.take(10)}",
      ),
      style = MaterialTheme.typography.bodySmall,
    )
    Text(stringResource(R.string.about_licenses_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.about_licenses), style = MaterialTheme.typography.bodySmall)
  }
}
