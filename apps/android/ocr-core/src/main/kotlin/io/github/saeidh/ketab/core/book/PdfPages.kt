// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/source.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python (pypdfium2) to Kotlin (Android's PdfRenderer, also pdfium). See NOTICE in the
// repository root.
package io.github.saeidh.ketab.core.book

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** PDF pages as images for book mode: 200 dpi, the long side at most 2200 pixels. */
object PdfPages {
  const val DPI = 200.0
  const val MAX_SIDE = 2200.0

  /** Pixels per PDF point for a page of this size (points). */
  fun scale(width: Double, height: Double): Double = min(DPI / 72, MAX_SIDE / max(width, height))

  /**
   * The page as pypdfium2 renders it for ketab-ocr: ceil(size x scale) pixels, the page stretched over them, on white.
   * [size]: the page's exact size in points ([pageSize]); PdfRenderer only says it in whole points.
   * Returns the image and the scale (pixels per point).
   */
  fun render(page: PdfRenderer.Page, size: DoubleArray = doubleArrayOf(page.width.toDouble(), page.height.toDouble())): Pair<Bitmap, Double> {
    val (w, h) = size.toList()
    val scale = scale(w, h)
    val bw = ceil(w * scale).toInt()
    val bh = ceil(h * scale).toInt()
    val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.WHITE)  // pages are drawn on transparent pixels
    val matrix = Matrix().apply { setScale((bw / w).toFloat(), (bh / h).toFloat()) }
    page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    return bitmap to scale
  }

  /** The exact size in points of a page whose whole-point size is [width] x [height], from [boxes] ([pageBoxes]):
   *  the most common page box of that size; the whole points when none fits. */
  fun pageSize(width: Int, height: Int, boxes: List<DoubleArray>): DoubleArray {
    val fits = boxes.filter { floor(it[0]).toInt() == width && floor(it[1]).toInt() == height } +
      boxes.filter { floor(it[1]).toInt() == width && floor(it[0]).toInt() == height }.map { doubleArrayOf(it[1], it[0]) }
    return fits.groupBy { it.toList() }.maxByOrNull { it.value.size }?.value?.first() ?: doubleArrayOf(width.toDouble(), height.toDouble())
  }

  /** Every /MediaBox and /CropBox [x0 y0 x1 y1] in the file as (width, height), also inside compressed object
   *  streams. The file is mapped, not read into memory. */
  fun pageBoxes(file: File): List<DoubleArray> {
    val out = mutableListOf<DoubleArray>()
    RandomAccessFile(file, "r").use { f ->
      scan(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length()), out, depth = 0)
    }
    return out
  }

  private val MEDIA = "/MediaBox".toByteArray()
  private val CROP = "/CropBox".toByteArray()
  private val OBJSTM = "/ObjStm".toByteArray()
  private val STREAM = "stream".toByteArray()

  private fun at(buf: ByteBuffer, i: Int, word: ByteArray): Boolean {
    if (i + word.size > buf.limit()) return false
    for (k in word.indices) if (buf.get(i + k) != word[k]) return false
    return true
  }

  private fun scan(buf: ByteBuffer, out: MutableList<DoubleArray>, depth: Int) {
    val n = buf.limit()
    var i = 0
    while (i < n) {
      val c = buf.get(i)
      if (c == '/'.code.toByte()) {
        if (at(buf, i, MEDIA) || at(buf, i, CROP)) {
          box(buf, i + MEDIA.size - (if (at(buf, i, CROP)) 1 else 0))?.let { out.add(it) }
        } else if (depth == 0 && at(buf, i, OBJSTM)) {
          inflateNextStream(buf, i)?.let { scan(ByteBuffer.wrap(it), out, depth + 1) }
        }
      }
      i++
    }
  }

  /** "[x0 y0 x1 y1]" after a key -> (width, height); null for a reference or anything else. */
  private fun box(buf: ByteBuffer, from: Int): DoubleArray? {
    val text = StringBuilder()
    var i = from
    while (i < buf.limit() && i < from + 120) {
      val ch = (buf.get(i).toInt() and 0xff).toChar()
      text.append(ch)
      if (ch == ']') break
      i++
    }
    val m = Regex("^\\s*\\[\\s*([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s+([-0-9.]+)\\s*]").find(text) ?: return null
    val v = m.groupValues.drop(1).map { it.toDoubleOrNull() ?: return null }
    return doubleArrayOf(abs(v[2] - v[0]), abs(v[3] - v[1]))
  }

  /** The (Flate) stream after an object stream's dictionary, inflated; null when it can't be. */
  private fun inflateNextStream(buf: ByteBuffer, from: Int): ByteArray? {
    var i = from
    val end = min(buf.limit(), from + 4096)
    while (i < end && !(at(buf, i, STREAM) && (i < 3 || !at(buf, i - 3, "end".toByteArray())))) i++
    if (i >= end) return null
    i += STREAM.size
    if (i < buf.limit() && buf.get(i) == '\r'.code.toByte()) i++
    if (i < buf.limit() && buf.get(i) == '\n'.code.toByte()) i++
    val inflater = Inflater()
    return try {
      val input = ByteArray(min(buf.limit() - i, 1 shl 22))
      buf.duplicate().apply { position(i) }.get(input)
      inflater.setInput(input)
      val out = java.io.ByteArrayOutputStream()
      val chunk = ByteArray(1 shl 16)
      while (!inflater.finished() && out.size() < (8 shl 20)) {
        val k = inflater.inflate(chunk)
        if (k == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
        out.write(chunk, 0, k)
      }
      out.toByteArray()
    } catch (e: java.util.zip.DataFormatException) {
      null
    } finally {
      inflater.end()
    }
  }

  /** "1-5,8,10-12" -> [1, 2, 3, 4, 5, 8, 10, 11, 12] (1-based); null when the text is not a page range. */
  fun parseRange(spec: String): List<Int>? {
    val out = mutableListOf<Int>()
    for (raw in spec.split(",", "،")) {
      val part = Rules.toAscii(raw.trim())
      if (part.isEmpty()) continue
      val bounds = part.split("-").map { it.trim() }
      if (bounds.size > 2) return null
      val a = bounds[0].toIntOrNull() ?: return null
      val b = if (bounds.size == 2) bounds[1].toIntOrNull() ?: return null else a
      if (a < 1 || b < a) return null
      out.addAll(a..b)
    }
    return out.ifEmpty { null }
  }
}
