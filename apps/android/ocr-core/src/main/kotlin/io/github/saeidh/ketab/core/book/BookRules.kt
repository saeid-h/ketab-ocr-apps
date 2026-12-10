// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/book_rules.py (Apache-2.0, https://github.com/iw4p/ketab-ocr);
// [SequenceMatcher] follows CPython's difflib (PSF licence). Modified: ported from Python to Kotlin. See NOTICE in the
// repository root.
package io.github.saeidh.ketab.core.book

/**
 * Book-level role fixes: what one page can't tell but the whole book can (a header repeated on many pages, the book's
 * footnote style, a verse book's section titles, a scanner's stamp, numbered sections).
 */
object BookRules {
  private const val PERSIAN_LETTER = "[ء-يپچژکگی]"
  private val PERSIAN = Regex(PERSIAN_LETTER)
  // [\W_ـ=\-–—]: Python's \W inside a class, spelled out as "not a letter or digit"
  private val NUMBER_LINE = Regex("^(?:$NW|[_ـ=\\-–—])*[0-9۰-۹٠-٩]{1,4}(?:$NW|[_ـ=\\-–—])*$")
  private val SECTION_NUMBER = Regex("^(?:$NW|[_ـ\\-–—])*([0-9۰-۹٠-٩]{1,3})(?:$NW|[_ـ\\-–—])*$")
  private val ENGLISH_NOTE = Regex("^[A-Za-z\"'”“(].*[-–—]\\s*[0-9۰-۹٠-٩.]{1,4}\\s*$|^\\s*[0-9۰-۹٠-٩]{1,4}\\s*[-–—]\\s*[A-Za-z]")
  // who made this copy: scanner, publisher, translator, editor... and web addresses. Never a heading.
  private val CREDIT = Regex(
    "^$NW*(scanned\\s+by|اسکن|ناشر|انتشارات|نشر\\s|ترجمه|ترجمهٔ|مترجم|گردآوری|تألیف|تالیف|نوشته|نوشتهٔ|ویراستار|ویرایش|" +
      "به\\s*کوشش|حروفچینی|صفحه\\s*آرایی|طراح|لیتوگرافی|شابک|تیراژ|چاپ\\s*(اول|دوم|سوم|:))",
    RegexOption.IGNORE_CASE,
  )
  private val DIGIT = Regex("[0-9۰-۹٠-٩]")
  private val WEB = Regex("www\\.|https?://|\\.(com|ir|org|net)\\b|@$W", RegexOption.IGNORE_CASE)
  private val LATIN = Regex("[A-Za-z]")
  private val NOT_KEY = Regex("[0-9۰-۹٠-٩\\s]|$NW")
  // letters that differ only by their dots look alike to the reader: the same running header misread on different
  // pages keeps its dotless skeleton
  private val SKELETON: Map<Char, Char> = buildMap {
    for ((from, to) in listOf(
      "بپتثنیيئى" to 'ٮ', "جچحخ" to 'ح', "دذ" to 'د', "رزژ" to 'ر', "سش" to 'س', "صض" to 'ص', "طظ" to 'ط', "عغ" to 'ع',
      "فق" to 'ف', "کكگ" to 'ک', "آأإ" to 'ا',
    )) for (c in from) put(c, to)
  }

  private fun skeleton(s: String) = buildString { for (c in s) append(SKELETON[c] ?: c) }

  /** Text without digits, spaces and punctuation: the same running header on two pages gives the same key. */
  fun lettersKey(text: String): String = NOT_KEY.replace(text, "")

  fun fixBook(pages: List<Page>) {
    fixRoles(pages)
    markCredits(pages)
    markRunningHeaders(pages)
    markSectionNumbers(pages)
    for (p in pages) p.pairs = p.pairs.filter { (a, b) -> p.lines[a].role == Role.POETRY && p.lines[b].role == Role.POETRY }
  }

  private fun inEntry(p: Page) = p.entries.flatMap { listOf(it.first, it.second) }.toSet()

