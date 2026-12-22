package io.github.saeidh.ketab.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.Busy
import io.github.saeidh.ketab.Document
import io.github.saeidh.ketab.OcrViewModel
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.Settings
import io.github.saeidh.ketab.Step
import io.github.saeidh.ketab.book.BookJobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What is open, and the frame around it: the title, the four steps, the way back and to the settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KetabApp(model: OcrViewModel) {
  val context = LocalContext.current
  val settings = remember { Settings.get(context) }
  val books = remember { BookJobs.get(context) }
  val onboarded by settings.onboarded.collectAsStateWithLifecycle()
  val state by model.state.collectAsStateWithLifecycle()
  val jobs by books.jobs.collectAsStateWithLifecycle()
  val draft by books.draft.collectAsStateWithLifecycle()
  val left by books.left.collectAsStateWithLifecycle()
  if (!onboarded) {
    Onboarding(onDone = settings::setOnboarded)
    return
  }
  val job = jobs.firstOrNull { it.id == state.book }
  val doc = state.doc
  val home = doc == null && job == null && draft == null
  val step = if (draft != null) Step.READ else if (home) Step.OPEN else state.step
  val back = { if (state.settings) model.showSettings(false) else model.close() }
  BackHandler(enabled = state.settings || !home) { back() }

  Scaffold(
    topBar = {
      Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        TopAppBar(
          colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
          title = {
            Text(
              if (state.settings) stringResource(R.string.settings) else draft?.title ?: job?.title ?: doc?.title ?: stringResource(R.string.app_name),
              maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            )
          },
          navigationIcon = {
            if (state.settings || !home) IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
          },
          actions = {
            if (!state.settings) IconButton(onClick = { model.showSettings(true) }) { Icon(Icons.Outlined.Settings, stringResource(R.string.settings)) }
          },
        )
        if (!state.settings) {
          Steps(step, model::go) { s ->
            when {
              s == Step.OPEN -> true
              draft != null -> s == Step.READ
              job != null -> s != Step.CHECK || left[job.id].orEmpty().isNotEmpty()
              doc != null -> s == Step.READ || !state.text?.lines.isNullOrEmpty()
              else -> false
            }
          }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      }
    },
  ) { padding ->
    Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
      val chosen = draft
      when {
        state.settings -> SettingsScreen(model)
        chosen != null -> PdfChoiceScreen(model, chosen)
        job != null -> when (step) {
          Step.CHECK -> CheckScreen(remember(job.id) { BookCheck(books, job.id) }, onDone = { model.go(Step.EXPORT) })
          Step.EXPORT -> BookExportScreen(books, job)
          else -> BookReadScreen(model, books, job)
        }
        doc != null -> when (step) {
          Step.CHECK -> CheckScreen(remember(doc.id, state.page) { DocumentCheck(model) }, onDone = { model.go(Step.EXPORT) })
          Step.EXPORT -> DocumentExportScreen(model)
          else -> DocumentReadScreen(model)
        }
        else -> HomeScreen(model, jobs, left)
      }
    }
  }

  state.error?.let { error ->
    AlertDialog(
      onDismissRequest = model::dismissError,
      confirmButton = { TextButton(onClick = model::dismissError) { Text(stringResource(R.string.ok)) } },
      text = { Text(stringResource(error)) },
    )
  }
}

/** Open → Read → Check → Export. */
@Composable
private fun Steps(current: Step, go: (Step) -> Unit, available: (Step) -> Boolean) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp),
    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
  ) {
    for (step in Step.entries) {
      val here = step == current
      val past = step < current
      val open = here || available(step)
      Row(
        Modifier
          .clip(Corner)
          .clickable(enabled = open && !here) { go(step) }
          .alpha(if (open) 1f else 0.5f)
          .semantics { selected = here }
          .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        Box(
          Modifier.size(22.dp).clip(CircleShape)
            .background(if (here) colors.primary else if (past) colors.primaryContainer else Color.Transparent)
            .border(1.dp, if (here) colors.primary else colors.outlineVariant, CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            number(step.ordinal + 1), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
            color = if (here) colors.onPrimary else if (past) colors.primary else colors.onSurfaceVariant,
          )
        }
        Text(
          stringResource(
            when (step) {
              Step.OPEN -> R.string.step_open
              Step.READ -> R.string.step_read
              Step.CHECK -> R.string.step_check
              Step.EXPORT -> R.string.step_export
            },
          ),
          style = MaterialTheme.typography.labelLarge, maxLines = 1,
          fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal, color = if (here) colors.onSurface else colors.onSurfaceVariant,
        )
      }
      if (step != Step.EXPORT) HorizontalDivider(Modifier.widthIn(max = 28.dp).weight(1f, fill = true).padding(horizontal = 2.dp), color = colors.outlineVariant)
    }
  }
}

