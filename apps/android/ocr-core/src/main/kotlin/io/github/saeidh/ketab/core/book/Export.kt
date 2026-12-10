// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/export.py and epub.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin; plain text added. See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The book's text, ready to write: chunks of blocks (one per page), the table of contents, the title. */
class Book(val title: String, val chunks: List<List<Block>>, val toc: List<TocEntry>) {
  val blocks: List<Block> get() = chunks.flatten()

  /** Heading anchor -> level (1..3) as in the table of contents; headings left out of it are level 3. */
  val levels: Map<String, Int> get() = toc.filter { "#" in it.href }.associate { it.href.substringAfter("#") to it.level }

  companion object {
    /** Book-level fixes, then the text (pages must be in book order). */
    fun of(pages: List<Page>, title: String): Book {
      BookRules.fixBook(pages)
      val renderer = BookRenderer()
      val chunks = renderer.render(pages)
      return Book(title, chunks, Toc.of(renderer.headings, chunks.size))
    }
  }
}

/** One position of a table's full grid. */
class Slot(val text: String, val cell: Int, val top: Boolean, val left: Boolean, val rows: Int)

/** Rows of cells with spans -> the full grid, right to left (an empty slot where no cell reaches). */
fun grid(rows: List<List<String>>, spans: List<List<IntArray>>): List<List<Slot>> {
  val out = mutableMapOf<Pair<Int, Int>, Slot>()
  var n = 0
  for ((r, row) in rows.withIndex()) {
    var c = 0
    for ((k, text) in row.withIndex()) {
      while ((r to c) in out) c += 1
      val s = spans.getOrNull(r)?.getOrNull(k)
      val rowspan = s?.get(0) ?: 1
      val colspan = s?.get(1) ?: 1
      for (dr in 0 until rowspan) for (dc in 0 until colspan) out[(r + dr) to (c + dc)] = Slot(text, n, dr == 0, dc == 0, rowspan)
      n += 1
      c += colspan
    }
  }
  if (out.isEmpty()) return emptyList()
  val height = out.keys.maxOf { it.first } + 1
  val width = out.keys.maxOf { it.second } + 1
  var blank = n
  return List(height) { r -> List(width) { c -> out[r to c] ?: Slot("", blank++, true, true, 1) } }
}

// ---------------------------------------------------------------- Markdown and plain text

object Markdown {
  private val SPECIAL = Regex("([\\\\`*_\\[\\]<>|])")
  private val BLOCK_START = Regex("^(\\s*)([#>+\\-=]|[0-9]+[.)])")  // Markdown counts ASCII digits only

  private fun words(text: String) = text.split(Regex("[\\s\\u00a0\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000]+")).filter { it.isNotEmpty() }.joinToString(" ")

  fun md(text: String): String {
    val t = SPECIAL.replace(words(text)) { "\\" + it.groupValues[1] }
    return BLOCK_START.replace(t) { it.groupValues[1] + "\\" + it.groupValues[2] }
  }

  fun of(book: Book): String {
    val levels = book.levels
    val out = mutableListOf<String>()
    if (book.title.isNotEmpty()) out.add("# ${md(book.title)}")
    for (b in book.blocks) {
      when (b.kind) {
        Block.Kind.HEADING -> out.add("#".repeat(1 + (levels[b.anchor] ?: 3)) + " " + md(b.text))
        Block.Kind.PARAGRAPH -> out.add(md(b.text))
        Block.Kind.COUPLET -> out.add(b.parts.joinToString("  \n") { md(it) })  // one hemistich per line
        Block.Kind.NOTE -> out.add("> " + md(b.text))
        Block.Kind.CODE -> {
          val fence = if ("```" in b.text) "````" else "```"
          out.add("$fence\n${b.text}\n$fence")
        }
        Block.Kind.TABLE -> if (b.rows.isNotEmpty()) {  // no merged cells in Markdown: a merged cell's text once
          val rows = grid(b.rows, b.spans).map { r -> r.map { if (it.top && it.left) md(it.text) else "" } }
          val width = rows.maxOf { it.size }
          val table = listOf("| " + rows[0].joinToString(" | ") + " |", "|" + " --- |".repeat(width)) +
            rows.drop(1).map { "| " + it.joinToString(" | ") + " |" }
          if (b.caption.isNotEmpty()) out.add(md(b.caption))
          out.add(table.joinToString("\n"))
        }
        Block.Kind.FIGURE -> out.add("![${md(b.caption)}](${b.src})" + if (b.caption.isNotEmpty()) "\n\n${md(b.caption)}" else "")
        Block.Kind.ORNAMENT -> out.add("* * *")
      }
    }
    return out.filter { it.isNotBlank() }.joinToString("\n\n") + "\n"
  }

