// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/rules.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin; the rules-only path (no layout detector) is left out, the app always has
// the detector. See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

import kotlin.math.abs

/**
 * Page layout rules on top of the found lines: split two-page spreads, give each line a role, order the lines, mark
 * paragraph starts and couplets. Right-to-left throughout: columns right to left, a spread's right page first, a
 * couplet's right half first. The layout detector's regions arrive as per-line role hints and win where they exist.
 */
object Rules {
  private val HINTED = setOf(Role.HEADING, Role.HEADER, Role.FOOTNOTE, Role.CAPTION, Role.TABLE, Role.FIGURE_TEXT, Role.CODE)
  private val FLOWING = setOf(Role.BODY, Role.HEADING, Role.POETRY, Role.CAPTION, Role.CODE)
  private val DIGITS_ONLY = Regex("^[\\s\\-–—()\\[\\]۰-۹٠-٩0-9.:/]+$")
  private val LEADER_NUMBER = Regex("^[\\s.…·ـ_\\-]*[0-9۰-۹٠-٩]{1,4}[\\s.…·ـ_\\-]*$")  // "۴۳......": a contents page number
  private val LEADER = Regex("^[\\s.…·ـ_\\-]*$")
  val PERSIAN_LETTER = Regex("[ء-يپچژکگیۀ]")
  private val FOLD = mapOf('ي' to 'ی', 'ى' to 'ی', 'ك' to 'ک', 'ة' to 'ه', 'ۀ' to 'ه', 'أ' to 'ا', 'إ' to 'ا', 'آ' to 'ا')
  private val NOTE_NUMBER = Regex("^$NW{0,2}([0-9۰-۹٠-٩]{1,3})\\s*[.)\\-:]|^[^.:]{1,40}\\.\\s*([0-9۰-۹٠-٩]{1,3})\\s*:")

  class Layout(
    val order: MutableList<Int> = mutableListOf(),
    val roles: MutableMap<Int, Role> = mutableMapOf(),
    val starts: MutableSet<Int> = mutableSetOf(),
    var pairs: List<Pair<Int, Int>> = emptyList(),  // couplets: (right half, left half)
    var entries: List<Pair<Int, Int>> = emptyList(),  // contents rows: (title, page number)
    var spread: Boolean = false,
  )

  /** [hints]: per-line roles from the layout detector; [figures]: picture boxes, which narrow the lines beside them. */
  fun layout(
    boxes: List<Box>, texts: List<String>, width: Double, height: Double, hints: Map<Int, Role>, figures: List<Box>,
  ): Layout {
    val out = Layout()
    if (boxes.isEmpty()) return out
    val hm = lineHeight(boxes)
    val spread = splitSpread(boxes, width, height)
    out.spread = spread != null
    val pairs = mutableListOf<Pair<Int, Int>>()
    val entries = mutableListOf<Pair<Int, Int>>()
    for (ids in spread?.toList() ?: listOf(boxes.indices.toList())) {
      val part = page(ids, boxes, texts, hm, hints, figures)
      out.order += part.order
      out.roles.putAll(part.roles)
      out.starts += part.starts
      pairs += part.pairs
      entries += part.entries
    }
    out.pairs = pairs
    out.entries = entries
    return out
  }

  /** A landscape scan of two pages: the widest empty vertical band near the middle. (right page ids, left page ids). */
  fun splitSpread(boxes: List<Box>, width: Double, height: Double): Pair<List<Int>, List<Int>>? {
    if (width < 1.1 * height || boxes.size < 6) return null
    val cover = IntArray(width.toInt() + 1)
    val cy = boxes.map { (it[1] + it[3]) / 2 }
    val yLo = percentile(cy, 5.0)
    val yHi = percentile(cy, 95.0)
    for ((b, c) in boxes.zip(cy)) {
      // only body lines count: a line spanning both pages would be a merge error, margins say nothing of the gutter
      if (b[2] - b[0] < 0.6 * width && yLo <= c && c <= yHi) {
        for (x in b[0].toInt()..minOf(b[2].toInt(), cover.size - 1)) cover[x] += 1
      }
    }
    val allowed = maxOf(1, (0.04 * boxes.size).toInt())  // a speck or a stray mark may cross the gutter
    var bestRun = 0
    var gutter: Int? = null
    var run = 0
    for (x in (0.35 * width).toInt() until (0.65 * width).toInt()) {
      run = if (cover[x] <= allowed) run + 1 else 0
      if (run > bestRun) {
        bestRun = run
        gutter = x - run / 2
      }
    }
    if (gutter == null || bestRun < 0.01 * width) return null
    val right = boxes.indices.filter { (boxes[it][0] + boxes[it][2]) / 2 >= gutter }
    val left = boxes.indices.filter { (boxes[it][0] + boxes[it][2]) / 2 < gutter }
    return right to left
  }

