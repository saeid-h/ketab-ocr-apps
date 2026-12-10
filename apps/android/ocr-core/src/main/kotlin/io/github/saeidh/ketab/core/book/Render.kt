// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/render.py and toc.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin; the renderer keeps each chunk as blocks (what export.py reads back out of
// the XHTML) and writes the XHTML from them. See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

/** One piece of the book's text, in reading order. */
class Block(
  val kind: Kind,
  var text: String = "",
  val parts: List<String> = emptyList(),  // couplet: right half, left half
  val rows: List<List<String>> = emptyList(),  // table: rows of cells, right to left
  val spans: List<List<IntArray>> = emptyList(),  // table: (rowspan, colspan) of each cell
  val src: String = "",  // figure, ornament: assets/<file>
  val caption: String = "",
  val anchor: String = "",  // heading: its id in the chunk
) {
  enum class Kind { HEADING, PARAGRAPH, COUPLET, NOTE, CODE, TABLE, FIGURE, ORNAMENT }

  /** The block as the renderer's XHTML. */
  fun html(): String = when (kind) {
    Kind.PARAGRAPH -> "<p>${esc(text)}</p>"
    Kind.NOTE -> "<aside class=\"fn\">${esc(text)}</aside>"
    Kind.HEADING -> "<h3 id=\"$anchor\">${esc(text)}</h3>"
    Kind.COUPLET -> "<div class=\"beyt\"><span>${esc(parts[0])}</span><span>${esc(parts[1])}</span></div>"
    Kind.CODE -> "<pre>${esc(text)}</pre>"
    Kind.TABLE -> {
      val body = rows.withIndex().joinToString("") { (r, row) ->
        "<tr>" + row.withIndex().joinToString("") { (k, c) -> "<td${span(r, k)}>${esc(c)}</td>" } + "</tr>"
      }
      "<table>${if (caption.isNotEmpty()) "<caption>${esc(caption)}</caption>" else ""}$body</table>"
    }
    Kind.ORNAMENT -> "<div class=\"orn\"><img src=\"$src\" alt=\"\"/></div>"
    Kind.FIGURE -> {
      val figcaption = if (caption.isNotEmpty()) "<figcaption>${esc(caption)}</figcaption>" else ""
      "<figure><img src=\"$src\" alt=\"${esc(caption)}\"/>$figcaption</figure>"
    }
  }

  private fun span(r: Int, k: Int): String {
    if (r >= spans.size || k >= spans[r].size) return ""
    val (rowspan, colspan) = spans[r][k]
    return (if (rowspan > 1) " rowspan=\"$rowspan\"" else "") + (if (colspan > 1) " colspan=\"$colspan\"" else "")
  }

  companion object {
    /** Python's html.escape. */
    fun esc(s: String): String = buildString {
      for (c in s) append(
        when (c) {
          '&' -> "&amp;"
          '<' -> "&lt;"
          '>' -> "&gt;"
          '"' -> "&quot;"
          '\'' -> "&#x27;"
          else -> c
        },
      )
    }
  }
}

class Heading(val text: String, val chunk: Int, val anchor: String)

/**
 * Pages -> chunks of blocks, one chunk per page. A paragraph that runs over a page break stays one paragraph;
 * footnotes are placed after the paragraph they interrupt. Headings are collected for the table of contents.
 */
class BookRenderer {
  val headings = mutableListOf<Heading>()
  val chunks = mutableListOf<MutableList<Block>>()
  private val para = mutableListOf<String>()  // the open paragraph's lines
  private val notes = mutableListOf<Block>()  // the notes that interrupted it
  private var source: String? = null