  /** Plain text: paragraphs and headings separated by blank lines, a couplet's halves on two lines, table rows with
   *  their cells separated by tabs; pictures are left out (their captions stay). */
  fun text(book: Book): String {
    val out = mutableListOf<String>()
    if (book.title.isNotEmpty()) out.add(book.title)
    for (b in book.blocks) {
      when (b.kind) {
        Block.Kind.HEADING, Block.Kind.PARAGRAPH, Block.Kind.NOTE, Block.Kind.CODE -> out.add(b.text)
        Block.Kind.COUPLET -> out.add(b.parts.joinToString("\n"))
        Block.Kind.TABLE -> out.add((listOf(b.caption).filter { it.isNotEmpty() } + b.rows.map { it.joinToString("\t") }).joinToString("\n"))
        Block.Kind.FIGURE -> if (b.caption.isNotEmpty()) out.add(b.caption)
        Block.Kind.ORNAMENT -> Unit
      }
    }
    return out.filter { it.isNotBlank() }.joinToString("\n\n") + "\n"
  }
}

// ---------------------------------------------------------------- zip helpers

private class Zip(output: OutputStream) : AutoCloseable {
  private val zip = ZipOutputStream(output)

  fun put(name: String, data: ByteArray, stored: Boolean = false) {
    val entry = ZipEntry(name)
    if (stored) {
      entry.method = ZipEntry.STORED
      entry.size = data.size.toLong()
      entry.compressedSize = data.size.toLong()
      entry.crc = CRC32().also { it.update(data) }.value
    }
    zip.putNextEntry(entry)
    zip.write(data)
    zip.closeEntry()
  }

  fun put(name: String, text: String, stored: Boolean = false) = put(name, text.toByteArray(), stored)

  override fun close() = zip.close()
}

private fun utcNow(): String =
  SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

// ---------------------------------------------------------------- EPUB

/** EPUB 3: one XHTML file per page chunk, a nested table of contents, right-to-left page progression. */
object Epub {
  private const val XHTML = "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"fa\" dir=\"rtl\">" +
    "<head><title>%s</title><link rel=\"stylesheet\" href=\"style.css\"/></head><body>%s</body></html>"

  /** [assets]: image file name -> PNG bytes (referenced as assets/<name> in the chunks). */
  fun write(output: OutputStream, book: Book, assets: Map<String, ByteArray>) {
    val items = StringBuilder()
    val spine = StringBuilder()
    Zip(output).use { z ->
      z.put("mimetype", "application/epub+zip", stored = true)  // must be first, uncompressed
      z.put(
        "META-INF/container.xml",
        "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>" +
          "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>",
      )
      for ((k, chunk) in book.chunks.withIndex()) {
        val file = Toc.chunkFile(k)
        z.put("OEBPS/$file", XHTML.format(k + 1, chunk.joinToString("\n") { it.html() }))
        items.append("<item id=\"p$k\" href=\"$file\" media-type=\"application/xhtml+xml\"/>")
        spine.append("<itemref idref=\"p$k\"/>")
      }
      for ((k, entry) in assets.entries.sortedBy { it.key }.withIndex()) {
        z.put("OEBPS/assets/${entry.key}", entry.value)
        items.append("<item id=\"a$k\" href=\"assets/${Block.esc(entry.key)}\" media-type=\"image/png\"/>")
      }
      z.put("OEBPS/style.css", BookRenderer.CSS)
      z.put(
        "OEBPS/nav.xhtml",
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">" +
          "<head><title>${Block.esc(book.title)}</title></head><body><nav epub:type=\"toc\">${Toc.navHtml(book.toc)}</nav></body></html>",
      )
      z.put(
        "OEBPS/content.opf",
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">" +
          "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:uuid:${UUID.randomUUID()}</dc:identifier>" +
          "<dc:title>${Block.esc(book.title)}</dc:title><dc:language>fa</dc:language>" +
          "<meta property=\"dcterms:modified\">${utcNow()}</meta></metadata>" +
          "<manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>" +
          "<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>$items</manifest>" +
          "<spine page-progression-direction=\"rtl\">$spine</spine></package>",
      )
    }
  }
}

