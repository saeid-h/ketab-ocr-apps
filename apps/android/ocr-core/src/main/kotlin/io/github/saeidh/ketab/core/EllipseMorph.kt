package io.github.saeidh.ketab.core

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Grayscale closing (dilate, then erode) with OpenCV's elliptic structuring element, byte for byte equal to
 * `Imgproc.morphologyEx(src, dst, MORPH_CLOSE, getStructuringElement(MORPH_ELLIPSE, (k, k)))` with its default
 * border, but fast for the very large kernels the paper estimate uses (a third of the image: OpenCV takes seconds).
 *
 * The ellipse is a stack of horizontal chords, kernel row dy spanning -c(dy)..c(dy). For each source row, the running
 * max over -c..c for every c comes from the one over -(c-1)..c-1 with one comparison per pixel; output row y takes,
 * for each dy, the chord's result from source row y + dy. Pixels outside the image are ignored, as OpenCV's default
 * morphology border does. Work stays in one row at a time (cache sized); blocks of output rows go to the CPU cores.
 */
object EllipseMorph {
  /** Chord half-widths of OpenCV's k x k ellipse, from OpenCV itself: index r + dy, for dy in -r..r. */
  private fun chords(k: Int): IntArray {
    val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k.toDouble(), k.toDouble()))
    val row = ByteArray(k)
    return IntArray(k) { i ->
      kernel.get(i, 0, row)
      val first = row.indexOfFirst { it.toInt() != 0 }
      val last = row.indexOfLast { it.toInt() != 0 }
      check(first >= 0 && first + last == k - 1) { "kernel row $i is not a centred chord" }
      (last - first) / 2
    }
  }

  fun close(src: Mat, k: Int): Mat {
    require(src.type() == CvType.CV_8UC1 && k % 2 == 1)
    val h = src.rows()
    val w = src.cols()
    val pixels = ByteArray(h * w).also { src.get(0, 0, it) }
    val input = IntArray(pixels.size) { pixels[it].toInt() and 0xFF }
    val chord = chords(k)
    val closed = apply(apply(input, h, w, chord, max = true), h, w, chord, max = false)
    return Mat(h, w, CvType.CV_8UC1).also { it.put(0, 0, ByteArray(closed.size) { i -> closed[i].toByte() }) }
  }

  /** One dilation (max) or erosion (min) by the ellipse given as chord half-widths. */
  private fun apply(src: IntArray, h: Int, w: Int, chord: IntArray, max: Boolean): IntArray {
    val r = chord.size / 2
    val widest = chord.max()
    val out = IntArray(h * w) { if (max) 0 else 255 }
    val threads = max(1, min(Runtime.getRuntime().availableProcessors(), h / 16))
    val pool = Executors.newFixedThreadPool(threads)
    try {
      (0 until threads).map { t ->
        pool.submit(Callable {
          val y0 = h * t / threads
          val y1 = h * (t + 1) / threads
          var cur = IntArray(w)
          var next = IntArray(w)
          for (sy in max(0, y0 - r) until min(h, y1 + r)) {
            // output rows y in [y0, y1) with |sy - y| <= r read this source row, with kernel row dy = sy - y
            val dyLo = sy - min(y1 - 1, sy + r)
            val dyHi = sy - max(y0, sy - r)
            var need = 0
            for (dy in dyLo..dyHi) need = max(need, chord[r + dy])
            System.arraycopy(src, sy * w, cur, 0, w)
            var c = 0
            while (true) {
              for (dy in dyLo..dyHi) {
                if (chord[r + dy] != c) continue
                val o = (sy - dy) * w
                for (x in 0 until w) {
                  val v = cur[x]
                  if (if (max) v > out[o + x] else v < out[o + x]) out[o + x] = v
                }
              }
              if (c == need || c == widest) break
              grow(cur, w, max, next)
              val swap = cur; cur = next; next = swap
              c++
            }
          }
        })
      }.forEach { it.get() }
    } finally {
      pool.shutdown()
    }
    return out
  }

  /** From the running extreme over -c..c to the one over -c-1..c+1, inside the row. */
  private fun grow(src: IntArray, w: Int, max: Boolean, dst: IntArray) {
    if (w == 1) { dst[0] = src[0]; return }
    dst[0] = if (max) max(src[0], src[1]) else min(src[0], src[1])
    for (x in 1 until w - 1) {
      val a = src[x - 1]; val b = src[x]; val d = src[x + 1]
      dst[x] = if (max) max(a, max(b, d)) else min(a, min(b, d))
    }
    dst[w - 1] = if (max) max(src[w - 2], src[w - 1]) else min(src[w - 2], src[w - 1])
  }
}
