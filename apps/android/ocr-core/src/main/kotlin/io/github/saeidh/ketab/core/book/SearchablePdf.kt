// SPDX-License-Identifier: Apache-2.0
// The text layer follows iw4p/ketab-ocr src/ketab_ocr/book/searchable_pdf.py (Apache-2.0,
// https://github.com/iw4p/ketab-ocr): the same glyphless font, runs and placement. Modified: ported from Python to
// Kotlin with a small PDF writer of our own in place of pikepdf (every page is its rendered image plus the text layer).
// See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * Searchable PDF: each page's image with an invisible text layer in reading order. What you copy or search is our
 * reading, drawn over the printed line: one run per line in visual (left-to-right) order, in a glyphless font (every
 * character has an empty glyph and a ToUnicode entry to itself) in render mode 3 (invisible), stretched to the line.
 *
 * Pages are written as they come ([addPage]); [close] writes the page tree and the cross-reference table.
 */
class SearchablePdf(output: OutputStream) : AutoCloseable {
  private val out = Counting(output)
  private val offsets = mutableMapOf<Int, Long>()
  private var next = 9  // 1 catalog, 2 page tree, 3-8 the font
  private val kids = mutableListOf<Int>()

  companion object {
    private const val FONT_KEY = "FGL"

    /** fontTools' build of the glyphless TrueType font, as in searchable_pdf._glyphless_ttf. */
    private const val GLYPHLESS_TTF =
      "AAEAAAAKAIAAAwAgT1MvMkD2QTgAAAEoAAAAYGNtYXAADABGAAABkAAAACxnbHlmAAAAAAAAAcQAAAABaGVhZC2XOOIAAACsAAAANmhoZWEDIgEuAAAA5AAAACRobXR4AfQAAAAAAYgAAAAGbG9jYQAAAAAAAAG8AAAABm1heHAAAwACAAABCAAAACBuYW1lqWij/wAAAcgAAABmcG9zdABOAAAAAAIwAAAAJgABAAAAAQAAasZeHl8PPPUAAwPoAAAAAOdAfAEAAAAA50B8AQAAAAAAAAAAAAAAAwACAAAAAAAAAAEAAAMg/zgAAAH0AAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAEAAAACAAAAAAAAAAAAAgAAAAAAAAAAAAAAAAAAAAAAAwH0AZAABQAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAPz8/PwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAAB9AAAAAAAAAAAAAIAAAADAAAAFAADAAEAAAAUAAQAGAAAAAIAAgAAAAD//wAA//8AAQAAAAAAAAAAAAAAAAAAAAAABAA2AAEAAAAAAAEACQAAAAEAAAAAAAIABwAJAAMAAQQJAAEAEgAQAAMAAQQJAAIADgAiR2x5cGhMZXNzUmVndWxhcgBHAGwAeQBwAGgATABlAHMAcwBSAGUAZwB1AGwAYQByAAAAAgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACAAAASgAA"

    private fun f(v: Double) = String.format(Locale.US, "%.2f", v)

    /** Identity ToUnicode CMap: every 2-byte code maps to the same code point (bfrange blocks of at most 100). */
    private fun toUnicode(): String {
      val ranges = listOf(0 until 100, 100 until 200, 200 until 256).joinToString("") { b ->
        "${b.count()} beginbfrange\n" + b.joinToString("\n") { h -> "<%02X00> <%02XFF> <%02X00>".format(h, h, h) } + "\nendbfrange\n"
      }
      return "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n" +
        "/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n" +
        "/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n" +
        "1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n" + ranges +
        "endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n"
    }

    private fun deflate(data: ByteArray): ByteArray =
      ByteArrayOutputStream().also { b -> DeflaterOutputStream(b, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(data) } }.toByteArray()

    /** (box in PDF points from the top, visual text) for every line, reading order first. */
    fun runs(page: Page, scale: Double): List<Pair<DoubleArray, String>> {
      val inOrder = page.order.toSet()
      val order = page.order + page.lines.indices.filter { it !in inOrder }
      val heights = page.lines.map { (it.box[3] - it.box[1]).toDouble() }.sorted().ifEmpty { listOf(10.0) }
      val band = 0.5 * heights[heights.size / 2]
      return order.map { page.lines[it] }.filter { it.visual.isNotEmpty() }.map { line ->
        // a band of one height round the line's middle: every run gets the page's typical size
        val middle = (line.box[1] + line.box[3]) / 2.0
        val box = doubleArrayOf(line.box[0] / scale, (middle - band / 2) / scale, line.box[2] / scale, (middle + band / 2) / scale)
        // an ASCII hyphen at the right end makes pdfium join the line to the one before
        val text = if (line.visual.endsWith("-")) line.visual.dropLast(1) + "‐" else line.visual
        box to text
      }
    }

    /** One invisible run filling the box (PDF points, y from the top) with [text]. */
    private fun run(box: DoubleArray, text: String, top: Double): String {
      val (x0, y0, x1, y1) = box.toList()
      val size = maxOf(1.0, (y1 - y0) * 0.85)
      val stretch = 100.0 * maxOf(1.0, x1 - x0) / (text.length * 0.5 * size)
      val baseline = top - y1 + 0.15 * (y1 - y0)
      val hex = text.toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) }
      return "BT 3 Tr /$FONT_KEY ${f(size)} Tf ${f(stretch)} Tz 1 0 0 1 ${f(x0)} ${f(baseline)} Tm <$hex> Tj ET\n"
    }
  }

  private class Counting(private val out: OutputStream) : OutputStream() {
    var count = 0L
    override fun write(b: Int) {
      out.write(b)
      count++
    }
    override fun write(b: ByteArray, off: Int, len: Int) {
      out.write(b, off, len)
      count += len
    }
    override fun flush() = out.flush()
    override fun close() = out.close()
  }

  init {
    out.write("%PDF-1.7\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
    obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
    obj(3, "<< /Type /Font /Subtype /Type0 /BaseFont /GlyphLess /Encoding /Identity-H /DescendantFonts [4 0 R] /ToUnicode 7 0 R >>")
    obj(
      4,
      "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /GlyphLess " +
        "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /FontDescriptor 5 0 R /DW 500 /CIDToGIDMap 6 0 R >>",
    )
    obj(
      5,
      "<< /Type /FontDescriptor /FontName /GlyphLess /Flags 5 /FontBBox [0 -200 500 800] /ItalicAngle 0 /Ascent 800 " +
        "/Descent -200 /CapHeight 800 /StemV 80 /FontFile2 8 0 R >>",
    )
    stream(6, ByteArray(2 * 65536) { if (it % 2 == 1) 1 else 0 }, compress = true)
    stream(7, toUnicode().toByteArray(Charsets.ISO_8859_1), compress = true)
    val ttf = Base64.decode(GLYPHLESS_TTF, Base64.DEFAULT)
    stream(8, ttf, extra = "/Length1 ${ttf.size}")
  }

  private fun obj(n: Int, body: String) {
    offsets[n] = out.count
    out.write("$n 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
  }

  private fun stream(n: Int, data: ByteArray, compress: Boolean = false, extra: String = "") {
    val bytes = if (compress) deflate(data) else data
    offsets[n] = out.count
    val filter = if (compress) " /Filter /FlateDecode" else ""
    out.write("$n 0 obj\n<< /Length ${bytes.size}$filter${if (extra.isNotEmpty()) " $extra" else ""} >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
    out.write(bytes)
    out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
  }

  /** One page: its JPEG image ([width] x [height] pixels, [gray] or RGB) at [scale] pixels per point, and the text. */
  fun addPage(jpeg: ByteArray, width: Int, height: Int, gray: Boolean, scale: Double, page: Page) {
    val w = width / scale
    val h = height / scale
    val image = next++
    val content = next++
    val pageObj = next++
    offsets[image] = out.count
    out.write(
      ("$image 0 obj\n<< /Type /XObject /Subtype /Image /Width $width /Height $height " +
        "/ColorSpace /${if (gray) "DeviceGray" else "DeviceRGB"} /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n")
        .toByteArray(Charsets.ISO_8859_1),
    )
    out.write(jpeg)
    out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
    val text = StringBuilder("q ${f(w)} 0 0 ${f(h)} 0 0 cm /Im0 Do Q\n")
    for ((box, t) in runs(page, scale)) text.append(run(box, t, h))
    stream(content, text.toString().toByteArray(Charsets.ISO_8859_1), compress = true)
    obj(
      pageObj,
      "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${f(w)} ${f(h)}] " +
        "/Resources << /XObject << /Im0 $image 0 R >> /Font << /$FONT_KEY 3 0 R >> >> /Contents $content 0 R >>",
    )
    kids.add(pageObj)
  }

  val pages: Int get() = kids.size

  override fun close() {
    obj(2, "<< /Type /Pages /Kids [${kids.joinToString(" ") { "$it 0 R" }}] /Count ${kids.size} >>")
    val xref = out.count
    val size = next
    val table = StringBuilder("xref\n0 $size\n0000000000 65535 f \n")
    for (n in 1 until size) table.append("%010d 00000 n \n".format(offsets.getValue(n)))
    table.append("trailer\n<< /Size $size /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    out.write(table.toString().toByteArray(Charsets.ISO_8859_1))
    out.close()
  }
}