// ---------------------------------------------------------------- Word

/** The book as a Word document: plain WordprocessingML, right-to-left paragraphs and tables, Latin runs left to
 *  right, headings that nest like the table of contents, couplets as a two-column table without borders. */
object Docx {
  private const val W_NS = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
    "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
    "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
    "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
    "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\""
  private const val FONT = "Times New Roman"  // has Persian letters on Windows and macOS
  private val LATIN = Regex("[A-Za-z](?:[A-Za-z0-9 .,:;'\"()\\-/&%+=?!]*[A-Za-z0-9)%.])?")
  private val BAD_XML = Regex("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f\\ufffe\\uffff]")
  private const val EMU_PER_PIXEL = 914400.0 / 200  // crops are rendered at about 200 dpi
  private const val TEXT_WIDTH_EMU = (6.2 * 914400).toInt()  // A4 with 1-inch margins

  private fun x(text: String) = BAD_XML.replace(text, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

  /** Runs of the text: Latin stretches left to right, the rest right to left. */
  private fun runs(text: String, rtl: Boolean = true): String {
    fun run(t: String, rightToLeft: Boolean): String {
      val rpr = if (rightToLeft) "<w:rtl/>" else ""
      return "<w:r>${if (rpr.isNotEmpty()) "<w:rPr>$rpr</w:rPr>" else ""}<w:t xml:space=\"preserve\">${x(t)}</w:t></w:r>"
    }
    if (!rtl) return run(text, false)
    val out = StringBuilder()
    var pos = 0
    for (m in LATIN.findAll(text)) {
      if (m.range.first > pos) out.append(run(text.substring(pos, m.range.first), true))
      out.append(run(m.value, false))
      pos = m.range.last + 1
    }
    if (pos < text.length) out.append(run(text.substring(pos), true))
    return out.toString()
  }

  private fun para(text: String, style: String? = null, rtl: Boolean = true, extra: String = ""): String {
    val ppr = (if (style != null) "<w:pStyle w:val=\"$style\"/>" else "") + extra
    return "<w:p>${if (ppr.isNotEmpty()) "<w:pPr>$ppr</w:pPr>" else ""}${runs(text, rtl)}</w:p>"
  }

  private fun cell(content: String, width: Int, merge: String = "") =
    "<w:tc><w:tcPr><w:tcW w:w=\"$width\" w:type=\"dxa\"/>$merge</w:tcPr>$content</w:tc>"

  private fun table(rows: List<List<String>>, borders: Boolean, cellStyle: String?, spans: List<List<IntArray>> = emptyList()): String {
    val full = grid(rows, spans)
    val width = full.maxOf { it.size }
    val total = 9000  // twentieths of a point: the A4 text width
    val col = total / width
    val tblBorders = if (borders) {
      listOf("top", "left", "bottom", "right", "insideH", "insideV")
        .joinToString("") { "<w:$it w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"888888\"/>" }
    } else ""
    val out = StringBuilder(
      "<w:tbl><w:tblPr><w:bidiVisual/><w:tblW w:w=\"$total\" w:type=\"dxa\"/><w:jc w:val=\"center\"/>" +
        "<w:tblBorders>$tblBorders</w:tblBorders><w:tblLayout w:type=\"fixed\"/></w:tblPr>" +
        "<w:tblGrid>${"<w:gridCol w:w=\"$col\"/>".repeat(width)}</w:tblGrid>",
    )
    for (r in full) {
      out.append("<w:tr>")
      var c = 0
      while (c < r.size) {
        val slot = r[c]
        var n = 1
        while (c + n < r.size && r[c + n].cell == slot.cell) n += 1
        val merge = (if (n > 1) "<w:gridSpan w:val=\"$n\"/>" else "") +
          if (slot.rows == 1) "" else if (slot.top) "<w:vMerge w:val=\"restart\"/>" else "<w:vMerge/>"
        out.append(cell(para(if (slot.top) slot.text else "", cellStyle), col * n, merge))
        c += n
      }
      out.append("</w:tr>")
    }
    return out.append("</w:tbl>").toString()
  }

