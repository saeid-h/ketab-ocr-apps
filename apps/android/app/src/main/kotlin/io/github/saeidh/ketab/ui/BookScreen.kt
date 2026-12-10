package io.github.saeidh.ketab.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.R
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.saeidh.ketab.book.BookJobs
import io.github.saeidh.ketab.book.BookModels
import io.github.saeidh.ketab.core.book.BookFormat
import io.github.saeidh.ketab.core.book.PdfPages
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** Book mode: the model pack, then picking a PDF, its setup, and the list of conversions. */
@Composable
fun BookScreen(modifier: Modifier) {
  val context = LocalContext.current
  val models = remember { BookModels.get(context) }
  val jobs = remember { BookJobs.get(context) }
  val state by models.state.collectAsStateWithLifecycle()
  val list by jobs.jobs.collectAsStateWithLifecycle()
  val draft by jobs.draft.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  var importing by remember { mutableStateOf(false) }
  val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) scope.launch {
      importing = true
      val ok = runCatching { jobs.importPdf(uri) }.getOrNull() != null
      importing = false
      if (!ok) Toast.makeText(context, R.string.book_not_pdf, Toast.LENGTH_LONG).show()
    }
  }
  // the progress notification needs this on Android 13+; the conversion runs without it too
  val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

  Column(
    modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(stringResource(R.string.book_intro), style = MaterialTheme.typography.bodyLarge)
    if (state == BookModels.State.Ready) {
      Button(onClick = { pick.launch(arrayOf("application/pdf")) }, enabled = !importing, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.PictureAsPdf, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.book_choose))
      }
      if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
      for (job in list) JobCard(jobs, job)
    }
    BookModelsCard()
  }

  draft?.let { d ->
    SetupDialog(d, onCancel = jobs::discardDraft) { title, pages, formats ->
      if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
      jobs.start(d, title, pages, formats)
    }
  }
}

private val formatNames = mapOf(
  BookFormat.PDF to R.string.book_format_pdf,
  BookFormat.DOCX to R.string.book_format_docx,
  BookFormat.EPUB to R.string.book_format_epub,
  BookFormat.MARKDOWN to R.string.book_format_markdown,
  BookFormat.TEXT to R.string.book_format_text,
)

/** Title, pages and formats for a picked PDF. */
@Composable
private fun SetupDialog(draft: BookJobs.Draft, onCancel: () -> Unit, onStart: (String, List<Int>, Set<BookFormat>) -> Unit) {
  var title by rememberSaveable(draft.id) { mutableStateOf(draft.title) }
  var range by rememberSaveable(draft.id) { mutableStateOf("") }
  var picked by rememberSaveable(draft.id) { mutableStateOf(setOf(BookFormat.PDF.name, BookFormat.DOCX.name)) }
  // blank: every page; otherwise "1-20, 25" (1-based, Persian digits too)
  val pages = if (range.isBlank()) List(draft.pageCount) { it }
  else PdfPages.parseRange(range)?.takeIf { p -> p.all { it <= draft.pageCount } }?.distinct()?.map { it - 1 }
  val formats = BookFormat.entries.filter { it.name in picked }.toSet()

  AlertDialog(
    onDismissRequest = onCancel,
    title = { Text(stringResource(R.string.book_setup)) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = title, onValueChange = { title = it }, singleLine = true,
          label = { Text(stringResource(R.string.book_name)) }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = range, onValueChange = { range = it }, singleLine = true,
          label = { Text(stringResource(R.string.book_pages)) },
          supportingText = {
            Text(
              when {
                range.isBlank() -> pluralStringResource(R.plurals.book_all_pages, draft.pageCount, draft.pageCount)
                pages == null -> stringResource(R.string.book_pages_bad, draft.pageCount)
                else -> pluralStringResource(R.plurals.pages_count, pages.size, pages.size)
              },
            )
          },
          isError = pages == null,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
          modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.book_formats), style = MaterialTheme.typography.titleSmall)
        for (format in BookFormat.entries) {
          val on = format.name in picked
          Row(
            Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { picked = if (it) picked + format.name else picked - format.name },
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Checkbox(checked = on, onCheckedChange = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(formatNames.getValue(format)))
          }
        }
      }
    },
    confirmButton = {
      TextButton(enabled = pages != null && formats.isNotEmpty(), onClick = { onStart(title.trim(), pages!!, formats) }) {
        Text(stringResource(R.string.book_start))
      }
    },
    dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
  )
}

