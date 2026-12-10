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
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.saeidh.ketab.core.KetabOcr
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class OcrResult(val text: String, val confidence: Float, val lines: Int, val seconds: Double)

enum class Busy { LOADING_MODEL, READING }

/** An open PDF: [page] (0-based) of [pages] is the image on screen. */
data class PdfPage(val page: Int, val pages: Int)

data class UiState(
  val image: Bitmap? = null,
  /** Set when [image] is a page of a PDF. */
  val pdf: PdfPage? = null,
  /** The part of [image] to read, in image pixels; null = the whole image. */
  val selection: Rect? = null,
  val busy: Busy? = null,
  val result: OcrResult? = null,
  @StringRes val error: Int? = null,
)

class OcrViewModel(app: Application) : AndroidViewModel(app) {
  companion object {
    /** Larger photos are scaled down to this long side first: more pixels make reading slower, not better. */
    const val MAX_SIDE = 2400
    /** Below this mean letter confidence the result gets a "check the text" hint. */
    const val LOW_CONFIDENCE = 0.85f
    /** PDF pages are drawn at 200 dpi, at most 2200 px on the long side: what ketab-ocr's book mode uses. */
    const val PDF_DPI = 200f
    const val PDF_MAX_SIDE = 2200
  }

  private val _state = MutableStateFlow(UiState())
  val state: StateFlow<UiState> = _state

  // The models load once, in the background, as soon as the app starts.
  private val engine: Deferred<KetabOcr> = viewModelScope.async(Dispatchers.Default) {
    val assets = getApplication<Application>().assets
    KetabOcr(
      reader = assets.open("models/v9.onnx").use { it.readBytes() },
      lines = assets.open("book/lines.onnx").use { it.readBytes() },
    )
  }

  // the open PDF; PdfRenderer is not thread-safe, so every use holds the lock
  private var pdf: PdfRenderer? = null
  private var pdfFile: ParcelFileDescriptor? = null
  private val pdfLock = Mutex()

  /** Opens an image, or a PDF (by its type) at its first page. */
  fun open(uri: Uri) {
    viewModelScope.launch {
      if (withContext(Dispatchers.IO) { isPdf(uri) }) return@launch openPdf(uri)
      closePdf()
      val bitmap = withContext(Dispatchers.IO) { decode(uri) }
      _state.update {
        if (bitmap == null) it.copy(error = R.string.error_open)
        else UiState(image = bitmap)
      }
    }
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

  fun openPdf(uri: Uri) {
    viewModelScope.launch {
      closePdf()
      val first = withContext(Dispatchers.IO) {
        pdfLock.withLock {
          try {
            val file = getApplication<Application>().contentResolver.openFileDescriptor(uri, "r")!!
            val renderer = PdfRenderer(file)
            pdfFile = file
            pdf = renderer
            if (renderer.pageCount == 0) null else render(renderer, 0) to renderer.pageCount
          } catch (e: Exception) {  // not a PDF, damaged, or protected with a password
            Log.w("KetabOCR", "cannot open PDF $uri", e)
            null
          }
        }
      }
      _state.update {
        if (first == null) it.copy(error = R.string.error_pdf)
        else UiState(image = first.first, pdf = PdfPage(0, first.second))
      }
    }
  }

  /** Shows another page of the open PDF (0-based). */
  fun showPage(page: Int) {
    val current = _state.value.pdf ?: return
    if (page !in 0 until current.pages || page == current.page || _state.value.busy != null) return
    viewModelScope.launch {
      val bitmap = withContext(Dispatchers.IO) { pdfLock.withLock { pdf?.let { render(it, page) } } } ?: return@launch
      _state.update { UiState(image = bitmap, pdf = current.copy(page = page)) }
    }
  }

  private fun render(renderer: PdfRenderer, index: Int): Bitmap = renderer.openPage(index).use { page ->
    // page size is in points (1/72 inch)
    val scale = min(PDF_DPI / 72f, PDF_MAX_SIDE.toFloat() / max(page.width, page.height))
    val bitmap = Bitmap.createBitmap((page.width * scale).roundToInt(), (page.height * scale).roundToInt(), Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.WHITE)  // pages are drawn on transparent pixels
    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    bitmap
  }

  private suspend fun closePdf() = withContext(Dispatchers.IO) {
    pdfLock.withLock {
      pdf?.close()
      pdfFile?.close()
      pdf = null
      pdfFile = null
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

  fun clear() {
    _state.update { UiState() }
    viewModelScope.launch { closePdf() }
  }

  fun read(wholeImage: Boolean = false) {
    val current = _state.value
    val image = current.image ?: return
    if (current.busy != null) return
    viewModelScope.launch {
      if (!engine.isCompleted) _state.update { it.copy(busy = Busy.LOADING_MODEL) }
      val ocr = engine.await()
      _state.update { it.copy(busy = Busy.READING, result = null) }
      val area = if (wholeImage) null else current.selection
      val result = withContext(Dispatchers.Default) {
        val start = SystemClock.elapsedRealtime()
        val input = area?.let { Bitmap.createBitmap(image, it.left, it.top, it.width(), it.height()) } ?: image
        val r = ocr.read(input)
        val seconds = (SystemClock.elapsedRealtime() - start) / 1000.0
        OcrResult(r.text, r.confidence, if (r.text.isEmpty()) 0 else r.text.count { it == '\n' } + 1, seconds)
      }
      _state.update { it.copy(busy = null, result = result) }
    }
  }

  override fun onCleared() {
    pdf?.close()
    pdfFile?.close()
    if (engine.isCompleted) engine.getCompleted().close()
  }
}