  /** Do these side-by-side rows rhyme like Persian verse? null when there is too little text to judge. */
  fun isVerse(pairs: List<Pair<Int, Int>>, texts: List<String>): Boolean? {
    val both = pairs.map { (a, b) -> ending(texts[a], 1) to ending(texts[b], 1) }.filter { it.first != null && it.second != null }
    if (both.size < 3) return null
    if (both.count { it.first == it.second } >= 0.5 * both.size) return true  // masnavi: each couplet rhymes in itself
    val ends = pairs.mapNotNull { ending(texts[it.second], 2) }
    // ghazal: one rhyme throughout
    return ends.size >= 4 && ends.groupingBy { it }.eachCount().values.max() >= 0.6 * ends.size
  }

  /** Lines grouped into rows (centres within half a line height), top to bottom. */
  fun rows(ids: List<Int>, boxes: List<Box>, hm: Double): List<List<Int>> {
    val out = mutableListOf<Pair<Double, MutableList<Int>>>()
    for (i in ids.sortedBy { (boxes[it][1] + boxes[it][3]) / 2 }) {
      val cy = (boxes[i][1] + boxes[i][3]) / 2
      if (out.isNotEmpty() && abs(cy - out.last().first) < 0.5 * hm) out.last().second.add(i)
      else out.add(cy to mutableListOf(i))
    }
    return out.map { it.second }
  }

  /** Lines grouped into columns by horizontal overlap, right to left. */
  fun columns(ids: List<Int>, boxes: List<Box>, hm: Double): List<List<Int>> {
    class Group(var x1: Double, val ids: MutableList<Int>)
    val groups = mutableListOf<Group>()
    for (i in ids.sortedBy { boxes[it][0] }) {
      if (groups.isNotEmpty() && boxes[i][0] <= groups.last().x1 - 0.4 * hm) {
        groups.last().ids.add(i)
        groups.last().x1 = maxOf(groups.last().x1, boxes[i][2])
      } else groups.add(Group(boxes[i][2], mutableListOf(i)))
    }
    return groups.sortedBy { -it.x1 }.map { it.ids }
  }

  fun fold(text: String): String = buildString { for (c in text) append(FOLD[c] ?: c) }

  private fun ending(text: String, n: Int): String? {
    val letters = PERSIAN_LETTER.findAll(fold(text)).joinToString("") { it.value }
    return if (letters.length >= n) letters.takeLast(n) else null
  }

  /** Rows of exactly two boxes with a gap between them, the gaps lined up over >= 2 rows -> (right, left) pairs. */
  private fun coupletRows(ids: List<Int>, boxes: List<Box>, hm: Double): List<Pair<Int, Int>> {
    data class C(val a: Int, val b: Int, val gap: Double)
    val candidates = mutableListOf<C>()
    for (row in rows(ids, boxes, hm)) {
      if (row.size == 2) {
        val (a, b) = row.sortedBy { -boxes[it][2] }
        if (boxes[a][0] - boxes[b][2] > 0.8 * hm) candidates.add(C(a, b, (boxes[a][0] + boxes[b][2]) / 2))
      }
    }
    if (candidates.size < 2) return emptyList()
    val mid = median(candidates.map { it.gap })
    val span = candidates.maxOf { boxes[it.a][2] } - candidates.minOf { boxes[it.b][0] }
    return candidates.filter { abs(it.gap - mid) < 0.08 * span }.map { it.a to it.b }
  }

