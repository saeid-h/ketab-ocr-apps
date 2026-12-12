// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/lines/boxes.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/** Line boxes on pages of couplets: halves cut apart, half-lines in pieces joined, specks between the halves dropped. */
object Boxes {
  private const val WIDE_HALF = 4.0  // a couplet half is at least this many line heights wide
  private const val HALF_GAP = 0.5  // and the blank between the halves at least this many line heights
  private const val GUTTER_ROWS = 4  // rows of couplets that make a gutter
  private const val GUTTER_CROSS = 0.1  // share of the lines that may cross the gutter
  private const val COUPLET_SHARE = 0.5  // share of the lines that are couplet halves
  private const val JOIN_GAP = 2.5  // pieces of a half-line at most this many line heights apart are joined

  /** Two wide boxes side by side on one row (the halves of a couplet) that overlap a little are cut apart at the
   *  blank gap between them: the line finder sometimes stretches one half into the other, and the reader then reads
   *  the other half's last letters too. */
  fun partOverlaps(boxes: List<Box>, gray: Mat): List<Box> {
    if (boxes.size < 2) return boxes
    val t = otsu(gray)
    val width = gray.cols()
    val pixels = ByteArray(width * gray.rows()).also { gray.get(0, 0, it) }
    val out = boxes.map { it.copyOf() }
    for (i in out.indices) {
      for (j in i + 1 until out.size) {
        val (a, b) = out[i] to out[j]
        val (left, right) = if (a[0] <= b[0]) a to b else b to a
        val hl = left[3] - left[1]
        val hr = right[3] - right[1]
        val h = min(hl, hr)
        if (h <= 0 || h < 0.75 * max(hl, hr) || min(left[2] - left[0], right[2] - right[0]) < WIDE_HALF * h) continue
        var y0 = max(left[1], right[1]).toInt()
        var y1 = min(left[3], right[3]).toInt()
        if (y1 - y0 < 0.5 * h || left[2] <= right[0] || left[2] - right[0] > h) continue
        var x0 = max(left[0], right[0] - 3 * h).toInt()
        var x1 = min(right[2], left[2] + 3 * h).toInt()
        x0 = max(0, x0); x1 = min(width, x1); y0 = max(0, y0); y1 = min(gray.rows(), y1)  // as numpy slices
        val cols = BooleanArray(max(0, x1 - x0)) { x ->
          (y0 until y1).any { y -> (pixels[y * width + x0 + x].toInt() and 0xff) <= t }
        }
        val gap = widestBlank(cols) ?: continue
        if (gap.second - gap.first < HALF_GAP * h) continue
        val g0 = x0 + gap.first
        val g1 = x0 + gap.second
        if (g0 > right[0] || g1 < left[2] - h) continue
        left[2] = min(left[2], max((g0 + 1).toDouble(), right[0]))
        right[0] = max(right[0], min((g1 - 1).toDouble(), left[2]))
      }
    }
    return out
  }

  /** On a page of couplets (a gutter with rows that rhyme across it), the pieces of one half-line are joined into one
   *  box, and specks inside the gutter are dropped. Pages without a gutter or rhyme stay as found (the same list). */
  fun verseRows(boxes: List<Box>, texts: List<String>): List<Box> {
    val gutter = gutter(boxes) ?: return boxes
    if (Rules.isVerse(gutter.third, texts) != true) return boxes
    val (g0, g1) = gutter.first to gutter.second
    val h = lineHeight(boxes)
    fun inGutter(b: Box) = (b[0] + b[2]) / 2 in g0..g1 && b[2] - b[0] < 1.5 * h
    fun side(b: Box): String? = if (b[0] >= g0) "right" else if (b[2] <= g1) "left" else null
    val out = mutableListOf<Box>()
    for (b in boxes.filter { !inGutter(it) }.sortedBy { -it[2] }) {
      val o = out.firstOrNull { o ->
        val sameRow = min(o[3], b[3]) - max(o[1], b[1]) >= 0.5 * min(o[3] - o[1], b[3] - b[1])
        val sameSide = side(b) != null && side(b) == side(o)
        val near = o[0] - b[2] <= JOIN_GAP * h
        val ratio = (b[3] - b[1]) / max(1.0, o[3] - o[1])
        sameRow && sameSide && near && ratio in 0.6..1.6
      }
      if (o != null) {
        o[0] = min(o[0], b[0]); o[1] = min(o[1], b[1]); o[3] = max(o[3], b[3])
      } else {
        out.add(b.copyOf())
      }
    }
    if (out.size == boxes.size) return boxes
    return out.sortedWith(compareBy<Box> { it[1] }.thenBy { -it[2] })
  }

  /** (x0, x1, rows) of the blank band between the halves of couplets: at least GUTTER_ROWS rows with a wide box
   *  ending right of it and another starting left of it (rows: their (right, left) ids), couplets making up
   *  COUPLET_SHARE of the lines, and hardly any box crossing the band. Null when the page has no such band. */
  private fun gutter(boxes: List<Box>): Triple<Double, Double, List<Pair<Int, Int>>>? {
    val h = lineHeight(boxes)
    val lines = boxes.filter { it[3] - it[1] in 0.6 * h..1.8 * h && it[2] - it[0] >= h }.toHashSet()
    if (lines.size < 2 * GUTTER_ROWS) return null
    val lo = lines.minOf { it[0] }
    val hi = lines.maxOf { it[2] }
    val span = hi - lo
    val start = (lo + 0.3 * span).toInt()
    val end = (lo + 0.7 * span).toInt()
    if (end <= start) return null
    val notBlank = BooleanArray(end - start) { k ->
      val x = start + k
      lines.count { it[0] <= x && x <= it[2] } > GUTTER_CROSS * lines.size
    }
    val run = widestBlank(notBlank) ?: return null
    if (run.second - run.first < 0.3 * h) return null
    val g0 = (start + run.first).toDouble()
    val g1 = (start + run.second - 1).toDouble()
    val pairs = mutableListOf<Pair<Int, Int>>()
    for ((i, b) in boxes.withIndex()) {
      if (b !in lines || b[0] < g1) continue
      val left = boxes.indices.filter { k ->
        val c = boxes[k]
        c in lines && c[2] <= g0 && min(b[3], c[3]) - max(b[1], c[1]) >= 0.5 * min(b[3] - b[1], c[3] - c[1])
      }
      if (left.isEmpty()) continue
      var best = left[0]
      for (k in left) if (boxes[k][2] > boxes[best][2]) best = k  // the first of the widest, as Python's max
      if (min(b[2] - b[0], boxes[best][2] - boxes[best][0]) >= WIDE_HALF * h) pairs.add(i to best)
    }
    if (pairs.size < GUTTER_ROWS || 2 * pairs.size < COUPLET_SHARE * lines.size) return null
    return Triple(g0, g1, pairs)
  }

  private fun otsu(gray: Mat): Double {
    val out = Mat()
    val t = Imgproc.threshold(gray, out, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
    out.release()
    return t
  }

  /** (start, end) of the longest run of false in cols, null when there is none. */
  private fun widestBlank(cols: BooleanArray): Pair<Int, Int>? {
    var best: Pair<Int, Int>? = null
    var start: Int? = null
    for (k in 0..cols.size) {
      val v = k == cols.size || cols[k]
      val s = start
      if (!v && s == null) start = k
      else if (v && s != null) {
        if (best == null || k - s > best.second - best.first) best = s to k
        start = null
      }
    }
    return best
  }
}