  companion object {
    private val NOTE_START = Regex("^[(\\[]?[0-9۰-۹٠-٩*]")
    private val TERM_NOTE = Regex("^[^.:]{1,40}\\.\\s*[0-9۰-۹٠-٩]{1,3}\\s*:")  // "Limoge .۲: ...": a Latin term's note
    private val NOTE_INSIDE = Regex("\\s(?=[^\\s.:]{2,40}\\s?\\.\\s*[0-9۰-۹٠-٩]{1,3}\\s*:)")  // "... Limoge .۲: ..." starts a new note
    private val NUMBER_START = Regex("^[0-9۰-۹٠-٩]")
    private val WORDY = Regex("$W{2,}")

    const val CSS = "body{direction:rtl;font-family:serif;line-height:1.8}" +
      " .beyt{display:flex;justify-content:space-between;margin:.2em 2em} .beyt span{width:45%;text-align:center}" +
      " figure{text-align:center} figure img{max-width:100%} .orn{text-align:center} .orn img{max-height:2em}" +
      " aside.fn{font-size:.85em;border-top:1px solid #999}" +
      " table{border-collapse:collapse;margin:auto} td{border:1px solid #888;padding:.2em .5em}" +
      " pre{direction:ltr;text-align:left;background:#f4f4f4;padding:.5em;white-space:pre-wrap}"
  }

  fun render(pages: List<Page>): List<List<Block>> {
    for (page in pages) {
      val src = page.source?.pdf
      if (chunks.isNotEmpty() && src != source) close()  // a paragraph never runs from one file into the next
      source = src
      chunks.add(page(page))
    }
    close()
    return chunks
  }

  private fun close() {
    val tail = flushParts()
    if (chunks.isNotEmpty()) chunks.last().addAll(tail)
  }

  private fun flushParts(): List<Block> {
    val out = (if (para.isNotEmpty()) listOf(Block(Block.Kind.PARAGRAPH, para.joinToString(" "))) else emptyList()) + notes
    para.clear()
    notes.clear()
    return out
  }

  private fun page(p: Page): MutableList<Block> {
    val out = mutableListOf<Block>()
    val lines = p.lines
    val partner = p.pairs.toMap() + p.pairs.associate { (a, b) -> b to a }
    val inAsset = p.assets.filter { (it.label == "table" || it.label == "picture") && !it.text }
      .flatMap { a -> lines.indices.filter { containsCenter(a.box.d(), lines[it].box.d()) } }.toSet()
    val captionOf = p.assets.withIndex().flatMap { (k, a) -> a.captionLines.map { it to k } }.toMap()
    val pending = p.assets.indices.sortedBy { p.assets[it].box[1] }.toMutableList()
    val done = mutableSetOf<Int>()
    val code = mutableListOf<String>()  // program lines of the open code block
    fun flush() = out.addAll(flushParts())
    fun closeCode() {
      if (code.isNotEmpty()) {
        out.add(Block(Block.Kind.CODE, code.joinToString("\n")))
        code.clear()
      }
    }
    for (i in p.order) {
      val line = lines[i]
      if (i in done || i in inAsset || i in captionOf || line.role in Role.OUT_OF_FLOW) continue
      if (line.role == Role.FOOTNOTE) {
        note(line)
        continue
      }
      // an asset goes in before the first line of running text below its top edge
      while (pending.isNotEmpty() && p.assets[pending[0]].box[1] < line.box[1]) {
        closeCode()
        flush()
        out.addAll(assetBlocks(p.assets[pending.removeAt(0)], lines))
      }
      if (line.role == Role.CODE) {
        flush()
        code.add(line.text)
        continue
      }
      closeCode()
      if (line.role == Role.POETRY && i in partner) {
        flush()
        val b = partner.getValue(i)
        done += listOf(i, b)
        out.add(Block(Block.Kind.COUPLET, parts = listOf(lines[i].text, lines[b].text)))
      } else if (line.role == Role.HEADING) {
        flush()
        val text = headingText(p, i, done)
        val anchor = "h${headings.size}"
        headings.add(Heading(text, chunks.size, anchor))
        out.add(Block(Block.Kind.HEADING, text, anchor = anchor))
      } else {
        if (line.start || line.role == Role.CAPTION) flush()
        para.add(line.text)
      }
    }
    closeCode()
    if (pending.isNotEmpty()) {
      flush()
      for (k in pending) out.addAll(assetBlocks(p.assets[k], lines))
    } else if (para.isEmpty()) {
      out.addAll(notes)
      notes.clear()
    }
    return out
  }

