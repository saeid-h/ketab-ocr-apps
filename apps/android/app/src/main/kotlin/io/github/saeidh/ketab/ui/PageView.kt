package io.github.saeidh.ketab.ui

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.saeidh.ketab.LineBox
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A page that fills the space it is given. One finger draws a selection (from the exact point it touched), or moves a
 * corner of the current one, unless [onSelect] is null; two fingers zoom and pan. The lines to check are yellow, the
 * [picked] one is outlined. A tap on a line picks it ([onLine]); a tap elsewhere clears the selection. [selection],
 * [lines] and [onSelect] are in image pixels.
 */
@Composable
fun PageView(
  image: Bitmap,
  selection: Rect?,
  lines: List<LineBox>,
  picked: Int?,
  onSelect: ((Rect?) -> Unit)?,
  onLine: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val bitmap = remember(image) { image.asImageBitmap() }
  val colors = MaterialTheme.colorScheme
  val select by rememberUpdatedState(onSelect ?: {})
  val selecting = onSelect != null
  val pick by rememberUpdatedState(onLine)
  val currentSelection by rememberUpdatedState(selection)
  val currentLines by rememberUpdatedState(lines)
  // zoom and pan of the whole view, reset for each new page
  var zoom by remember(image) { mutableFloatStateOf(1f) }
  var pan by remember(image) { mutableStateOf(Offset.Zero) }
  val slop = LocalViewConfiguration.current.touchSlop
  val handleRadius = with(LocalDensity.current) { 28.dp.toPx() }

  BoxWithConstraints(modifier) {
    val w = constraints.maxWidth.toFloat()
    val h = constraints.maxHeight.toFloat()
    val fit = min(w / image.width, h / image.height)
    val base = Offset((w - image.width * fit) / 2, (h - image.height * fit) / 2)

    fun toScreen(x: Float, y: Float) = Offset((base.x + x * fit) * zoom + pan.x, (base.y + y * fit) * zoom + pan.y)
    fun toImage(p: Offset) = Offset(
      (((p.x - pan.x) / zoom - base.x) / fit).coerceIn(0f, image.width.toFloat()),
      (((p.y - pan.y) / zoom - base.y) / fit).coerceIn(0f, image.height.toFloat()),
    )
    fun clampPan(p: Offset) = Offset(p.x.coerceIn(w - w * zoom, 0f), p.y.coerceIn(h - h * zoom, 0f))
    fun rectOf(a: Offset, b: Offset): Rect? {
      val r = Rect(
        min(a.x, b.x).roundToInt(), min(a.y, b.y).roundToInt(),
        max(a.x, b.x).roundToInt(), max(a.y, b.y).roundToInt(),
      )
      return if (r.width() >= 8 && r.height() >= 8) r else null  // a slip of the finger is not a selection
    }

    Canvas(
      Modifier
        .matchParentSize()
        .pointerInput(image, w, h, selecting) {
          awaitEachGesture {
            val down = awaitFirstDown()
            val before = currentSelection
            // a corner of the selection under the finger is moved; otherwise a new box starts where it touched
            val anchor: Offset? = before?.let { s ->
              val corners = listOf(
                Offset(s.left.toFloat(), s.top.toFloat()) to Offset(s.right.toFloat(), s.bottom.toFloat()),
                Offset(s.right.toFloat(), s.top.toFloat()) to Offset(s.left.toFloat(), s.bottom.toFloat()),
                Offset(s.left.toFloat(), s.bottom.toFloat()) to Offset(s.right.toFloat(), s.top.toFloat()),
                Offset(s.right.toFloat(), s.bottom.toFloat()) to Offset(s.left.toFloat(), s.top.toFloat()),
              )
              corners.minByOrNull { (c, _) -> (toScreen(c.x, c.y) - down.position).getDistance() }
                ?.takeIf { (c, _) -> (toScreen(c.x, c.y) - down.position).getDistance() <= handleRadius }
                ?.second
            }
            val start = anchor ?: toImage(down.position)
            var moved = false
            var twoFingers = false
            while (true) {
              val event = awaitPointerEvent(PointerEventPass.Main)
              val pressed = event.changes.filter { it.pressed }
              if (pressed.isEmpty()) break
              if (pressed.size >= 2) {
                if (!twoFingers) {
                  twoFingers = true
                  select(before)  // a pinch is not a selection
                }
                val z = event.calculateZoom()
                val c = event.calculateCentroid(useCurrent = true)
                val newZoom = (zoom * z).coerceIn(1f, 6f)
                val k = newZoom / zoom
                zoom = newZoom
                pan = clampPan(c - (c - pan) * k + event.calculatePan())
                event.changes.forEach { if (it.positionChanged()) it.consume() }
                continue
              }
              if (twoFingers) continue  // one finger left after a pinch: wait for it to lift
              val change = pressed.first()
              if (!moved && (change.position - down.position).getDistance() > slop) moved = true
              if (moved && selecting) {
                change.consume()
                select(rectOf(start, toImage(change.position)))
              }
            }
            if (!moved && !twoFingers) {
              // a tap: the line under it, or clear the selection
              val p = toImage(down.position)
              val hit = currentLines.indexOfFirst { p.x >= it.left && p.x <= it.right && p.y >= it.top && p.y <= it.bottom }
              if (hit >= 0) pick(hit) else select(null)
            }
          }
        },
    ) {
      val topLeft = toScreen(0f, 0f)
      val bottomRight = toScreen(image.width.toFloat(), image.height.toFloat())
      drawImage(
        bitmap,
        dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
        dstSize = IntSize((bottomRight.x - topLeft.x).roundToInt(), (bottomRight.y - topLeft.y).roundToInt()),
        filterQuality = FilterQuality.Medium,
      )
      lines.forEachIndexed { i, line ->
        val a = toScreen(line.left.toFloat(), line.top.toFloat())
        val b = toScreen(line.right.toFloat(), line.bottom.toFloat())
        if (line.unsure || i == picked) {
          drawRoundRect(CheckFill, a, Size(b.x - a.x, b.y - a.y), CornerRadius(6f), blendMode = BlendMode.Multiply)
          drawRoundRect(CheckInk, a, Size(b.x - a.x, b.y - a.y), CornerRadius(6f), style = Stroke(width = (if (i == picked) 2.5f else 1f).dp.toPx()))
        }
      }
      selection?.let { s ->
        val a = toScreen(s.left.toFloat(), s.top.toFloat())
        val b = toScreen(s.right.toFloat(), s.bottom.toFloat())
        val shade = Color.Black.copy(alpha = 0.45f)
        drawRect(shade, Offset.Zero, Size(size.width, a.y))
        drawRect(shade, Offset(0f, b.y), Size(size.width, size.height - b.y))
        drawRect(shade, Offset(0f, a.y), Size(a.x, b.y - a.y))
        drawRect(shade, Offset(b.x, a.y), Size(size.width - b.x, b.y - a.y))
        drawRect(colors.primary, a, Size(b.x - a.x, b.y - a.y), style = Stroke(width = 3f))
        for (corner in listOf(a, Offset(b.x, a.y), Offset(a.x, b.y), b)) {
          drawCircle(Color.White, 11.dp.toPx(), corner)
          drawCircle(colors.primary, 8.dp.toPx(), corner)
        }
      }
    }
  }
}
