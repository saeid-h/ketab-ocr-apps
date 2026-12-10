package io.github.saeidh.ketab.ui

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The image, fitted to the width of the screen; dragging on it selects the part to read (dimming the rest), a tap
 * clears the selection. [selection] and [onSelect] are in image pixels.
 */
@Composable
fun ImageSelector(image: Bitmap, selection: Rect?, onSelect: (Rect?) -> Unit) {
  val bitmap: ImageBitmap = remember(image) { image.asImageBitmap() }
  val accent = MaterialTheme.colorScheme.primary
  val select by rememberUpdatedState(onSelect)
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val density = LocalDensity.current
    val viewWidth = with(density) { maxWidth.toPx() }
    val scale = viewWidth / image.width
    val viewHeight = image.height * scale
    fun toImage(p: Offset) = Offset(
      (p.x / scale).coerceIn(0f, image.width.toFloat()),
      (p.y / scale).coerceIn(0f, image.height.toFloat()),
    )

    fun rectOf(a: Offset, b: Offset): Rect? {
      val r = Rect(
        min(a.x, b.x).roundToInt(), min(a.y, b.y).roundToInt(),
        max(a.x, b.x).roundToInt(), max(a.y, b.y).roundToInt(),
      )
      return if (r.width() >= 8 && r.height() >= 8) r else null  // a slip of the finger is not a selection
    }

    Canvas(
      Modifier
        .fillMaxWidth()
        .height(with(density) { viewHeight.toDp() })
        .pointerInput(image) {
          // from the exact point the finger went down (no touch slop), so the box starts where the user aimed;
          // a tap makes a box too small to count, which clears the selection
          awaitEachGesture {
            val down = awaitFirstDown()
            val start = toImage(down.position)
            select(null)
            drag(down.id) { change ->
              change.consume()
              select(rectOf(start, toImage(change.position)))
            }
          }
        },
    ) {
      drawImage(bitmap, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), dstOffset = IntOffset.Zero)
      selection?.let { s ->
        val left = s.left * scale
        val top = s.top * scale
        val right = s.right * scale
        val bottom = s.bottom * scale
        val shade = Color.Black.copy(alpha = 0.45f)
        drawRect(shade, Offset.Zero, Size(size.width, top))
        drawRect(shade, Offset(0f, bottom), Size(size.width, size.height - bottom))
        drawRect(shade, Offset(0f, top), Size(left, bottom - top))
        drawRect(shade, Offset(right, top), Size(size.width - right, bottom - top))
        drawRect(accent, Offset(left, top), Size(right - left, bottom - top), style = Stroke(width = 3f))
      }
    }
  }
}