  /** A footnote line opens a new note when it starts with a number or marker, or is indented; otherwise it continues
   *  the last note. A line can also hold the start of the next note ('Term .2: ...'). */
  private fun note(line: Line) {
    val parts = splitBefore(line.text).filter { it.isNotBlank() }
    for ((k, part) in parts.withIndex()) {
      if (k == 0 && notes.isNotEmpty() && !line.start && NOTE_START.find(part) == null && TERM_NOTE.find(part) == null) {
        notes.last().text += " $part"
      } else notes.add(Block(Block.Kind.NOTE, part.trim()))
    }
  }

  /** Python's NOTE_INSIDE.split: the whitespace before each note start is dropped. */
  private fun splitBefore(text: String): List<String> {
    val out = mutableListOf<String>()
    var pos = 0
    for (m in NOTE_INSIDE.findAll(text)) {
      out.add(text.substring(pos, m.range.first))
      pos = m.range.last + 1
    }
    out.add(text.substring(pos))
    return out
  }

  /** A heading that wraps onto the next line is one heading. */
  private fun headingText(p: Page, i: Int, done: MutableSet<Int>): String {
    var line = p.lines[i]
    val text = StringBuilder(line.text)
    for (j in p.order.drop(p.order.indexOf(i) + 1)) {
      val next = p.lines[j]
      val h = line.box[3] - line.box[1]
      val gap = next.box[1] - line.box[3]
      if (next.role != Role.HEADING || j in done || NUMBER_START.containsMatchIn(next.text.trim()) || !(-0.5 * h <= gap && gap < 0.8 * h)) break
      text.append(" ").append(next.text)
      done.add(j)
      line = next
    }
    return text.toString()
  }

  private fun assetBlocks(a: Asset, lines: List<Line>): List<Block> {
    val caption = a.captionLines.joinToString(" ") { lines[it].text }
    if (a.label == "table" && a.cells.isNotEmpty()) return listOf(Block(Block.Kind.TABLE, rows = a.cells, spans = a.spans, caption = caption))
    if (a.label == "ornament") return listOf(Block(Block.Kind.ORNAMENT, src = "assets/${a.file}"))
    val figure = Block(Block.Kind.FIGURE, src = "assets/${a.file}", caption = caption)
    return if (a.text) listOf(figure) + figureText(a, lines).map { Block(Block.Kind.PARAGRAPH, it) } else listOf(figure)
  }

  /** The labels of a text picture: columns right to left, each top to bottom, one paragraph per box. */
  private fun figureText(a: Asset, lines: List<Line>): List<String> {
    val ids = lines.indices.filter { lines[it].role == Role.FIGURE_TEXT && it !in a.captionLines && containsCenter(a.box.d(), lines[it].box.d()) }
    val boxes = lines.map { it.box.d() }
    val hm = lineHeight(ids.map { boxes[it] })
    val out = mutableListOf<String>()
    for (col in Rules.columns(ids, boxes, hm)) {
      var prev: DoubleArray? = null
      for (i in col.sortedBy { boxes[it][1] }) {
        val b = boxes[i]
        val joined = prev != null && b[1] - prev[3] < 0.6 * hm && minOf(b[2], prev[2]) > maxOf(b[0], prev[0])
        if (joined) out[out.size - 1] = out.last() + " " + lines[i].text else out.add(lines[i].text)
        prev = b
      }
    }
    return out.filter { WORDY.containsMatchIn(it) }  // not a lone letter or mark from the drawing
  }
}

/** One table-of-contents entry: the chunk file and anchor, its text, its level (1..3). */
class TocEntry(val href: String, val text: String, val level: Int)

