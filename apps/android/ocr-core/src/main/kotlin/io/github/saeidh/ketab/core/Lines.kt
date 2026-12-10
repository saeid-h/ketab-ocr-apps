// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** A row-major boolean image: `true` = ink. */
class Mask(val height: Int, val width: Int, val data: BooleanArray = BooleanArray(height * width)) {
  operator fun get(y: Int, x: Int) = data[y * width + x]
  operator fun set(y: Int, x: Int, v: Boolean) {
    data[y * width + x] = v
  }

  fun rowCount(y: Int, x0: Int = 0, x1: Int = width): Int {
    var n = 0
    for (x in max(0, x0) until min(width, x1)) if (data[y * width + x]) n++
    return n
  }

  fun columnAny(x: Int, y0: Int, y1: Int): Boolean {
    for (y in max(0, y0) until min(height, y1)) if (data[y * width + x]) return true
    return false
  }

  fun count() = data.count { it }
}

/** A line box (x0, y0, x1, y1) in image pixels. */
data class Box(val x0: Double, val y0: Double, val x1: Double, val y1: Double)

/** Python's `round()` (half to even) as an Int. */
fun pyRound(v: Double): Int = Math.rint(v).toInt()

/** numpy's default (linear) percentile of 8-bit values, from their histogram. */
fun percentile(hist: IntArray, total: Int, q: Double): Double {
  val index = q / 100.0 * (total - 1)
  val lo = floor(index).toInt()
  val hi = ceil(index).toInt()
  val a = valueAtRank(hist, lo)
  val b = valueAtRank(hist, hi)
  return a + (b - a) * (index - lo)
}

private fun valueAtRank(hist: IntArray, rank: Int): Double {
  var seen = 0
  for (v in hist.indices) {
    seen += hist[v]
    if (seen > rank) return v.toDouble()
  }
  return (hist.size - 1).toDouble()
}

fun histogram(pixels: ByteArray): IntArray {
  val hist = IntArray(256)
  for (p in pixels) hist[p.toInt() and 0xFF]++
  return hist
}

object Lines {
  const val GAP = 0.15  // row gaps up to this (in line heights) are inside a line

  /**
   * Row ranges [top, bottom) that hold a line of text. Thin bands next to a line (dots, vowel marks) join it, thin
   * bands farther away are lines of smaller print (or specks, if very thin); a cut-off piece of another line at the
   * top or bottom edge is dropped.
   */
  fun textBands(ink: Mask): List<IntArray> {
    val h = ink.height
    val w = ink.width
    val rows = BooleanArray(h) { ink.rowCount(it) > max(1.0, 0.003 * w) }
    var runs = Bidi.runs(rows.toList()) { it }.map { intArrayOf(it.first, it.second) }
    if (runs.isEmpty()) return emptyList()
    var tallest = runs.maxOf { it[1] - it[0] }
    val joined = mutableListOf(runs[0].copyOf())  // small gaps are inside a line (between letters, dots and marks)
    for (r in runs.drop(1)) {
      if (r[0] - joined.last()[1] <= max(1.0, GAP * tallest)) joined.last()[1] = r[1]
      else joined.add(r.copyOf())
    }
    runs = joined
    tallest = runs.maxOf { it[1] - it[0] }
    val bands = runs.filter { it[1] - it[0] >= 0.4 * tallest }.map { it.copyOf() }.toMutableList()
    val lines = mutableListOf<IntArray>()
    // thin runs, tallest first (a stable sort, as in Python)
    for (r in runs.filter { it[1] - it[0] < 0.4 * tallest }.sortedBy { it[0] - it[1] }) {
      val (a, b) = r[0] to r[1]
      val near = bands.minBy { max(a - it[1], it[0] - b) }
      if (max(a - near[1], near[0] - b) <= 0.5 * (near[1] - near[0])) {  // dots and marks of the closest line
        near[0] = min(near[0], a)
        near[1] = max(near[1], b)
      } else if (b - a >= 0.25 * tallest) {  // a line of smaller print
        lines.add(intArrayOf(a, b))
      }
    }
    bands += lines
    bands.sortWith(compareBy({ it[0] }, { it[1] }))
    val full = bands.filter { !((it[0] == 0 || it[1] == h) && it[1] - it[0] < 0.75 * tallest) }
    return full.ifEmpty { bands }
  }

  /** Share of the ink inside the boxes. */
  fun inkIn(boxes: List<Box>, ink: Mask): Double {
    val inside = Mask(ink.height, ink.width)
    for (b in boxes) {
      val y0 = max(0.0, b.y0).toInt()
      val y1 = min(ink.height, ceil(b.y1).toInt())
      val x0 = max(0.0, b.x0).toInt()
      val x1 = min(ink.width, ceil(b.x1).toInt())
      for (y in y0 until y1) for (x in x0 until x1) inside[y, x] = true
    }
    val total = ink.count()
    if (total == 0) return 0.0
    var both = 0
    for (i in ink.data.indices) if (ink.data[i] && inside.data[i]) both++
    return both.toDouble() / total
  }

  /**
   * Line boxes -> row ranges [top, bottom): boxes that overlap by half their height are one row; rows less than 0.4 of
   * the tallest (specks, marks) are dropped; neighbouring rows are cut halfway between them (the finder's boxes of
   * touching lines overlap) and trimmed to their ink. A cut-off piece of another line at the top or bottom edge is
   * dropped, as in [textBands].
   */
  fun finderRows(boxes: List<Box>, ink: Mask): List<IntArray> {
    val h = ink.height
    var rows = mutableListOf<DoubleArray>()
    for (b in boxes.sortedBy { it.y0 - it.y1 }) {  // tallest first: specks and marks join the line they sit on
      val r = rows.firstOrNull { min(it[1], b.y1) - max(it[0], b.y0) >= 0.5 * min(it[1] - it[0], b.y1 - b.y0) }
      if (r != null) {
        r[0] = min(r[0], b.y0)
        r[1] = max(r[1], b.y1)
      } else {
        rows.add(doubleArrayOf(b.y0, b.y1))
      }
    }
    if (rows.isEmpty()) return emptyList()
    val tallest = rows.maxOf { it[1] - it[0] }
    rows = rows.filter { it[1] - it[0] >= 0.4 * tallest }.toMutableList()  // a speck or a mark is not a line
    rows.sortWith(compareBy({ it[0] }, { it[1] }))
    rows = rows.filter { !((it[0] <= 1 || it[1] >= h - 1) && it[1] - it[0] < 0.75 * tallest) }
      .ifEmpty { rows }.toMutableList()
    val cuts = listOf(0) + rows.zipWithNext { a, b -> pyRound((a[1] + b[0]) / 2) } + listOf(h)
    val out = mutableListOf<IntArray>()
    for ((k, r) in rows.withIndex()) {
      val margin = 0.15 * (r[1] - r[0])  // dots and marks just outside the box, not a neighbour's cut-off piece
      val top = max(cuts[k], (r[0] - margin).toInt())
      val bottom = min(cuts[k + 1], ceil(r[1] + margin).toInt())
      val has = (max(0, top) until min(h, bottom)).filter { ink.rowCount(it) > 0 }
      if (has.isNotEmpty()) out.add(intArrayOf(has.first(), has.last() + 1))
    }
    return out
  }
}
