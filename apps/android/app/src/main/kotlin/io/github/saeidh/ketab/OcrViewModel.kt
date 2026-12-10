package io.github.saeidh.ketab

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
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
import kotlinx.coroutines.withContext
import kotlin.math.max

data class OcrResult(val text: String, val confidence: Float, val lines: Int, val seconds: Double)

enum class Busy { LOADING_MODEL, READING }

data class UiState(
  val image: Bitmap? = null,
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

  fun open(uri: Uri) {
    viewModelScope.launch {
      val bitmap = withContext(Dispatchers.IO) { decode(uri) }
      _state.update {
        if (bitmap == null) it.copy(error = R.string.error_open)
        else UiState(image = bitmap)
      }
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

  fun clear() = _state.update { UiState() }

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
    if (engine.isCompleted) engine.getCompleted().close()
  }
}
