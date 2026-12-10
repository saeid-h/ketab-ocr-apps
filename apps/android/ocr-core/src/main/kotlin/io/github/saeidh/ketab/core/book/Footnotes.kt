// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/footnotes.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

/** An 8-bit grayscale page, row by row. */
class Gray(val width: Int, val height: Int, val data: ByteArray) {
  operator fun get(x: Int, y: Int): Int = data[y * width + x].toInt() and 0xff
}

/**
 * Footnotes from the separator rule: the short horizontal line printed above a page's footnotes. A line becomes a
 * footnote when it lies wholly below the lowest rule that has text both above and below it, and it is no taller than
 * the body text; when most lines under the rule pass that test, the rest are footnotes too.
 */
object Footnotes {
  private const val MAX_HEIGHT = 0.92  // a footnote line is at most this tall, relative to the body text

  class Rule(val x0: Int, val x1: Int, val y: Double)

  /** Thin dark horizontal runs in the lower 60% of the page. */
  fun separatorRules(gray: Gray, minFrac: Double = 0.08, maxFrac: Double = 0.5): List<Rule> {
    val height = gray.height
    val width = gray.width
    fun dark(x: Int, y: Int) = gray[x, y] < 128
    fun darkShare(y0: Int, y1: Int, x0: Int, x1: Int): Double {  // mean of dark[y0:y1, x0:x1]
      val ys = maxOf(0, y0) until minOf(height, y1)
      if (ys.isEmpty() || x1 <= x0) return Double.NaN
      var n = 0
      for (y in ys) for (x in x0 until x1) if (dark(x, y)) n++
      return n.toDouble() / (ys.count() * (x1 - x0))
    }
    val out = mutableListOf<Rule>()
    var y = (height * 0.4).toInt()
    while (y < height - 2) {
      var count = 0
      for (x in 0 until width) if (dark(x, y)) count++
      if (count >= minFrac * width) {
        // the longest run of dark pixels in the row
        var x0 = 0
        var x1 = 0
        var x = 0
        while (x < width) {
          if (dark(x, y)) {
            val s = x
            while (x < width && dark(x, y)) x++
            if (x - s > x1 - x0) {
              x0 = s
              x1 = x
            }
          } else x++
        }
        if (minFrac * width <= x1 - x0 && x1 - x0 <= maxFrac * width) {
          var thick = 1
          while (y + thick < height && darkShare(y + thick, y + thick + 1, x0, x1) > 0.8) thick++
          val above = if (y > 4) darkShare(maxOf(0, y - 4), y - 1, x0, x1) else 0.0
          val below = if (y + thick + 4 < height) darkShare(y + thick + 1, y + thick + 4, x0, x1) else 0.0
          // thin, with little ink just above and below: a rule, not a line of text; and free-standing, not the
          // edge of a table or a frame (those meet vertical strokes at their ends)
          if (thick <= maxOf(3, height / 400) && above < 0.15 && below < 0.15 &&
            maxOf(stroke(gray, x0, y, thick), stroke(gray, x1 - 1, y, thick)) < 0.01 * height
          ) {
            out.add(Rule(x0, x1, y + thick / 2.0))
            y += thick + 2
            continue
          }
        }
      }
      y += 1
    }
    return out
  }

  /** Longest vertical dark run leaving the rule at column x (+-2 px), up or down. */
  private fun stroke(gray: Gray, x: Int, y: Int, thick: Int): Int {
    var best = 0
    for (col in maxOf(0, x - 2) until minOf(gray.width, x + 3)) {
      var up = 0
      while (y - 1 - up >= 0 && gray[col, y - 1 - up] < 128) up++
      var down = 0
      while (y + thick + down < gray.height && gray[col, y + thick + down] < 128) down++
      best = maxOf(best, up, down)
    }
    return best
  }

  /** [regions]: table and picture boxes; a rule inside one is part of it, not a footnote separator. */
  fun applySeparatorRule(
    roles: Map<Int, Role>, boxes: List<Box>, gray: Gray, rules: List<Rule>, regions: List<Box>,
  ): MutableMap<Int, Role> {
    val out = roles.toMutableMap()
    if (boxes.isEmpty()) return out
    val pad = 0.01 * gray.height
    val left = boxes.minOf { it[0] }
    val right = boxes.maxOf { it[2] }
    val found = rules.filter { r ->  // rules over these lines (one page of a spread), outside tables and pictures
      val cx = (r.x0 + r.x1) / 2.0
      left - pad <= cx && cx <= right + pad &&
        regions.none { it[0] - pad <= cx && cx <= it[2] + pad && it[1] - pad <= r.y && r.y <= it[3] + pad }
    }
    if (found.isEmpty()) return out
    val heights = boxes.indices.filter { roles[it] == Role.BODY || roles[it] == Role.POETRY }.map { boxes[it][3] - boxes[it][1] }
      .sorted().ifEmpty { boxes.map { it[3] - it[1] }.sorted() }
    val bodyHeight = heights[heights.size / 2]
    var ruleY: Double? = null
    for (r in found.sortedBy { -it.y }) {
      val above = boxes.indices.filter { boxes[it][3] < r.y && roles[it] in setOf(Role.BODY, Role.POETRY, Role.HEADING) }
      val below = boxes.indices.filter { boxes[it][1] > r.y }
      if (above.isNotEmpty() && below.isNotEmpty() && below.size < 0.6 * boxes.size) {
        ruleY = r.y
        break
      }
    }
    if (ruleY == null) return out
    val below = boxes.indices.filter { boxes[it][1] > ruleY }
    for (i in below) {
      val b = boxes[i]
      if (roles[i] in setOf(Role.BODY, Role.OTHER, Role.HEADING, Role.CAPTION) && b[3] - b[1] <= MAX_HEIGHT * bodyHeight) {
        out[i] = Role.FOOTNOTE
      }
    }
    if (below.count { out[it] == Role.FOOTNOTE } >= 0.5 * below.size) {
      for (i in below) if (out[i] in setOf(Role.BODY, Role.OTHER, Role.CAPTION)) out[i] = Role.FOOTNOTE
    }
    return out
  }
}