  private fun picture(rel: String, k: Int, size: IntArray, maxHeight: Double, alt: String): String {
    var cx = size[0] * EMU_PER_PIXEL
    var cy = size[1] * EMU_PER_PIXEL
    val shrink = minOf(1.0, TEXT_WIDTH_EMU / cx, maxHeight * 914400 / cy)
    cx *= shrink
    cy *= shrink
    val w = cx.toInt()
    val h = cy.toInt()
    return "<w:p><w:pPr><w:pStyle w:val=\"Figure\"/></w:pPr><w:r><w:drawing>" +
      "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"$w\" cy=\"$h\"/>" +
      "<wp:docPr id=\"$k\" name=\"Picture $k\" descr=\"${x(alt)}\"/>" +
      "<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>" +
      "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>" +
      "<pic:nvPicPr><pic:cNvPr id=\"$k\" name=\"Picture $k\"/><pic:cNvPicPr/></pic:nvPicPr>" +
      "<pic:blipFill><a:blip r:embed=\"$rel\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
      "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm>" +
      "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>" +
      "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"
  }

  private fun style(sid: String, name: String, ppr: String = "", rpr: String = "", based: String = "Normal", extra: String = ""): String {
    val base = if (based.isNotEmpty()) "<w:basedOn w:val=\"$based\"/>" else ""
    return "<w:style w:type=\"paragraph\" w:styleId=\"$sid\"><w:name w:val=\"$name\"/>$base$extra<w:qFormat/>" +
      "<w:pPr>$ppr</w:pPr><w:rPr>$rpr</w:rPr></w:style>"
  }

  private fun headingStyle(level: Int, size: Int) = style(
    "Heading$level", "heading $level",
    "<w:keepNext/><w:spacing w:before=\"360\" w:after=\"120\"/><w:outlineLvl w:val=\"${level - 1}\"/>",
    "<w:b/><w:bCs/><w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/>",
    extra = "<w:next w:val=\"Normal\"/>",
  )

  private val STYLES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles $W_NS>" +
    "<w:docDefaults><w:rPrDefault><w:rPr>" +
    "<w:rFonts w:ascii=\"$FONT\" w:hAnsi=\"$FONT\" w:cs=\"$FONT\" w:eastAsia=\"$FONT\"/>" +
    "<w:sz w:val=\"24\"/><w:szCs w:val=\"28\"/><w:lang w:val=\"en-US\" w:bidi=\"fa-IR\"/>" +
    "</w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>" +
    "<w:bidi/><w:spacing w:after=\"120\" w:line=\"360\" w:lineRule=\"auto\"/><w:jc w:val=\"both\"/>" +
    "</w:pPr></w:pPrDefault></w:docDefaults>" +
    style("Normal", "Normal", based = "").replaceFirst("<w:style w:type=\"paragraph\"", "<w:style w:type=\"paragraph\" w:default=\"1\"") +
    style("Title", "Title", "<w:spacing w:after=\"480\"/><w:jc w:val=\"center\"/>", "<w:b/><w:bCs/><w:szCs w:val=\"48\"/>") +
    headingStyle(1, 40) + headingStyle(2, 34) + headingStyle(3, 30) +
    style("Verse", "Verse", "<w:spacing w:after=\"0\"/><w:jc w:val=\"center\"/>") +
    style(
      "Note", "Footnote", "<w:pBdr><w:top w:val=\"single\" w:sz=\"4\" w:space=\"4\" w:color=\"999999\"/></w:pBdr>",
      "<w:sz w:val=\"20\"/><w:szCs w:val=\"22\"/>",
    ) +
    style(
      "Code", "Code",
      "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F4F4F4\"/><w:bidi w:val=\"0\"/>" +
        "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/><w:jc w:val=\"left\"/>",
      "<w:rFonts w:ascii=\"Courier New\" w:hAnsi=\"Courier New\" w:cs=\"Courier New\"/><w:sz w:val=\"20\"/>",
    ) +
    style("TableText", "Table text", "<w:spacing w:after=\"0\"/><w:jc w:val=\"center\"/>") +
    style("Figure", "Figure", "<w:keepNext/><w:jc w:val=\"center\"/>") +
    style("Caption", "caption", "<w:jc w:val=\"center\"/>", "<w:i/><w:iCs/><w:sz w:val=\"20\"/><w:szCs w:val=\"22\"/>") +
    "</w:styles>"