  /** Rows of a contents page: a title on the right, its page number on the left (>= 3 rows). [(title, number)] */
  fun contentsRows(ids: List<Int>, boxes: List<Box>, texts: List<String>, hm: Double): List<Pair<Int, Int>> {
    val found = mutableListOf<Pair<Int, Int>>()
    for (row in rows(ids, boxes, hm)) {
      val r = row.sortedBy { -boxes[it][2] }.filter { !LEADER.matches(texts[it]) }
      if (r.size == 2) {
        val (title, number) = r
        if (LEADER_NUMBER.matches(texts[number]) && PERSIAN_LETTER.findAll(texts[title]).count() >= 2) found.add(title to number)
      }
    }
    return if (found.size >= 3) found else emptyList()
  }

  private fun page(
    ids: List<Int>, boxes: List<Box>, texts: List<String>, hm: Double, hints: Map<Int, Role>, figures: List<Box>,
  ): Layout {
    val out = Layout()
    if (ids.isEmpty()) return out
    val roles = out.roles
    val starts = out.starts
    val top = ids.minOf { boxes[it][1] }
    val bottom = ids.maxOf { boxes[it][3] }
    val span = maxOf(1.0, bottom - top)
    val byY = ids.sortedBy { boxes[it][1] }
    val gaps = byY.zipWithNext { a, b -> boxes[b][1] - boxes[a][1] }.filter { it > 0 && it < 3 * hm }
    val step = median(gaps.ifEmpty { listOf(1.5 * hm) })

    // contents rows: the title and its page number are one entry, read together
    out.entries = contentsRows(ids, boxes, texts, hm)
    for ((title, number) in out.entries) {
      roles[title] = Role.BODY
      roles[number] = Role.BODY
      starts.add(title)
    }

    // page numbers: digits only, at the top or bottom edge of the text area
    for (i in ids) {
      if (i in roles) continue
      val t = texts[i].trim()
      val atEdge = boxes[i][1] - top < 0.06 * span || bottom - boxes[i][3] < 0.06 * span
      if (atEdge && ((t.isNotEmpty() && DIGITS_ONLY.matches(t) && t.length <= 6) ||
          (t.isEmpty() && boxes[i][2] - boxes[i][0] < 2.5 * hm))
      ) roles[i] = Role.PAGE_NUMBER
    }

    // the detector's roles win over the rules below
    for ((k, i) in byY.withIndex()) {
      val hint = hints[i]
      if (hint in HINTED && i !in roles) {
        roles[i] = hint!!
        val prev = if (k > 0) byY[k - 1] else null
        val opensBlock = prev == null || roles[prev] != hint || boxes[i][1] - boxes[prev][3] > 0.8 * hm
        // a program line stands on its own; a heading, note or caption starts where its block starts
        if (hint == Role.CODE || (hint in setOf(Role.HEADING, Role.FOOTNOTE, Role.CAPTION) && opensBlock)) starts.add(i)
      }
    }
    var rest = byY.filter { it !in roles }

    // couplets: rows of two that rhyme
    var pairs = coupletRows(rest, boxes, hm)
    if (isVerse(pairs, texts) == false) pairs = emptyList()
    for ((a, b) in pairs) {
      roles[a] = Role.POETRY
      roles[b] = Role.POETRY
      starts.add(a)
    }
    out.pairs = pairs
    rest = rest.filter { it !in roles }

    for (col in columns(rest, boxes, hm)) columnRoles(col, boxes, roles, starts, hm, figures)

    out.order += order(ids, boxes, texts, roles, pairs + out.entries, hm)
    return out
  }

