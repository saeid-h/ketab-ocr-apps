package io.github.saeidh.ketab.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.Busy
import io.github.saeidh.ketab.DocKind
import io.github.saeidh.ketab.OcrViewModel
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.Step
import io.github.saeidh.ketab.book.BookJobs
import io.github.saeidh.ketab.book.BookModels
import io.github.saeidh.ketab.core.book.BookFormat
import io.github.saeidh.ketab.core.book.PdfPages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

// a photo, a screenshot, one PDF page

/** The Read step: the whole page, or the part dragged over. */
@Composable
fun DocumentReadScreen(model: OcrViewModel) {
  val state by model.state.collectAsStateWithLifecycle()
  val doc = state.doc ?: return
  val busy = state.busy != null
  Column {
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
      state.image?.let {
        PageView(
          it, state.selection, lines = emptyList(), picked = null, onSelect = model::select, onLine = {},
          modifier = Modifier.fillMaxSize().padding(8.dp),
        )
      }
    }
    if (doc.kind == DocKind.PDF) PdfStrip(model, doc.pages, state.page, enabled = !busy)
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      if (state.text?.lines?.isEmpty() == true && !busy) Warning(stringResource(R.string.nothing_found))
      else Note(
        stringResource(
          when (state.busy) {
            Busy.LOADING_MODEL -> R.string.loading_model
            Busy.READING -> R.string.reading
            else -> R.string.read_hint
          },
        ),
      )
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MainButton(stringResource(R.string.read_page), Modifier.weight(1f), !busy) { model.read(wholePage = true) }
        SideButton(stringResource(R.string.read_selection), Modifier.weight(1f), !busy && state.selection != null) { model.read() }
      }
    }
  }
}

/** The PDF's pages as small pictures; the current one outlined. */
@Composable
private fun PdfStrip(model: OcrViewModel, pages: Int, current: Int, enabled: Boolean) {
  val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, current - 2))
  LaunchedEffect(current) { list.animateScrollToItem(maxOf(0, current - 2)) }
  LazyRow(
    state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer),
  ) {
    items(List(pages) { it }) { page ->
      val thumb by produceState<Bitmap?>(null, page) { value = model.pageThumbnail(page) }
      val selected = page == current
      Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(enabled = enabled) { model.showPage(page) }) {
        Surface(
          shape = Corner, color = Color.White, modifier = Modifier.size(width = 44.dp, height = 58.dp),
          border = if (selected) BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary) else cardBorder(),
        ) { thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit) } }
        Text(
          number(page + 1), style = MaterialTheme.typography.labelSmall,
          color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/** The Export step: the text, corrected, to copy, share or save. */
@Composable
fun DocumentExportScreen(model: OcrViewModel) {
  val context = LocalContext.current
  val state by model.state.collectAsStateWithLifecycle()
  val doc = state.doc ?: return
  val text = state.text ?: return
  val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
    if (uri != null && saveText(context, uri, text.text)) model.exported()
  }
  Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    if (text.left > 0) Warning(stringResource(R.string.export_unchecked, text.left))
    OutlinedTextField(
      text.text, model::editText, Modifier.fillMaxWidth().weight(1f), shape = Corner,
      textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content, lineHeight = 30.sp),
    )
    Note(stringResource(R.string.text_summary, text.lines.size, (text.confidence * 100).toInt(), text.seconds))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      MainButton(stringResource(R.string.copy), Modifier.weight(1f)) {
        copy(context, text.text)
        model.exported()
      }
      SideButton(stringResource(R.string.share), Modifier.weight(1f)) {
        share(context, text.text)
        model.exported()
      }
      SideButton(stringResource(R.string.save), Modifier.weight(1f)) { save.launch("${doc.title}.txt") }
    }
  }
}

// a PDF just opened

private enum class Scope { WHOLE, SOME, ONE }

