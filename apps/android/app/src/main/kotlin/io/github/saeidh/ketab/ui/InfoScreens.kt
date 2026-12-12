package io.github.saeidh.ketab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.saeidh.ketab.BuildConfig
import io.github.saeidh.ketab.CrashLog
import io.github.saeidh.ketab.R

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
    Text(
      stringResource(
        R.string.about_versions,
        BuildConfig.VERSION_NAME, BuildConfig.MODEL_VERSION, BuildConfig.UPSTREAM_VERSION, BuildConfig.MODEL_REVISION,
      ),
      style = MaterialTheme.typography.bodySmall,
    )
    Text(stringResource(R.string.about_licenses_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.about_licenses), style = MaterialTheme.typography.bodySmall)
  }
}