  /** Body and paragraph starts in one column. */
  private fun columnRoles(
    col: List<Int>, boxes: List<Box>, roles: MutableMap<Int, Role>, starts: MutableSet<Int>, hm: Double, figures: List<Box>,
  ) {
    val x0 = percentile(col.map { boxes[it][0] }, 10.0)
    val x1 = percentile(col.map { boxes[it][2] }, 90.0)
    val width = maxOf(1.0, x1 - x0)
    val (left, right) = textEdges(col, boxes, figures, x0, x1, hm)
    val ys = col.sortedBy { boxes[it][1] }
    for (i in col) roles.getOrPut(i) { Role.BODY }
    // a paragraph starts after a short line, or with an indented first line (measured from the edges of the text
    // beside it: a picture in the column narrows the lines next to it, which are neither short nor indented)
    val body = ys.filter { roles[it] == Role.BODY }
    for ((p, i) in body.zipWithNext()) {
      val short = right.getValue(i) - boxes[i][2]
      if ((0.8 * hm < short && short < 0.5 * width) || boxes[p][0] - left.getValue(p) > 2.0 * hm) starts.add(i)
    }
    if (body.isNotEmpty()) {
      val k = ys.indexOf(body[0])
      val first = body[0]
      val short = right.getValue(first) - boxes[first][2]
      if ((k > 0 && roles[ys[k - 1]] == Role.HEADING) || (0.8 * hm < short && short < 0.5 * width)) starts.add(first)
    }
  }

  /** Left and right text edges of each line: the column's, or for lines beside a picture, the text's beside it. */
  private fun textEdges(
    col: List<Int>, boxes: List<Box>, figures: List<Box>, x0: Double, x1: Double, hm: Double,
  ): Pair<Map<Int, Double>, Map<Int, Double>> {
    val left = col.associateWith { x0 }.toMutableMap()
    val right = col.associateWith { x1 }.toMutableMap()
    for (f in figures) {
      val beside = col.filter { boxes[it][1] < f[3] && boxes[it][3] > f[1] }
      val onLeft = beside.filter { f[2] <= boxes[it][0] + 0.5 * hm }  // picture to the left of the line
      val onRight = beside.filter { f[0] >= boxes[it][2] - 0.5 * hm }
      if (onLeft.size >= 2) {
        val edge = percentile(onLeft.map { boxes[it][0] }, 10.0)
        for (i in onLeft) left[i] = maxOf(left.getValue(i), edge)
      }
      if (onRight.size >= 2) {
        val edge = percentile(onRight.map { boxes[it][2] }, 90.0)
        for (i in onRight) right[i] = minOf(right.getValue(i), edge)
      }
    }
    return left to right
  }

  fun toAscii(s: String): String = buildString {
    for (c in s) append(
      when (c) {
        in '۰'..'۹' -> '0' + (c - '۰')
        in '٠'..'٩' -> '0' + (c - '٠')
        else -> c
      },
    )
  }

  /** Numbered notes follow their numbers; kept as they are unless every note is numbered. */
  private fun byNoteNumber(notes: List<Int>, texts: List<String>): List<Int> {
    val groups = mutableListOf<Pair<Int, MutableList<Int>>>()
    for (i in notes) {
      val m = NOTE_NUMBER.find(texts[i])?.takeIf { it.range.first == 0 }
      if (m != null) {
        val number = (m.groups[1] ?: m.groups[2])!!.value
        groups.add(toAscii(number).toInt() to mutableListOf(i))
      } else if (groups.isNotEmpty()) groups.last().second.add(i)
      else return notes
    }
    if (groups.size < 2) return notes
    return groups.sortedBy { it.first }.flatMap { it.second }
  }

  private const val MIN_COLUMN_ROWS = 3  // rows of two lines that show where a gutter runs
  private const val COLUMN_ROWS = 6  // rows side by side that are two columns of running text, not couplets or labels
  private const val FULL_WIDTH = 0.7  // running text: the median line fills this share of its column's width

  /** More Persian or Arabic letters than Latin ones: a line read right to left. */
  fun rtl(text: String?): Boolean {
    val t = text ?: ""
    return t.count { it in '\u0600'..'\u06FF' } > t.count { it in 'A'..'Z' || it in 'a'..'z' }
  }