/** A PDF, before the user says what to read of it. */
@Composable
fun PdfChoiceScreen(model: OcrViewModel, draft: BookJobs.Draft) {
  val context = LocalContext.current
  val books = remember { BookJobs.get(context) }
  val pack by BookModels.get(context).state.collectAsStateWithLifecycle()
  var scope by rememberSaveable(draft.id) { mutableStateOf(Scope.WHOLE) }
  var title by rememberSaveable(draft.id) { mutableStateOf(draft.title) }
  var range by rememberSaveable(draft.id) { mutableStateOf("") }
  var one by rememberSaveable(draft.id) { mutableStateOf("1") }
  // "1-20, 25" (1-based, Persian digits too)
  fun chosen(text: String) = PdfPages.parseRange(text)?.takeIf { p -> p.isNotEmpty() && p.all { it in 1..draft.pageCount } }?.distinct()?.map { it - 1 }
  val pages = if (scope == Scope.WHOLE) List(draft.pageCount) { it } else chosen(range)
  val page = chosen(one)?.singleOrNull()
  val cover by produceState<Bitmap?>(null, draft.id, page) {
    value = withContext(Dispatchers.IO) { runCatching { thumbnail(books.source(draft.id), page ?: 0) }.getOrNull() }
  }
  // the progress notification needs this on Android 13+; the book is read without it too
  val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

  Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
      Surface(shape = Corner, color = Color.White, border = cardBorder(), modifier = Modifier.size(width = 96.dp, height = 132.dp)) {
        cover?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit) }
      }
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.pdf_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
        for (s in Scope.entries) {
          Row(
            Modifier.fillMaxWidth().selectable(scope == s, role = Role.RadioButton) { scope = s }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            RadioButton(scope == s, null)
            Text(
              when (s) {
                Scope.WHOLE -> stringResource(R.string.pdf_whole, draft.pageCount)
                Scope.SOME -> stringResource(R.string.pdf_some)
                Scope.ONE -> stringResource(R.string.pdf_one)
              },
            )
          }
        }
      }
    }
    if (scope == Scope.SOME) {
      OutlinedTextField(
        range, { range = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Corner, isError = range.isNotBlank() && pages == null,
        label = { Text(stringResource(R.string.book_pages)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        supportingText = {
          Text(if (range.isNotBlank() && pages == null) stringResource(R.string.book_pages_bad, draft.pageCount) else stringResource(R.string.pdf_pages_hint))
        },
      )
    }
    if (scope == Scope.ONE) {
      if (draft.pageCount > 1) {
        OutlinedTextField(
          one, { one = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Corner, isError = page == null,
          label = { Text(stringResource(R.string.pdf_page_number, draft.pageCount)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
      }
      MainButton(stringResource(R.string.pdf_open_page), Modifier.fillMaxWidth(), page != null) { model.openPage(draft, title, page!!) }
      return@Column
    }
    OutlinedTextField(
      title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Corner, label = { Text(stringResource(R.string.book_name)) },
    )
    if (pack != BookModels.State.Ready) Panel { BookModelsRows() }
    else MainButton(stringResource(R.string.pdf_start), Modifier.fillMaxWidth(), pages != null) {
      if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
      model.startBook(draft, title, pages!!)
    }
  }
}

private fun thumbnail(pdf: File, page: Int): Bitmap =
  PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
    renderer.openPage(page).use { p ->
      val scale = 500f / maxOf(p.width, p.height)
      Bitmap.createBitmap(maxOf(1, (p.width * scale).toInt()), maxOf(1, (p.height * scale).toInt()), Bitmap.Config.ARGB_8888).also {
        it.eraseColor(android.graphics.Color.WHITE)
        p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
      }
    }
  }

// a book

val formatNames = mapOf(
  BookFormat.DOCX to R.string.book_format_docx,
  BookFormat.EPUB to R.string.book_format_epub,
  BookFormat.PDF to R.string.book_format_pdf,
  BookFormat.MARKDOWN to R.string.book_format_markdown,
  BookFormat.TEXT to R.string.book_format_text,
)

@Composable
fun bookStatus(job: BookJobs.Job): String {
  val total = job.pages.size
  return when (job.state) {
    BookJobs.State.QUEUED -> stringResource(R.string.book_queued, job.done, total)
    BookJobs.State.RUNNING, BookJobs.State.WRITING -> {
      val left = maxOf(1, ((total - job.done) * job.secondsPerPage / 60).roundToInt())
      stringResource(R.string.book_reading, minOf(total, job.done + 1), total) +
        if (job.secondsPerPage > 0) " · " + pluralStringResource(R.plurals.book_minutes_left, left, left) else ""
    }
    BookJobs.State.DONE -> stringResource(R.string.book_all_read, total)
    BookJobs.State.STOPPED -> stringResource(R.string.book_stopped, job.done, total)
    BookJobs.State.FAILED -> stringResource(R.string.book_failed)
  }
}

/** The Read step: the book's pages as they are read, in the background too. */
@Composable
fun BookReadScreen(model: OcrViewModel, books: BookJobs, job: BookJobs.Job) {
  val left = books.left.collectAsStateWithLifecycle().value[job.id].orEmpty()
  val pack by BookModels.get(LocalContext.current).state.collectAsStateWithLifecycle()
  val toCheck = left.values.sum()
  val read = job.state == BookJobs.State.DONE
  val stopped = job.state == BookJobs.State.STOPPED || job.state == BookJobs.State.FAILED
  val ready = pack == BookModels.State.Ready
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Panel {
      Text(bookStatus(job), style = MaterialTheme.typography.titleMedium)
      if (!read) LinearProgressIndicator(progress = { job.done.toFloat() / maxOf(1, job.pages.size) }, modifier = Modifier.fillMaxWidth())
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (read) {
          MainButton(if (toCheck > 0) toCheck(toCheck) else stringResource(R.string.to_export)) { model.go(if (toCheck > 0) Step.CHECK else Step.EXPORT) }
        } else if (toCheck > 0) {
          MainButton("${stringResource(R.string.book_check_now)} (${number(toCheck)})") { model.go(Step.CHECK) }
        }
        if (!read && !stopped) SideButton(stringResource(R.string.book_stop)) { books.stop(job.id) }
        if (stopped && ready) SideButton(stringResource(R.string.book_resume)) { books.resume(job.id) }
      }
    }
    if (stopped && !ready) Panel { BookModelsRows() }
    if (toCheck > 0 && !read) Note(stringResource(R.string.book_legend))
    val reading = if (job.state == BookJobs.State.RUNNING) job.pages.firstOrNull { it !in left } else null
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      for (p in job.pages) {
        PageTile(p + 1, if ((left[p] ?: 0) > 0) Tile.CHECK else if (p in left) Tile.READ else if (p == reading) Tile.READING else Tile.WAITING)
      }
    }
  }
}

/** The Export step: which files; made again whenever the user likes. */
@Composable
fun BookExportScreen(books: BookJobs, job: BookJobs.Job) {
  val context = LocalContext.current
  val left = books.left.collectAsStateWithLifecycle().value[job.id].orEmpty().values.sum()
  var picked by rememberSaveable(job.id) { mutableStateOf(setOf(BookFormat.DOCX.name, BookFormat.EPUB.name, BookFormat.PDF.name)) }
  val read = job.state == BookJobs.State.DONE
  var saving by remember { mutableStateOf<File?>(null) }
  val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val uri = result.data?.data
    val file = saving
    if (uri != null && file != null) {
      val ok = runCatching { context.contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } } }.isSuccess
      Toast.makeText(context, if (ok) R.string.saved else R.string.save_failed, Toast.LENGTH_SHORT).show()
    }
  }
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Text(stringResource(R.string.export_what), style = MaterialTheme.typography.titleMedium)
    if (left > 0) Warning(stringResource(R.string.export_unchecked, left))
    Panel {
      for ((format, name) in formatNames) {
        val on = format.name in picked
        Row(
          Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { picked = if (it) picked + format.name else picked - format.name }.padding(vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Checkbox(on, null)
          Text(stringResource(name))
        }
      }
    }
    MainButton(
      if (job.writing) stringResource(R.string.book_writing)
      else if (picked.size == 1) stringResource(R.string.export_make_one) else stringResource(R.string.export_make, picked.size),
      Modifier.fillMaxWidth(), read && !job.writing && picked.isNotEmpty(),
    ) { books.make(job.id, BookFormat.entries.filter { it.name in picked }.toSet()) }
    if (job.writing) LinearProgressIndicator(Modifier.fillMaxWidth())
    Note(stringResource(if (read) R.string.export_again else R.string.export_unread))
    if (job.writeFailed) Warning(stringResource(R.string.export_failed))
    if (job.formats.isEmpty() || job.writing) return@Column
    Panel {
      Text(stringResource(R.string.export_done), fontWeight = FontWeight.SemiBold)
      for ((format, file) in books.outputs(job)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(formatNames.getValue(format)), Modifier.weight(1f))
          IconButton({ open(context, file, format.mime) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.open)) }
          IconButton({ shareFile(context, file, format.mime) }) { Icon(Icons.Filled.Share, stringResource(R.string.share)) }
          IconButton({
            saving = file
            save.launch(
              Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(format.mime)
                .putExtra(Intent.EXTRA_TITLE, job.title + "." + file.extension),
            )
          }) { Icon(Icons.Filled.SaveAlt, stringResource(R.string.save)) }
        }
      }
    }
  }
}