  /** Width and height of a PNG, from its header. */
  private fun pngSize(data: ByteArray): IntArray {
    fun int(at: Int) = ((data[at].toInt() and 0xff) shl 24) or ((data[at + 1].toInt() and 0xff) shl 16) or
      ((data[at + 2].toInt() and 0xff) shl 8) or (data[at + 3].toInt() and 0xff)
    return intArrayOf(int(16), int(20))
  }

  /** [image]: the PNG bytes of an asset by its src (assets/<file>), or null when it is missing. */
  fun write(output: OutputStream, book: Book, image: (String) -> ByteArray?) {
    val levels = book.levels
    val body = mutableListOf<String>()
    if (book.title.isNotEmpty()) body.add(para(book.title, "Title"))
    val media = linkedMapOf<String, Pair<String, ByteArray>>()  // src -> (relationship id, PNG bytes)
    val verses = mutableListOf<List<String>>()
    fun closeVerses() {
      if (verses.isNotEmpty()) {
        body.add(table(verses.toList(), borders = false, cellStyle = "Verse"))
        body.add(para("", extra = "<w:spacing w:after=\"0\"/>"))  // Word needs a paragraph between tables
        verses.clear()
      }
    }
    fun rel(src: String): String? {
      if (src !in media) media[src] = "rIdImg${media.size + 1}" to (image(src) ?: return null)
      return media.getValue(src).first
    }
    for (b in book.blocks) {
      if (b.kind != Block.Kind.COUPLET) closeVerses()
      when (b.kind) {
        Block.Kind.HEADING -> body.add(para(b.text, "Heading${levels[b.anchor] ?: 3}"))
        Block.Kind.PARAGRAPH -> body.add(para(b.text))
        Block.Kind.COUPLET -> verses.add(b.parts)
        Block.Kind.NOTE -> body.add(para(b.text, "Note"))
        Block.Kind.CODE -> b.text.split("\n").forEach { body.add(para(it, "Code", rtl = false)) }
        Block.Kind.TABLE -> if (b.rows.isNotEmpty()) {
          if (b.caption.isNotEmpty()) body.add(para(b.caption, "Caption"))
          body.add(table(b.rows, borders = true, cellStyle = "TableText", spans = b.spans))
          body.add(para("", extra = "<w:spacing w:after=\"0\"/>"))
        }
        Block.Kind.FIGURE, Block.Kind.ORNAMENT -> {
          val id = rel(b.src) ?: continue
          val maxHeight = if (b.kind == Block.Kind.FIGURE) 8.0 else 0.5
          body.add(picture(id, body.size + 1, pngSize(media.getValue(b.src).second), maxHeight, b.caption))
          if (b.caption.isNotEmpty()) body.add(para(b.caption, "Caption"))
        }
      }
    }
    closeVerses()
    val section = "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
      "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>" +
      "<w:bidi/></w:sectPr>"
    val document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document $W_NS><w:body>" +
      body.joinToString("") + section + "</w:body></w:document>"
    val rels = media.values.withIndex().joinToString("") { (k, v) ->
      "<Relationship Id=\"${v.first}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image${k + 1}.png\"/>"
    }
    Zip(output).use { z ->
      z.put(
        "[Content_Types].xml",
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
          "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
          "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
          "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/>" +
          "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
          "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
          "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/></Types>",
      )
      z.put(
        "_rels/.rels",
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
          "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
          "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
          "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/></Relationships>",
      )
      z.put(
        "docProps/core.xml",
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
          "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
          "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" " +
          "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">" +
          "<dc:title>${x(book.title)}</dc:title><dc:language>fa-IR</dc:language><dc:creator>Ketab OCR</dc:creator>" +
          "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">${utcNow()}</dcterms:modified></cp:coreProperties>",
      )
      z.put(
        "word/_rels/document.xml.rels",
        "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
          "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
          "<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>$rels</Relationships>",
      )
      z.put("word/document.xml", document)
      z.put("word/styles.xml", STYLES)
      for ((k, v) in media.values.withIndex()) z.put("word/media/image${k + 1}.png", v.second, stored = true)
    }
  }

  fun bytes(book: Book, image: (String) -> ByteArray?): ByteArray = ByteArrayOutputStream().also { write(it, book, image) }.toByteArray()
}
