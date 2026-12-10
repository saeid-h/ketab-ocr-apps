// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core

import android.graphics.Bitmap
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/**
 * Image preparation for the line reader, step for step as in ketab-ocr's `ocr.py` (same constants, same OpenCV
 * calls, numpy's float32 arithmetic and truncating casts), so the model sees the same pixels as in Python.
 */
object Preprocess {
  const val MAX_WIDTH = 1600  // longer lines are squeezed to this width
  const val UNEVEN = 40.0  // paper brightness range that counts as uneven lighting
  const val INK_LEVEL = 0.5  // ink is darker than this point between the darkest ink and the paper
  const val GROW = 0.3  // how far (in line heights) stroke edges may widen the box
  const val FAINT = 100.0  // ink-to-paper range below which print counts as faint
  const val FINDER_INK = 0.6  // the finder's lines are used only when they hold this much of the ink
  const val LARGE_KERNEL = 31  // paper-estimate kernels above this size use EllipseMorph instead of OpenCV

  /** PIL's `convert("L")`: L = (19595 R + 38470 G + 7471 B + 0x8000) >> 16; alpha is ignored. */
  fun toGray(bitmap: Bitmap): Mat {
    val w = bitmap.width
    val h = bitmap.height
    val argb = IntArray(w * h)
    bitmap.getPixels(argb, 0, w, 0, 0, w, h)
    val gray = ByteArray(w * h)
    for (i in argb.indices) {
      val c = argb[i]
      val r = (c shr 16) and 0xFF
      val g = (c shr 8) and 0xFF
      val b = c and 0xFF
      gray[i] = ((19595 * r + 38470 * g + 7471 * b + 0x8000) shr 16).toByte()
    }
    return fromBytes(gray, h, w)
  }

  fun fromBytes(pixels: ByteArray, height: Int, width: Int): Mat =
    Mat(height, width, CvType.CV_8UC1).also { it.put(0, 0, pixels) }

  fun bytes(mat: Mat): ByteArray {
    val m = if (mat.isContinuous) mat else mat.clone()
    return ByteArray(m.rows() * m.cols()).also { m.get(0, 0, it) }
  }

  private fun u(b: Byte) = b.toInt() and 0xFF