/** The book model pack: asked for once, at the first book; then in Settings. */
@Composable
fun BookModelsRows() {
  val context = LocalContext.current
  val models = remember { BookModels.get(context) }
  val state by models.state.collectAsStateWithLifecycle()
  var confirmDelete by rememberSaveable { mutableStateOf(false) }
  val size = megabytes(models.size)
  val pickPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) models.installFile(context, uri)
  }
  when (val s = state) {
    is BookModels.State.Downloading -> {
      LinearProgressIndicator(progress = { if (s.total > 0) s.done.toFloat() / s.total else 0f }, modifier = Modifier.fillMaxWidth())
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.book_models_progress, megabytes(s.done), megabytes(s.total)), Modifier.weight(1f))
        TextButton(models::cancel) { Text(stringResource(R.string.cancel)) }
      }
    }
    BookModels.State.Ready -> {
      Text(stringResource(R.string.book_models_ready, size))
      SideButton(stringResource(R.string.book_models_delete)) { confirmDelete = true }
    }
    else -> {
      if (s is BookModels.State.Failed) Warning(stringResource(s.message))
      Text(stringResource(R.string.book_models_missing, size))
      Note(stringResource(R.string.book_models_notice, size))
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MainButton(stringResource(R.string.book_models_download)) { models.download() }
        SideButton(stringResource(R.string.book_models_from_file)) { pickPack.launch(arrayOf("application/zip", "application/octet-stream")) }
      }
    }
  }
  if (confirmDelete) {
    Confirm(stringResource(R.string.book_models_delete_confirm, size), R.string.book_models_delete, { confirmDelete = false }) { models.delete() }
  }
}

fun megabytes(bytes: Long): String = String.format(Locale.getDefault(), "%d", (bytes + 500_000) / 1_000_000)

// handing things to other apps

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

private fun copy(context: Context, text: String) {
  val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
  clipboard.setPrimaryClip(ClipData.newPlainText("Ketab OCR", text))
  Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
}

private fun share(context: Context, text: String) {
  val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
  context.startActivity(Intent.createChooser(send, null))
}

private fun saveText(context: Context, uri: Uri, text: String): Boolean {
  val ok = runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }.isSuccess
  Toast.makeText(context, context.getString(if (ok) R.string.saved else R.string.save_failed), Toast.LENGTH_SHORT).show()
  return ok
}
