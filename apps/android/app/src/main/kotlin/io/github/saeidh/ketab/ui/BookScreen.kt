package io.github.saeidh.ketab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.book.BookModels
import java.util.Locale

/** Book mode: the model pack first (downloaded after a notice); converting books comes next. */
@Composable
fun BookScreen(modifier: Modifier) {
  val context = LocalContext.current
  val models = remember { BookModels.get(context) }
  val state by models.state.collectAsStateWithLifecycle()
  Column(
    modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(stringResource(R.string.book_intro), style = MaterialTheme.typography.bodyLarge)
    BookModelsCard()
    if (state == BookModels.State.Ready) Text(stringResource(R.string.book_coming))
  }
}

/** The book model pack: download (after a notice), progress, retry, delete. */
@Composable
fun BookModelsCard(title: Boolean = true) {
  val context = LocalContext.current
  val models = remember { BookModels.get(context) }
  val state by models.state.collectAsStateWithLifecycle()
  var notice by rememberSaveable { mutableStateOf(false) }
  var confirmDelete by rememberSaveable { mutableStateOf(false) }
  val size = megabytes(models.size)
  val pickPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) models.installFile(context, uri)
  }

  run {
    Card(Modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title) Text(stringResource(R.string.book_models), style = MaterialTheme.typography.titleMedium)
        when (val s = state) {
          BookModels.State.Missing -> {
            Text(stringResource(R.string.book_models_missing, size))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(onClick = { notice = true }) { Text(stringResource(R.string.book_models_download)) }
              OutlinedButton(onClick = { pickPack.launch(arrayOf("application/zip", "application/octet-stream")) }) {
                Text(stringResource(R.string.book_models_from_file))
              }
            }
          }
          is BookModels.State.Downloading -> {
            LinearProgressIndicator(
              progress = { if (s.total > 0) s.done.toFloat() / s.total else 0f },
              modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(
                stringResource(R.string.book_models_progress, megabytes(s.done), megabytes(s.total)),
                modifier = Modifier.weight(1f),
              )
              TextButton(onClick = models::cancel) { Text(stringResource(R.string.cancel)) }
            }
          }
          BookModels.State.Ready -> {
            Text(stringResource(R.string.book_models_ready, size))
            OutlinedButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.book_models_delete)) }
          }
          is BookModels.State.Failed -> {
            Text(stringResource(s.message), color = MaterialTheme.colorScheme.error)
            Button(onClick = { notice = true }) { Text(stringResource(R.string.retry)) }
          }
        }
      }
    }
  }

  if (notice) {
    AlertDialog(
      onDismissRequest = { notice = false },
      title = { Text(stringResource(R.string.book_models_notice_title)) },
      text = { Text(stringResource(R.string.book_models_notice, size)) },
      confirmButton = {
        TextButton(onClick = { notice = false; models.download() }) {
          Text(stringResource(R.string.book_models_download))
        }
      },
      dismissButton = { TextButton(onClick = { notice = false }) { Text(stringResource(R.string.cancel)) } },
    )
  }
  if (confirmDelete) {
    AlertDialog(
      onDismissRequest = { confirmDelete = false },
      text = { Text(stringResource(R.string.book_models_delete_confirm, size)) },
      confirmButton = {
        TextButton(onClick = { confirmDelete = false; models.delete() }) {
          Text(stringResource(R.string.book_models_delete))
        }
      },
      dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
  }
}

private fun megabytes(bytes: Long) = String.format(Locale.getDefault(), "%d", (bytes + 500_000) / 1_000_000)
