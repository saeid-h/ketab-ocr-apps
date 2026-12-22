package io.github.saeidh.ketab

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.util.LruCache
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.saeidh.ketab.book.BookJobs
import io.github.saeidh.ketab.core.KetabOcr
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The four steps, the same for a photo and a whole book. */
enum class Step { OPEN, READ, CHECK, EXPORT }

enum class Busy { OPENING, LOADING_MODEL, READING }

data class UiState(
  /** The open document; null on the first screen and in a book. */
  val doc: Document? = null,
  /** The open book (its [BookJobs.Job] id). */
  val book: String? = null,
  val step: Step = Step.OPEN,
  val settings: Boolean = false,
  /** The current page's image. */
  val image: Bitmap? = null,
  /** 0-based page of [doc]. */
  val page: Int = 0,
  /** The part of [image] to read, in image pixels; null = the whole page. */
  val selection: Rect? = null,
  val busy: Busy? = null,
  /** What was read on this page (kept with the document). */
  val text: PageText? = null,
  @StringRes val error: Int? = null,
)

class OcrViewModel(app: Application) : AndroidViewModel(app) {
  companion object {
    /** Larger photos are scaled down to this long side first: more pixels make reading slower, not better. */
    const val MAX_SIDE = 2400
    /** PDF pages are drawn at 200 dpi, at most 2200 px on the long side: what ketab-ocr's book mode uses. */
    const val PDF_DPI = 200f
    const val PDF_MAX_SIDE = 2200
    const val THUMB_SIDE = 240
  }

  private val settings = Settings.get(app)
  private val store = DocumentStore(File(app.filesDir, "documents")).also { it.deleteTemporary() }

  private val _state = MutableStateFlow(UiState())
  val state: StateFlow<UiState> = _state.asStateFlow()

  private val books = BookJobs.get(app)

  private val _recent = MutableStateFlow<List<Document>>(emptyList())
  val recent: StateFlow<List<Document>> = _recent.asStateFlow()

  // The models load once, in the background, as soon as the app starts; again after a model update.
  private var engineGeneration = ActiveModels.generation.value
  private var engine: Deferred<KetabOcr> = loadEngine()

  private fun loadEngine() = viewModelScope.async(Dispatchers.Default) { ActiveModels.reader(getApplication()) }

  // the open PDF; PdfRenderer is not thread-safe, so every use holds the lock
  private var pdf: PdfRenderer? = null
  private var pdfFile: ParcelFileDescriptor? = null
  private val pdfLock = Mutex()
  private val thumbs = LruCache<Int, Bitmap>(64)
  private var saveJob: Job? = null

  init {
    refreshRecent()
  }

  private fun refreshRecent() {
    viewModelScope.launch { _recent.value = withContext(Dispatchers.IO) { store.list() } }
  }

  fun thumbnail(doc: Document): Bitmap? = store.loadThumbnail(doc.id)

  /** Opens an image as a new document, or a PDF (by its type or its header) to choose what to read of it. */
  fun open(uri: Uri, title: String? = null) {
    if (_state.value.busy != null) return
    viewModelScope.launch {
      closeDocument()
      _state.value = UiState(busy = Busy.OPENING)
      val name = title ?: withContext(Dispatchers.IO) { displayName(uri) } ?: defaultTitle()
      if (withContext(Dispatchers.IO) { isPdf(uri) }) {
        val draft = runCatching { books.importPdf(uri) }.getOrNull()  // shown to choose from while it is there
        _state.value = UiState(error = if (draft == null) R.string.error_pdf else null)
        return@launch
      }
      val opened = withContext(Dispatchers.IO) {
        decode(uri)?.let { bitmap -> store.createImage(name, bitmap, !settings.history.value) to bitmap }
      }
      _state.value = if (opened == null) UiState(error = R.string.error_open)
      else UiState(doc = opened.first, image = opened.second, step = Step.READ)
      refreshRecent()
    }
  }