/** Table of contents from the headings, nested by chapter words or section numbers. */
object Toc {
  private val PERSIAN_LETTER = Regex("[ء-يپچژکگی]")
  private val BARE_NUMBER = Regex("[0-9۰-۹٠-٩]{1,3}[.\\-]?")
  private val SECTION_NUMBER = Regex("^\\s*((?:[0-9۰-۹٠-٩]{1,2}\\s*[-–.]\\s*){1,4})")
  private val CHAPTER_WORD = Regex("^\\s*(باب|فصل|بخش|دفتر|جلد|کتاب)\\s")
  private val NUMBER = Regex("[0-9۰-۹٠-٩]{1,2}")
  private val LATIN_NUMBER = Regex("[A-Za-z]?[0-9.,]+")
  private val LATIN_WORD = Regex("[A-Za-z]{3}")

  fun chunkFile(k: Int) = "p%04d.xhtml".format(k)

  /** Short headings only (a long 'heading' is usually a misread line); a list of pages when there are none. */
  fun of(headings: List<Heading>, nChunks: Int): List<TocEntry> {
    val repeats = headings.groupingBy { it.text.trim() }.eachCount()
    val keep = headings.filter { worthy(it.text.trim(), repeats) }
    if (keep.isEmpty()) return (0 until nChunks).map { TocEntry(chunkFile(it), (it + 1).toString(), 1) }
    val byChapter = keep.count { CHAPTER_WORD.containsMatchIn(it.text.trim()) } >= 2
    val out = mutableListOf<TocEntry>()
    var seenChapter = false
    for (h in keep) {
      val t = h.text.trim()
      val href = "${chunkFile(h.chunk)}#${h.anchor}"
      val minor = BARE_NUMBER.matches(t) || ((repeats[t] ?: 0) >= 2 && t.length < 12)
      val level: Int
      if (byChapter) {  // "Chapter ..." headings are level 1, the rest go under them
        val isChapter = CHAPTER_WORD.containsMatchIn(t)
        level = if (isChapter || !seenChapter) 1 else 2
        seenChapter = seenChapter || isChapter
      } else {
        val numbered = SECTION_NUMBER.find(t)
        level = when {
          minor -> if (seenChapter) 2 else 1
          numbered != null -> minOf(3, NUMBER.findAll(numbered.groupValues[1]).count())  // "1-2-3-" gives the depth
          else -> 1
        }
        seenChapter = seenChapter || !minor
      }
      out.add(TocEntry(href, t, level))
    }
    return out
  }

  private fun worthy(t: String, repeats: Map<String, Int>): Boolean {
    if (t.isEmpty() || t.length > 120) return false
    if ((repeats[t] ?: 0) >= 2 && t.length < 40 && (t.endsWith(":") || t.endsWith("："))) return false  // "Answer:" labels
    if (LATIN_NUMBER.matches(t)) return false
    return PERSIAN_LETTER.findAll(t).count() >= 2 || BARE_NUMBER.matches(t) || LATIN_WORD.containsMatchIn(t)
  }

  /** Nested <ol>; a level never goes more than one step deeper than the one before. */
  fun navHtml(entries: List<TocEntry>): String {
    val s = StringBuilder("<ol>")
    var depth = 1
    for ((k, e) in entries.withIndex()) {
      val level = maxOf(1, minOf(e.level, if (k > 0) depth + 1 else 1))
      while (depth < level) {
        s.setLength(s.length - "</li>".length)  // open a sub-list inside the previous item
        s.append("<ol>")
        depth += 1
      }
      while (depth > level) {
        s.append("</ol></li>")
        depth -= 1
      }
      s.append("<li><a href=\"${e.href}\">${Block.esc(e.text)}</a></li>")
    }
    while (depth > 1) {
      s.append("</ol></li>")
      depth -= 1
    }
    return s.append("</ol>").toString()
  }
}