  /** Page numbers at the page edge, 'English term - number' footnotes, poetry with Latin or digits is not verse, and
   *  a verse book's short lines between couplets are section titles (or running headers). */
  fun fixRoles(pages: List<Page>) {
    val lines = pages.flatMap { it.lines }
    val verseBook = lines.count { it.role == Role.POETRY } >= 0.5 * maxOf(1, lines.size)
    val topKeys = pages.flatMap { p -> p.lines.filter { it.box[1].toDouble() / p.height < 0.16 }.map { lettersKey(it.text) }.toSet() }
      .groupingBy { it }.eachCount()
    val englishNotes = lines.count { it.role == Role.FOOTNOTE && ENGLISH_NOTE.containsMatchIn(it.text) } >= 3
    for (p in pages) {
      val inEntry = inEntry(p)
      for ((i, line) in p.lines.withIndex()) {
        if (i in inEntry) continue
        val t = line.text.trim()
        val y0 = line.box[1].toDouble() / p.height
        val y1 = line.box[3].toDouble() / p.height
        if (line.role in setOf(Role.FOOTNOTE, Role.BODY, Role.OTHER, Role.CAPTION, Role.HEADING) && NUMBER_LINE.matches(t) && (y1 > 0.88 || y0 < 0.08)) {
          line.role = Role.PAGE_NUMBER
        } else if (englishNotes && line.role in setOf(Role.BODY, Role.POETRY, Role.OTHER) && y0 > 0.6 && ENGLISH_NOTE.containsMatchIn(t)) {
          line.role = Role.FOOTNOTE
        } else if (line.role == Role.POETRY && (LATIN.containsMatchIn(t) || digitShare(t) >= 0.3)) {
          line.role = Role.BODY
        }
      }
      if (verseBook) {
        for ((i, line) in p.lines.withIndex()) {
          val t = line.text.trim()
          val narrow = (line.box[2] - line.box[0]).toDouble() / p.width < 0.45
          if (line.role == Role.BODY && i !in inEntry && PERSIAN.findAll(t).count() >= 3 && "*" !in t && narrow && t.length < 60) {
            line.role = if ((topKeys[lettersKey(t)] ?: 0) >= 3 && line.box[1].toDouble() / p.height < 0.16) Role.HEADER else Role.HEADING
          }
        }
      }
    }
  }

  fun isCredit(text: String): Boolean {
    val t = text.trim()
    return t.length < 60 && (CREDIT.find(t)?.range?.first == 0 || WEB.containsMatchIn(t))
  }

  /** Credit lines are never headings; one that repeats on several pages is a stamp or watermark and is dropped. */
  fun markCredits(pages: List<Page>) {
    val repeats = pages.flatMap { p -> p.lines.filter { isCredit(it.text) }.map { lettersKey(it.text) }.toSet() }
      .groupingBy { it }.eachCount()
    for (p in pages) {
      for (line in p.lines) {
        if (!isCredit(line.text) || line.role in setOf(Role.HEADER, Role.PAGE_NUMBER, Role.OTHER)) continue
        if ((repeats[lettersKey(line.text)] ?: 0) >= 2) {
          line.role = Role.OTHER
          for (other in p.lines) {
            if ((other.role == Role.HEADING || other.role == Role.FIGURE_TEXT) && touches(other, line)) other.role = Role.OTHER
          }
        } else if (line.role == Role.HEADING) {
          line.role = Role.BODY
          line.start = true
        }
      }
    }
  }

  /** Lines that read alike once dots are ignored. */
  private class Cluster(val skeleton: String) {
    val lines = mutableListOf<Line>()
    val pages = mutableListOf<Int>()

    fun matches(key: String): Boolean {
      val m = SequenceMatcher(key, skeleton)
      return m.realQuickRatio() >= 0.75 && m.ratio() >= 0.75
    }
  }

  /** Short lines at the top or bottom of the page that repeat (give or take misread dots) on >= minPages pages are
   *  running headers or footers. */
  fun markRunningHeaders(pages: List<Page>, minPages: Int = 3) {
    val clusters = mutableListOf<Cluster>()
    val away = mutableListOf<String>()  // short lines inside the page
    for ((k, p) in pages.withIndex()) {
      val (top, bottom, h) = edgeRows(p)
      val inEntry = inEntry(p)
      for ((i, line) in p.lines.withIndex()) {
        val key = skeleton(lettersKey(line.text))
        if (key.length < 2 || line.text.length > 60 || line.box[2] - line.box[0] > 0.6 * p.width || i in inEntry) continue
        // running heads are set small: a chapter title opening the page is taller than the text
        if ((line !in top && line !in bottom) || line.box[3] - line.box[1] > 1.4 * h) {
          away.add(key)
        } else if (line.role != Role.POETRY) {
          val cluster = clusters.firstOrNull { it.matches(key) } ?: Cluster(key).also { clusters.add(it) }
          cluster.lines.add(line)
          cluster.pages.add(k)
        }
      }
    }
    for (c in clusters) {
      if (c.pages.toSet().size < minPages) continue
      if (c.lines.any { it.role == Role.HEADER } || 3 * away.count { c.matches(it) } < c.lines.size) {
        for ((n, x) in c.lines.withIndex()) {
          // the chapter title on the chapter's first page comes before the headers that repeat it
          val opensChapter = n == 0 && x.role == Role.HEADING && c.pages[1] > c.pages[0] && !DIGIT.containsMatchIn(x.text)
          if (x.role in setOf(Role.BODY, Role.HEADING, Role.OTHER, Role.CAPTION) && !opensChapter) x.role = Role.HEADER
        }
      }
    }
  }