  /** One page of the chosen PDF (0-based), as a document; its other pages can be read from there too. */
  fun openPage(draft: BookJobs.Draft, title: String, page: Int) {
    viewModelScope.launch {
      closeDocument()
      _state.value = UiState(busy = Busy.OPENING)
      val opened = withContext(Dispatchers.IO) {
        createPdf(books.source(draft.id), title.ifBlank { draft.title }, page, !settings.history.value).also { books.discardDraft() }
      }
      _state.value = if (opened == null) UiState(error = R.string.error_pdf)
      else UiState(doc = opened.first, image = opened.second, page = page, step = Step.READ)
      refreshRecent()
    }
  }

  /** The chosen pages of the PDF, as a book. */
  fun startBook(draft: BookJobs.Draft, title: String, pages: List<Int>) {
    _state.value = UiState(book = books.start(draft, title.trim(), pages), step = Step.READ)
  }

  /** Opens a book where the user left it. */
  fun openBook(job: BookJobs.Job) {
    val left = books.left.value[job.id].orEmpty().values.sum()
    val step = if (job.state != BookJobs.State.DONE) Step.READ else if (left > 0 && job.formats.isEmpty()) Step.CHECK else Step.EXPORT
    _state.value = UiState(book = job.id, step = step)
  }

  fun go(step: Step) = if (step == Step.OPEN) close() else _state.update { it.copy(step = step) }

  fun showSettings(on: Boolean) = _state.update { it.copy(settings = on) }

  /** A photo just taken with the camera. */
  fun openPhoto(uri: Uri) = open(uri, getApplication<Application>().getString(R.string.photo_title, defaultTitle()))