/** One conversion: progress and time left, stop/resume, and the finished files to open, share or save. */
@Composable
private fun JobCard(jobs: BookJobs, job: BookJobs.Job) {
  val context = LocalContext.current
  var confirmDelete by rememberSaveable(job.id) { mutableStateOf(false) }
  var saving by remember { mutableStateOf<File?>(null) }
  val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val uri = result.data?.data
    val file = saving
    if (uri != null && file != null) {
      val ok = runCatching { context.contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } } }.isSuccess
      Toast.makeText(context, if (ok) R.string.saved else R.string.save_failed, Toast.LENGTH_SHORT).show()
    }
  }
  val total = job.pages.size

  Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          job.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
          style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content), modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
      }
      val status = when (job.state) {
        BookJobs.State.QUEUED -> stringResource(R.string.book_queued, job.done, total)
        BookJobs.State.RUNNING -> {
          val left = ((total - job.done) * job.secondsPerPage / 60).roundToInt()
          stringResource(R.string.book_running, job.done, total) +
            if (job.secondsPerPage > 0) " · " + pluralStringResource(R.plurals.book_minutes_left, maxOf(1, left), maxOf(1, left)) else ""
        }
        BookJobs.State.WRITING -> stringResource(R.string.book_writing)
        BookJobs.State.DONE -> pluralStringResource(R.plurals.pages_count, total, total)
        BookJobs.State.STOPPED -> stringResource(R.string.book_stopped, job.done, total)
        BookJobs.State.FAILED -> stringResource(R.string.book_failed)
      }
      Text(
        status, style = MaterialTheme.typography.bodyMedium,
        color = if (job.state == BookJobs.State.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      )
      when (job.state) {
        BookJobs.State.RUNNING, BookJobs.State.QUEUED, BookJobs.State.STOPPED, BookJobs.State.FAILED ->
          LinearProgressIndicator(progress = { if (total > 0) job.done.toFloat() / total else 0f }, modifier = Modifier.fillMaxWidth())
        BookJobs.State.WRITING -> LinearProgressIndicator(Modifier.fillMaxWidth())
        BookJobs.State.DONE -> Unit
      }
      when (job.state) {
        BookJobs.State.RUNNING, BookJobs.State.QUEUED ->
          OutlinedButton(onClick = { jobs.stop(job.id) }) { Text(stringResource(R.string.book_stop)) }
        BookJobs.State.STOPPED, BookJobs.State.FAILED ->
          Button(onClick = { jobs.resume(job.id) }) { Text(stringResource(R.string.book_resume)) }
        BookJobs.State.DONE -> for ((format, file) in jobs.outputs(job)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(formatNames.getValue(format)), modifier = Modifier.weight(1f))
            IconButton(onClick = { open(context, file, format.mime) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.book_open)) }
            IconButton(onClick = { shareFile(context, file, format.mime) }) { Icon(Icons.Filled.Share, stringResource(R.string.share)) }
            IconButton(onClick = {
              saving = file
              save.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(format.mime)
                  .putExtra(Intent.EXTRA_TITLE, job.title + "." + file.extension),
              )
            }) { Icon(Icons.Filled.SaveAlt, stringResource(R.string.save)) }
          }
        }
        BookJobs.State.WRITING -> Unit
      }
    }
  }

  if (confirmDelete) {
    AlertDialog(
      onDismissRequest = { confirmDelete = false },
      text = { Text(stringResource(R.string.book_delete_confirm, job.title)) },
      confirmButton = { TextButton(onClick = { confirmDelete = false; jobs.delete(job.id) }) { Text(stringResource(R.string.delete)) } },
      dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
    )
  }
}

private fun uriOf(context: Context, file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

private fun open(context: Context, file: File, mime: String) {
  val view = Intent(Intent.ACTION_VIEW).setDataAndType(uriOf(context, file), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  try {
    context.startActivity(view)
  } catch (e: ActivityNotFoundException) {
    Toast.makeText(context, R.string.book_no_app, Toast.LENGTH_LONG).show()
  }
}

private fun shareFile(context: Context, file: File, mime: String) {
  val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uriOf(context, file))
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  context.startActivity(Intent.createChooser(send, null))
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