/** Open something, or go on with something. */
@Composable
private fun HomeScreen(model: OcrViewModel, jobs: List<BookJobs.Job>, left: Map<String, Map<Int, Int>>) {
  val context = LocalContext.current
  val state by model.state.collectAsStateWithLifecycle()
  val recent by model.recent.collectAsStateWithLifecycle()
  var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
  val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { model.open(it) } }
  val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
    if (saved) photoUri?.let(model::openPhoto)
  }
  val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { model.open(it) } }

  val rows = recent.map { Triple(it.updated, it.finished, it as Any) } + jobs.map { Triple(it.created, it.formats.isNotEmpty(), it as Any) }
  val sorted = rows.sortedByDescending { it.first }
  Column {
    if (state.busy == Busy.OPENING) LinearProgressIndicator(Modifier.fillMaxWidth())
    LazyColumn(
      contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.fillMaxSize(),
    ) {
      item { AppUpdateCard() }
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Source(Icons.Filled.PhotoCamera, R.string.take_photo, Modifier.weight(1f)) {
            val uri = newPhotoUri(context)
            photoUri = uri
            camera.launch(uri)
          }
          Source(Icons.Filled.Image, R.string.choose_image, Modifier.weight(1f)) {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
          }
          Source(Icons.Filled.PictureAsPdf, R.string.open_pdf, Modifier.weight(1f)) { pickPdf.launch(arrayOf("application/pdf")) }
        }
      }
      if (rows.isEmpty()) item { Note(stringResource(R.string.home_empty), Modifier.padding(top = 12.dp)) }
      for (finished in listOf(false, true)) {
        val part = sorted.filter { it.second == finished }.map { it.third }
        if (part.isEmpty()) continue
        item(key = finished) {
          Text(
            stringResource(if (finished) R.string.finished else R.string.unfinished),
            style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp),
          )
        }
        items(part.size, key = { i -> part[i].let { if (it is Document) it.id else (it as BookJobs.Job).id } }) { i ->
          when (val it = part[i]) {
            is Document -> DocumentRow(model, it)
            is BookJobs.Job -> BookRow(model, it, left[it.id].orEmpty().values.sum())
          }
        }
      }
    }
  }
}

@Composable
private fun Source(icon: ImageVector, label: Int, modifier: Modifier, onClick: () -> Unit) {
  Button(onClick, modifier.height(76.dp), shape = Corner, contentPadding = PaddingValues(6.dp)) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Icon(icon, null)
      Text(stringResource(label), maxLines = 1)
    }
  }
}

@Composable
private fun DocumentRow(model: OcrViewModel, doc: Document) {
  val thumb by produceState<Bitmap?>(null, doc.id, doc.updated) { value = withContext(Dispatchers.IO) { model.thumbnail(doc) } }
  val left = if (doc.exported) 0 else doc.toCheck
  ItemRow(
    doc.title, if (left > 0) toCheck(left) else doc.snippet.ifEmpty { stringResource(R.string.not_read) }, left > 0, thumb,
    stringResource(R.string.delete_document, doc.title), open = { model.openDocument(doc) }, delete = { model.delete(doc) },
  )
}

@Composable
private fun BookRow(model: OcrViewModel, job: BookJobs.Job, left: Int) {
  val books = BookJobs.get(LocalContext.current)
  val made = job.formats.map { stringResource(formatNames.getValue(it)) }
  val status = bookStatus(job)
  ItemRow(
    job.title,
    if (made.isNotEmpty()) made.joinToString(if (persian()) "، " else ", ") else if (left > 0) "$status · ${toCheck(left)}" else status,
    made.isEmpty() && job.state == BookJobs.State.DONE && left > 0, null,
    stringResource(R.string.book_delete_confirm, job.title), open = { model.openBook(job) }, delete = { books.delete(job.id) },
  )
}

@Composable
private fun ItemRow(title: String, detail: String, check: Boolean, thumb: Bitmap?, question: String, open: () -> Unit, delete: () -> Unit) {
  var confirm by remember { mutableStateOf(false) }
  Card(
    onClick = open, modifier = Modifier.fillMaxWidth(), shape = Corner, border = cardBorder(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
  ) {
    Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      if (thumb != null) {
        Surface(shape = Corner, color = Color.White, modifier = Modifier.padding(end = 12.dp).size(width = 40.dp, height = 52.dp)) {
          Image(thumb.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          detail, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
          color = if (check) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      IconButton(onClick = { confirm = true }) {
        Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
  if (confirm) Confirm(question, R.string.delete, onDismiss = { confirm = false }) { delete() }
}

// small parts shared by the screens

@Composable
fun Confirm(text: String, action: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(stringResource(action)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
  )
}

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
  Button(onClick, modifier.height(48.dp), enabled = enabled, shape = Corner) { Text(text, maxLines = 1, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun SideButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
  OutlinedButton(
    onClick, modifier.height(48.dp), enabled = enabled, shape = Corner, border = cardBorder(),
    contentPadding = PaddingValues(horizontal = 12.dp),
    colors = ButtonDefaults.outlinedButtonColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = MaterialTheme.colorScheme.onSurface,
    ),
  ) { Text(text, maxLines = 1) }
}

@Composable
fun cardBorder() = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Card(
    modifier.fillMaxWidth(), shape = Corner, border = cardBorder(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
  ) { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) =
  Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Warning(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)

@Composable
fun unchecked(n: Int) = if (n == 1) stringResource(R.string.export_unchecked_one) else stringResource(R.string.export_unchecked, n)

@Composable
fun toCheck(n: Int) = if (n == 1) stringResource(R.string.to_check_one) else stringResource(R.string.to_check, n)

@Composable
fun persian() = LocalConfiguration.current.locales[0].language == "fa"

/** A number in the language's digits. */
@Composable
fun number(n: Int): String = String.format(LocalConfiguration.current.locales[0], "%d", n)

private fun newPhotoUri(context: Context): Uri {
  val dir = File(context.cacheDir, "photos").apply { mkdirs() }
  return FileProvider.getUriForFile(context, "${context.packageName}.files", File(dir, "photo.jpg"))
}

fun openUrl(context: Context, url: String) {
  context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}