  private fun defaultTitle() = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())

  /** Opens a document from Recent where it was left, with what was read on that page. */
  fun openDocument(doc: Document) {
    if (_state.value.busy != null) return
    viewModelScope.launch {
      closeDocument()
      _state.value = UiState(busy = Busy.OPENING)
      val page = doc.lastPage
      val image = withContext(Dispatchers.IO) {
        if (doc.kind == DocKind.PDF) openRenderer(store.source(doc))?.let { renderPage(page, PDF_DPI, PDF_MAX_SIDE) }
        else store.loadImage(doc)
      }
      val text = withContext(Dispatchers.IO) { store.text(doc.id, page) }
      _state.value = if (image == null) UiState(error = R.string.error_open)
      else UiState(doc = doc, image = image, page = page, text = text, step = stepAfter(text, doc.exported))
    }
  }

  /** Where a page is left: to read, to check, or to export. */
  private fun stepAfter(text: PageText?, exported: Boolean) =
    if (text == null || text.lines.isEmpty()) Step.READ else if (text.left > 0 && !exported) Step.CHECK else Step.EXPORT

  private suspend fun createPdf(file: File, title: String, page: Int, temporary: Boolean): Pair<Document, Bitmap>? {
    val doc = file.inputStream().use { store.createPdf(title, it, temporary) }
    val pages = openRenderer(store.source(doc))
    val image = pages?.let { renderPage(page, PDF_DPI, PDF_MAX_SIDE) }
    if (image == null) {
      closeRenderer()
      store.delete(doc.id)
      return null
    }
    store.writeThumbnail(doc.id, image)
    val saved = doc.copy(pages = pages, lastPage = page)
    store.save(saved)
    return saved to image
  }

  /** Opens [file] for rendering; returns its page count, or null when it is not a readable PDF. */
  private suspend fun openRenderer(file: File): Int? = pdfLock.withLock {
    try {
      val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
      val renderer = PdfRenderer(fd)
      pdfFile = fd
      pdf = renderer
      renderer.pageCount
    } catch (e: Exception) {  // damaged, or protected with a password
      Log.w("KetabOCR", "cannot open PDF $file", e)
      null
    }
  }

  private suspend fun closeRenderer() = pdfLock.withLock {
    pdf?.close()
    pdfFile?.close()
    pdf = null
    pdfFile = null
    thumbs.evictAll()
  }

  private suspend fun renderPage(index: Int, dpi: Float, maxSide: Int): Bitmap? = pdfLock.withLock {
    val renderer = pdf ?: return@withLock null
    if (index !in 0 until renderer.pageCount) return@withLock null
    renderer.openPage(index).use { page ->
      // page size is in points (1/72 inch)
      val scale = min(dpi / 72f, maxSide.toFloat() / max(page.width, page.height))
      val bitmap = Bitmap.createBitmap(
        max(1, (page.width * scale).roundToInt()), max(1, (page.height * scale).roundToInt()), Bitmap.Config.ARGB_8888,
      )
      bitmap.eraseColor(Color.WHITE)  // pages are drawn on transparent pixels
      page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
      bitmap
    }
  }

  /** A small picture of a PDF page, for the page strip. */
  suspend fun pageThumbnail(page: Int): Bitmap? {
    thumbs.get(page)?.let { return it }
    return withContext(Dispatchers.IO) { renderPage(page, 72f, THUMB_SIDE) }?.also { thumbs.put(page, it) }
  }

  /** Shows another page of the open PDF (0-based), with what was read on it before. */
  fun showPage(page: Int) {
    val current = _state.value
    val doc = current.doc ?: return
    if (doc.kind != DocKind.PDF || page !in 0 until doc.pages || page == current.page || current.busy != null) return
    viewModelScope.launch {
      saveJob?.let { it.cancel(); flushText() }
      val (bitmap, text) = withContext(Dispatchers.IO) { renderPage(page, PDF_DPI, PDF_MAX_SIDE) to store.text(doc.id, page) }
      if (bitmap == null) return@launch
      val moved = doc.copy(lastPage = page, toCheck = text?.left ?: 0, exported = false)
      withContext(Dispatchers.IO) { store.save(moved) }
      _state.update { it.copy(doc = moved, image = bitmap, page = page, selection = null, text = text) }
    }
  }

  private fun displayName(uri: Uri): String? = try {
    getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
      ?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
  } catch (e: Exception) {
    null
  }

  /** A PDF by its declared type or, as some apps declare none or a generic one, by its "%PDF" header. */
  private fun isPdf(uri: Uri): Boolean {
    val resolver = getApplication<Application>().contentResolver
    if (resolver.getType(uri) == "application/pdf") return true
    return try {
      val head = ByteArray(1024)
      var n = 0
      resolver.openInputStream(uri)?.use { s ->
        while (n < head.size) n += s.read(head, n, head.size - n).takeIf { it > 0 } ?: break
      } ?: return false
      String(head, 0, n, Charsets.ISO_8859_1).contains("%PDF-")  // the header may follow a few bytes of junk
    } catch (e: Exception) {
      false
    }
  }

  private fun decode(uri: Uri): Bitmap? = try {
    val source = ImageDecoder.createSource(getApplication<Application>().contentResolver, uri)
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
      decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE  // pixels must be readable
      val long = max(info.size.width, info.size.height)
      if (long > MAX_SIDE) {
        val scale = MAX_SIDE.toFloat() / long
        decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
      }
    }
  } catch (e: Exception) {
    Log.w("KetabOCR", "cannot open $uri", e)
    null
  }

  fun select(rect: Rect?) = _state.update { it.copy(selection = rect) }

  fun dismissError() = _state.update { it.copy(error = null) }

  /** Back to the home screens; a document not kept under Recent is removed. */
  fun close() {
    val doc = _state.value.doc
    books.discardDraft()
    viewModelScope.launch {
      closeDocument()
      _state.value = UiState()
      if (doc?.temporary == true) withContext(Dispatchers.IO) { store.delete(doc.id) }
      refreshRecent()
    }
  }

  private suspend fun closeDocument() {
    saveJob?.let { it.cancel(); flushText() }
    saveJob = null
    closeRenderer()
  }

  /** Reads the selection (or the whole page) line by line; the result replaces what was read on this page. */
  fun read(wholePage: Boolean = false) {
    val current = _state.value
    val image = current.image ?: return
    val doc = current.doc ?: return
    if (current.busy != null) return
    viewModelScope.launch {
      if (engineGeneration != ActiveModels.generation.value) {
        val old = engine
        engineGeneration = ActiveModels.generation.value
        engine = loadEngine()
        launch { old.await().close() }
      }
      if (!engine.isCompleted) _state.update { it.copy(busy = Busy.LOADING_MODEL) }
      val ocr = engine.await()
      _state.update { it.copy(busy = Busy.READING) }
      val area = if (wholePage) null else current.selection
      val text = withContext(Dispatchers.Default) {
        val start = SystemClock.elapsedRealtime()
        val input = area?.let { Bitmap.createBitmap(image, it.left, it.top, it.width(), it.height()) } ?: image
        val dx = area?.left ?: 0
        val dy = area?.top ?: 0
        // a selection is read as a paragraph; the whole page line by line, in reading order
        val lines = (if (area == null) ocr.readPage(input) else ocr.readLines(input)).map {
          LineBox(it.recognition.text, it.recognition.confidence, it.left + dx, it.top + dy, it.right + dx, it.bottom + dy)
        }
        val seconds = (SystemClock.elapsedRealtime() - start) / 1000.0
        PageText(
          lines.joinToString("\n") { it.text },
          lines,
          if (lines.isEmpty()) 0f else lines.map { it.confidence }.average().toFloat(),
          seconds,
        )
      }
      val updated = withContext(Dispatchers.IO) {
        store.saveText(doc.id, current.page, text)
        if (doc.kind == DocKind.PDF) store.writeThumbnail(doc.id, image)  // Recent shows the page last worked on
        doc.copy(
          updated = System.currentTimeMillis(), snippet = text.text.take(120).replace('\n', ' '), toCheck = text.left, exported = false,
        ).also(store::save)
      }
      _state.update {
        if (it.doc?.id == doc.id && it.page == current.page) it.copy(busy = null, text = text, doc = updated, step = stepAfter(text, false))
        else it.copy(busy = null)
      }
      refreshRecent()
    }
  }

  /** The user looked at line [id] of the open page. */
  suspend fun correct(id: Int, text: String) {
    saveJob?.cancel()
    val s = _state.value
    val new = s.text?.correct(id, text) ?: return
    val doc = s.doc?.copy(toCheck = new.left) ?: return
    _state.update { it.copy(text = new, doc = doc) }
    withContext(Dispatchers.IO) {
      store.saveText(doc.id, s.page, new)
      store.save(doc)
    }
    refreshRecent()
  }

  /** Copied, shared or saved. */
  fun exported() {
    val doc = _state.value.doc?.copy(exported = true) ?: return
    _state.update { it.copy(doc = doc) }
    viewModelScope.launch {
      withContext(Dispatchers.IO) { store.save(doc) }
      refreshRecent()
    }
  }

  /** The user edited the text: kept with the page (saved shortly after typing stops). */
  fun editText(value: String) {
    val text = _state.value.text ?: return
    _state.update { it.copy(text = text.copy(text = value, edited = true)) }
    saveJob?.cancel()
    saveJob = viewModelScope.launch {
      delay(600)
      flushText()
    }
  }

  private suspend fun flushText() {
    val s = _state.value
    val doc = s.doc ?: return
    val text = s.text ?: return
    withContext(Dispatchers.IO) { store.saveText(doc.id, s.page, text) }
  }

  fun delete(doc: Document) {
    viewModelScope.launch {
      withContext(Dispatchers.IO) { store.delete(doc.id) }
      refreshRecent()
    }
  }

  fun clearHistory() {
    viewModelScope.launch {
      withContext(Dispatchers.IO) { store.deleteAll() }
      refreshRecent()
    }
  }

  suspend fun historySize(): Long = withContext(Dispatchers.IO) { store.sizeBytes() }

  override fun onCleared() {
    pdf?.close()
    pdfFile?.close()
    if (engine.isCompleted) engine.getCompleted().close()
  }
}