  /** The paper without the text: a wide closing (strokes are thinner than a third of the image) and a blur. */
  private fun paper(gray: Mat): Mat {
    val k = max(3, (min(gray.rows(), gray.cols()) / 3) or 1)
    val closed = if (k > LARGE_KERNEL) {
      EllipseMorph.close(gray, k)  // the same pixels as OpenCV's, many times faster for a whole page
    } else {
      val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k.toDouble(), k.toDouble()))
      Mat().also { Imgproc.morphologyEx(gray, it, Imgproc.MORPH_CLOSE, kernel) }
    }
    val out = Mat()
    Imgproc.blur(closed, out, Size(k.toDouble(), k.toDouble()))
    return out
  }

  private fun stretch(pixels: ByteArray): ByteArray {
    val hist = histogram(pixels)
    val lo = percentile(hist, pixels.size, 1.0)
    val hi = percentile(hist, pixels.size, 99.0)
    if (hi - lo < 25) return pixels
    val loF = lo.toFloat()
    val scale = (255.0 / (hi - lo)).toFloat()
    return ByteArray(pixels.size) { i -> ((u(pixels[i]).toFloat() - loF) * scale).coerceIn(0f, 255f).toInt().toByte() }
  }

  private fun isDark(pixels: ByteArray): Boolean {
    val hist = histogram(pixels)
    val lo = percentile(hist, pixels.size, 1.0)
    val hi = percentile(hist, pixels.size, 99.0)
    if (hi - lo < 25) return false
    val mid = (lo + hi) / 2
    return pixels.count { u(it) > mid }.toDouble() / pixels.size < 0.5  // mostly dark: light text on dark
  }

  /**
   * Dark text on light paper: light text on a dark background is inverted, uneven paper evened out, faint print
   * stretched. [gentle] (the image the model reads) evens out and stretches only when the paper is uneven or the print
   * faint; otherwise (the image used to find the lines) always does both.
   */
  fun normalizeContrast(gray: Mat, gentle: Boolean = false): Mat =
    if (min(gray.rows(), gray.cols()) < 4) gray else finishContrast(prepareContrast(gray), gentle)

  /** The part of [normalizeContrast] both variants share (the costly paper estimate), computed once. */
  private class Prepared(val h: Int, val w: Int, val px: ByteArray, val paperPx: ByteArray?)

  private fun prepareContrast(gray: Mat): Prepared {
    val h = gray.rows()
    val w = gray.cols()
    var px = bytes(gray)
    if (isDark(px)) px = ByteArray(px.size) { (255 - u(px[it])).toByte() }
    return Prepared(h, w, px, if (min(h, w) >= 8) bytes(paper(fromBytes(px, h, w))) else null)
  }

  private fun finishContrast(p: Prepared, gentle: Boolean): Mat {
    val h = p.h
    val w = p.w
    var px = p.px
    val paperPx = p.paperPx
    if (paperPx != null) {
      val hist = histogram(paperPx)
      val pLo = percentile(hist, paperPx.size, 5.0)
      val pHi = percentile(hist, paperPx.size, 95.0)
      if (!gentle || pHi - pLo > UNEVEN) {
        val src = px
        px = ByteArray(src.size) { i ->
          val flat = u(src[i]).toFloat() / max(u(paperPx[i]), 1).toFloat() * 255f
          flat.coerceIn(0f, 255f).toInt().toByte()
        }
      }
    }
    val hist = histogram(px)
    val lo = percentile(hist, px.size, 1.0)
    val hi = percentile(hist, px.size, 99.0)
    if (!gentle || hi - lo < FAINT) px = stretch(px)
    return fromBytes(px, h, w)
  }

  /** The parts of [mask] connected to a seed pixel; falls back to [seeds] when that would flood the image. */
  private fun joined(mask: Mask, seeds: Mask): Mask {
    val m = fromBytes(ByteArray(mask.data.size) { if (mask.data[it]) 1 else 0 }, mask.height, mask.width)
    val labelsMat = Mat()
    val n = Imgproc.connectedComponents(m, labelsMat, 8, CvType.CV_32S)
    if (n <= 1) return seeds
    val labels = IntArray(mask.data.size).also { labelsMat.get(0, 0, it) }
    val keep = BooleanArray(n)
    for (i in labels.indices) if (seeds.data[i] && mask.data[i]) keep[labels[i]] = true
    keep[0] = false
    val out = Mask(mask.height, mask.width, BooleanArray(labels.size) { keep[labels[it]] || seeds.data[it] })
    val outCount = out.count()
    if (outCount.toDouble() / labels.size > 0.3 && outCount > 3 * max(1, seeds.count())) return seeds
    return out
  }

  /**
   * Cut each text line out of an image the way the training lines were cut (margins of about a fifth of the line
   * height), after [normalizeContrast]. With `split = false` only the tallest line is kept.
   *
   * [finder] (image -> line boxes): lines whose ink touches leave no blank row between them; when the finder sees more
   * lines than the blank rows show (and its boxes hold most of the ink), its lines are used.
   */
  fun lineCrops(gray: Mat, split: Boolean = true, finder: ((Mat) -> List<Box>)? = null): List<Mat> =
    lineCropsWithBoxes(gray, split, finder).map { it.first }

  /** [lineCrops] with where each crop lies in [gray]. */
  fun lineCropsWithBoxes(gray: Mat, split: Boolean = true, finder: ((Mat) -> List<Box>)? = null): List<Pair<Mat, Rect>> {
    val whole = Rect(0, 0, gray.cols(), gray.rows())
    val prepared = if (min(gray.rows(), gray.cols()) < 4) null else prepareContrast(gray)
    val g = prepared?.let { finishContrast(it, gentle = false) } ?: gray
    val read = prepared?.let { finishContrast(it, gentle = true) } ?: gray
    val height = g.rows()
    val width = g.cols()
    val gPx = bytes(g)
    if (min(height, width) < 4 || gPx.maxOf(::u) - gPx.minOf(::u) < 25) return listOf(read to whole)
    val blurred = Mat().also { Imgproc.medianBlur(g, it, 3) }
    val otsu = Imgproc.threshold(blurred, Mat(), 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
    val bPx = bytes(blurred)
    val lo = bPx.minOf(::u).toDouble()  // the darkest ink, even when it is a tiny part
    val hi = percentile(histogram(bPx), bPx.size, 99.0)
    val strict = min(otsu, lo + INK_LEVEL * (hi - lo))
    val loose = min(otsu, lo + 0.8 * (hi - lo))
    var ink = Mask(height, width, BooleanArray(bPx.size) { u(bPx[it]) <= strict })  // the core of the strokes
    // the blur also removes strokes one pixel wide: take back those joined to a stroke it kept
    ink = joined(Mask(height, width, BooleanArray(gPx.size) { u(gPx[it]) <= strict }), ink)
    val soft = joined(Mask(height, width, BooleanArray(gPx.size) { u(gPx[it]) <= loose }), ink)  // edges, light marks
    var bands = Lines.textBands(ink)
    if (finder != null && split) {
      val boxes = finder(g)
      val rows = Lines.finderRows(boxes, ink)
      if (rows.size > bands.size && Lines.inkIn(boxes, ink) >= FINDER_INK) bands = rows
    }
    if (bands.isEmpty()) return listOf(read to whole)
    if (!split || bands.size == 1) bands = listOf(bands.maxBy { it[1] - it[0] })
    val crops = mutableListOf<Pair<Mat, Rect>>()
    for ((i, band) in bands.withIndex()) {
      val (top, bottom) = band[0] to band[1]
      val cols = (0 until width).filter { ink.columnAny(it, top, bottom) }
      if (cols.isEmpty()) continue
      var th = bottom - top
      val up = if (i > 0) Math.floorDiv(bands[i - 1][1] + top, 2) else 0
      val down = if (i + 1 < bands.size) Math.floorDiv(bottom + bands[i + 1][0], 2) else height
      val grow = max(1, pyRound(GROW * th))
      var left = cols.first()
      var right = cols.last() + 1
      val need = max(1.0, 0.003 * (right - left))
      var t = top
      var b = bottom
      while (t > max(up, top - grow) && soft.rowCount(t - 1, left, right) >= need) t--
      while (b < min(down, bottom + grow) && soft.rowCount(b, left, right) >= need) b++
      while (left > max(0, cols.first() - grow) && soft.columnAny(left - 1, t, b)) left--
      while (right < min(width, cols.last() + 1 + grow) && soft.columnAny(right, t, b)) right++
      th = b - t
      val pv = max(2, pyRound(0.2 * th))
      val ph = max(2, pyRound(0.4 * th))
      val y0 = max(up, t - pv)
      val y1 = min(down, b + pv)
      val x0 = max(0, left - ph)
      val x1 = min(width, right + ph)
      val r = Rect(x0, y0, x1 - x0, y1 - y0)
      crops.add(Mat(read, r).clone() to r)
    }
    return crops.ifEmpty { listOf(read to whole) }
  }

  /** Scale a crop to the model's line height: ink is 1, paper is 0. Returns the pixels row-major and the width. */
  fun scaleToHeight(gray: Mat, lineHeight: Int): Pair<FloatArray, Int> {
    val h = gray.rows()
    val w = gray.cols()
    val newWidth = max(8, min(MAX_WIDTH, pyRound(w.toDouble() * lineHeight / h)))
    val resized = Mat()
    Imgproc.resize(gray, resized, Size(newWidth.toDouble(), lineHeight.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
    val px = bytes(resized)
    return FloatArray(px.size) { 1f - u(px[it]).toFloat() / 255f } to newWidth
  }

  /** The mean absolute difference between two 8-bit images of equal size (used by the golden tests). */
  fun meanAbsDiff(a: Mat, b: Mat): Double {
    val d = Mat()
    Core.absdiff(a, b, d)
    return Core.mean(d).`val`[0]
  }
}