  /** Sections that open with a bare number on its own line are headings, once the numbers go up through the book. */
  fun markSectionNumbers(pages: List<Page>) {
    val found = mutableListOf<Pair<Int, Line>>()
    for (p in pages) {
      val inEntry = inEntry(p)
      val (_, bottom, _) = edgeRows(p)
      val heights = p.lines.filter { it.role == Role.BODY }.map { (it.box[3] - it.box[1]).toDouble() }.sorted().ifEmpty { listOf(1.0) }
      val h = heights[heights.size / 2]
      for ((i, line) in p.lines.withIndex()) {
        val m = SECTION_NUMBER.matchEntire(line.text)
        if (m != null && i !in inEntry && line !in bottom && (line.role == Role.BODY || line.role == Role.HEADING) &&
          line.box[2] - line.box[0] < 3 * h && setApart(p, line, h)
        ) found.add(Rules.toAscii(m.groupValues[1]).toInt() to line)
      }
    }
    val rising = found.zipWithNext().count { (a, b) -> b.first > a.first }
    if (found.size < 2 || rising < 0.5 * (found.size - 1)) return
    for ((_, line) in found) {
      line.role = Role.HEADING
      line.start = true
    }
  }

  /** The lines with no text above them, and those with no text below them, in their own column; and the typical
   *  line height. Compared by identity. */
  private fun edgeRows(p: Page): Triple<Set<Line>, Set<Line>, Double> {
    if (p.lines.isEmpty()) return Triple(emptySet(), emptySet(), 1.0)
    val heights = p.lines.map { (it.box[3] - it.box[1]).toDouble() }.sorted()
    val h = heights[heights.size / 2]
    fun over(a: Line, b: Line): Boolean {  // b is above a, in the same column
      val overlap = minOf(a.box[2], b.box[2]) - maxOf(a.box[0], b.box[0])
      return overlap > 0 && b.box[3] <= a.box[1] + 0.3 * h
    }
    val first = p.lines.filter { a -> p.lines.none { b -> b !== a && over(a, b) } }.toIdentitySet()
    val last = p.lines.filter { b -> p.lines.none { a -> a !== b && over(a, b) } }.toIdentitySet()
    return Triple(first, last, h)
  }

  private fun <T> List<T>.toIdentitySet(): Set<T> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<T, Boolean>()).also { it.addAll(this) }

  /** No running text right above or below the line (within half a line height); a heading next to it is fine. */
  private fun setApart(p: Page, line: Line, h: Double): Boolean {
    for (other in p.lines) {
      if (other === line || other.role !in setOf(Role.BODY, Role.POETRY, Role.FOOTNOTE)) continue
      val overlap = minOf(line.box[2], other.box[2]) - maxOf(line.box[0], other.box[0])
      val gap = maxOf(other.box[1] - line.box[3], line.box[1] - other.box[3])
      if (overlap > -2 * h && gap < 0.5 * h) return false
    }
    return true
  }

  private fun touches(a: Line, b: Line): Boolean {
    val h = maxOf(a.box[3] - a.box[1], b.box[3] - b.box[1])
    val overlap = minOf(a.box[2], b.box[2]) - maxOf(a.box[0], b.box[0])
    val gap = maxOf(a.box[1] - b.box[3], b.box[1] - a.box[3])
    return overlap > 0 && gap < 0.5 * h
  }

  private fun digitShare(text: String): Double = DIGIT.findAll(text).count().toDouble() / maxOf(1, text.replace(" ", "").length)
}

/** CPython's difflib.SequenceMatcher (no junk; autojunk only matters for 200+ characters, and keys here are short). */
class SequenceMatcher(private val a: String, private val b: String) {
  private val b2j: Map<Char, List<Int>> = b.indices.groupBy { b[it] }

  fun realQuickRatio(): Double {
    val la = a.length
    val lb = b.length
    return ratio(minOf(la, lb), la + lb)
  }

  fun ratio(): Double {
    var matches = 0
    val queue = ArrayDeque(listOf(intArrayOf(0, a.length, 0, b.length)))
    while (queue.isNotEmpty()) {
      val (alo, ahi, blo, bhi) = queue.removeLast()
      val (i, j, k) = longestMatch(alo, ahi, blo, bhi)
      if (k > 0) {
        matches += k
        if (alo < i && blo < j) queue.addLast(intArrayOf(alo, i, blo, j))
        if (i + k < ahi && j + k < bhi) queue.addLast(intArrayOf(i + k, ahi, j + k, bhi))
      }
    }
    return ratio(matches, a.length + b.length)
  }

  private fun ratio(matches: Int, length: Int) = if (length > 0) 2.0 * matches / length else 1.0

  private fun longestMatch(alo: Int, ahi: Int, blo: Int, bhi: Int): IntArray {
    var besti = alo
    var bestj = blo
    var bestSize = 0
    var j2len = HashMap<Int, Int>()
    for (i in alo until ahi) {
      val next = HashMap<Int, Int>()
      for (j in b2j[a[i]] ?: emptyList()) {
        if (j < blo) continue
        if (j >= bhi) break
        val k = (j2len[j - 1] ?: 0) + 1
        next[j] = k
        if (k > bestSize) {
          besti = i - k + 1
          bestj = j - k + 1
          bestSize = k
        }
      }
      j2len = next
    }
    return intArrayOf(besti, bestj, bestSize)
  }
}