  /** A column's lines in reading order. Rows of two lines show where a gutter runs; rows with a line across it (a
   *  spanning title, a masthead) cut the column into segments. A segment of COLUMN_ROWS or more rows with running text
   *  on both sides is two columns that [columns] joined because of the spanning lines: right column top to bottom, then
   *  the left one. Everything else (a couplet or two in prose, a label table, a label beside a formula) goes row by
   *  row, each row right to left unless it is code or Latin with no Persian line. */
  private fun inRows(col: List<Int>, boxes: List<Box>, texts: List<String>, roles: Map<Int, Role>, hm: Double): List<Int> {
    val rs = rows(col, boxes, hm)
    fun ltr(ids: List<Int>) = ids.any { roles[it] == Role.CODE } ||
      (ids.none { rtl(texts[it]) } && ids.any { i -> texts[i].any { it in 'A'..'Z' || it in 'a'..'z' } })
    fun byRows(part: List<List<Int>>) = part.flatMap { row ->
      val left = ltr(row)
      row.sortedBy { if (left) boxes[it][0] else -boxes[it][2] }
    }
    val gaps = rs.filter { it.size == 2 }.mapNotNull { row ->
      val (a, b) = row.sortedBy { -boxes[it][2] }
      if (boxes[b][2] < boxes[a][0]) (boxes[b][2] + boxes[a][0]) / 2 else null
    }
    if (gaps.size < MIN_COLUMN_ROWS) return byRows(rs)
    val x = median(gaps)
    // running text: most lines as wide as their column (labels are ragged)
    fun full(side: List<Int>): Boolean {
      if (side.isEmpty()) return false
      val w = side.map { boxes[it][2] - boxes[it][0] }.sorted()
      return w[w.size / 2] >= FULL_WIDTH * (side.maxOf { boxes[it][2] } - side.minOf { boxes[it][0] })
    }
    val out = mutableListOf<Int>()
    val seg = mutableListOf<List<Int>>()
    fun flush() {
      val both = seg.count { row -> row.any { boxes[it][2] <= x } && row.any { boxes[it][0] >= x } }
      val ids = seg.flatten()
      val right = ids.filter { boxes[it][0] >= x }
      val left = ids.filter { boxes[it][2] <= x }
      if (both >= COLUMN_ROWS && ids.size < col.size && full(right) && full(left)) {
        val (first, second) = if (ltr(ids)) left to right else right to left
        out += inRows(first, boxes, texts, roles, hm) + inRows(second, boxes, texts, roles, hm)
      } else out += byRows(seg)
      seg.clear()
    }
    for (row in rs) {
      if (row.any { boxes[it][0] < x && x < boxes[it][2] }) {
        flush()
        out += byRows(listOf(row))
      } else seg.add(row)
    }
    flush()
    return out
  }

  /** Header, columns right to left (a pair's second line right after the first), tables and figure text as blocks
   *  where they start, footnotes, page numbers last. */
  private fun order(
    ids: List<Int>, boxes: List<Box>, texts: List<String>, roles: Map<Int, Role>, pairs: List<Pair<Int, Int>>, hm: Double,
  ): List<Int> {
    val leftOf = pairs.toMap()
    val seconds = leftOf.values.toSet()
    val main = ids.filter { roles[it] in FLOWING && it !in seconds }
    val flow = mutableListOf<Int>()
    for (col in columns(main, boxes, hm)) {
      for (i in inRows(col, boxes, texts, roles, hm)) {
        flow.add(i)
        leftOf[i]?.let { flow.add(it) }
      }
    }
    for (kind in listOf(Role.TABLE, Role.FIGURE_TEXT)) {
      val block = ids.filter { roles[it] == kind }
      if (block.isEmpty()) continue
      val seq = rows(block, boxes, hm).flatMap { row -> row.sortedBy { -boxes[it][2] } }
      val y0 = block.minOf { boxes[it][1] }
      val at = flow.indexOfFirst { boxes[it][1] > y0 && roles[it] != Role.CAPTION }.let { if (it < 0) flow.size else it }
      flow.addAll(at, seq)
    }
    val header = ids.filter { roles[it] == Role.HEADER }
      .sortedWith(compareBy<Int> { boxes[it][1] }.thenBy { -boxes[it][2] })
    // notes set in two columns are read column by column, right column first
    val notes = byNoteNumber(
      columns(ids.filter { roles[it] == Role.FOOTNOTE }, boxes, hm).flatMap { col -> col.sortedBy { boxes[it][1] } },
      texts,
    )
    val numbers = ids.filter { roles[it] == Role.PAGE_NUMBER }
    return header + flow + notes + numbers
  }
}
