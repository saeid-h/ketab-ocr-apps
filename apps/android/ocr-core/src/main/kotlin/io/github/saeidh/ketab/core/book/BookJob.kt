// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/convert.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin; pages are saved one by one so a conversion can stop and go on later.
// See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import io.github.saeidh.ketab.core.Preprocess
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** The outputs book mode can write. */
enum class BookFormat(val file: String, val mime: String) {
  DOCX("book.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
  EPUB("book.epub", "application/epub+zip"),
  PDF("searchable.pdf", "application/pdf"),
  MARKDOWN("book.md", "text/markdown"),
  TEXT("book.txt", "text/plain"),
}

/**
 * One book conversion in a folder: `pages/<name>.json` for every analysed page and `assets/<file>.png` for its
 * pictures. A page already in `pages/` is not analysed again, so a stopped conversion goes on where it stopped.
 */
class BookJob(val dir: File, private val stem: String = "book") {
  private var boxes: List<DoubleArray>? = null

  /** The exact page sizes of [pdf] (see [PdfPages.pageBoxes]); read once. */
  fun readPageSizes(pdf: File) {
    boxes = runCatching { PdfPages.pageBoxes(pdf) }.getOrDefault(emptyList())
  }

  private fun render(renderer: PdfRenderer, index: Int) = renderer.openPage(index).use { page ->
    PdfPages.render(page, PdfPages.pageSize(page.width, page.height, boxes ?: emptyList()))
  }

  /** Page [index] as it was read: the lines' boxes are pixels of this picture. */
  fun image(renderer: PdfRenderer, index: Int): Bitmap = render(renderer, index).first

  private val pagesDir = File(dir, "pages")
  private val assetsDir = File(dir, "assets")

  /** The page's name: `<stem>_p0003` for PDF page 3 (1-based). */
  fun name(index: Int) = "%s_p%04d".format(stem, index + 1)

  private fun file(index: Int) = File(pagesDir, "${name(index)}.json")

  fun isDone(index: Int) = file(index).exists()

  /** Renders PDF page [index] (0-based), analyses it and saves it with its pictures. */
  fun analyze(models: BookModels, renderer: PdfRenderer, index: Int, pdf: String): Page {
    val (bitmap, scale) = render(renderer, index)
    try {
      val gray = Preprocess.toGray(bitmap)
      val result = Analyze.analyzePage(models, name(index), gray, Source(pdf, index, scale, hasText = false, scan = true))
      gray.release()
      assetsDir.mkdirs()
      for ((file, b) in result.crops) {
        val crop = Bitmap.createBitmap(bitmap, b[0], b[1], b[2] - b[0], b[3] - b[1])
        File(assetsDir, file).outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        crop.recycle()
      }
      save(index, result.page)
      return result.page
    } finally {
      bitmap.recycle()
    }
  }

  private fun save(index: Int, page: Page) {
    pagesDir.mkdirs()
    val tmp = File(pagesDir, "${name(index)}.part")
    tmp.writeText(page.toJson().toString())
    tmp.renameTo(file(index))  // only a whole page counts as done
  }

  /** The lines of analysed page [index] the user should look at (indices into its lines), in reading order. */
  fun unsure(index: Int): List<Int> = load(index).let { page -> page.order.filter { page.lines[it].unsure } }

  /** The user looked at line [line] of page [index]: its text, corrected or not, goes into every file written from now. */
  fun check(index: Int, line: Int, text: String) {
    val page = load(index)
    page.lines[line].check(text)
    save(index, page)
  }

  fun load(index: Int): Page = Page.fromJson(JSONObject(file(index).readText()))

  private fun asset(src: String): ByteArray? = File(dir, src).takeIf { it.isFile }?.readBytes()

  /**
   * The book from the analysed [pages] (0-based, in order) into [out]: one file per format. The searchable PDF
   * draws each page again from [renderer].
   */
  fun write(indices: List<Int>, title: String, formats: Set<BookFormat>, renderer: PdfRenderer, out: File, onPdfPage: (Int) -> Unit = {}): Map<BookFormat, File> {
    val pages = indices.map { load(it) }
    out.mkdirs()
    val written = linkedMapOf<BookFormat, File>()
    if (BookFormat.PDF in formats) {
      // before the book-level fixes: the text layer needs only lines, order and boxes
      val file = File(out, BookFormat.PDF.file)
      SearchablePdf(file.outputStream().buffered()).use { pdf ->
        for ((k, page) in pages.withIndex()) {
          val (bitmap, scale) = render(renderer, page.source!!.index)
          val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
          pdf.addPage(jpeg, bitmap.width, bitmap.height, gray = false, scale = scale, page = page)
          bitmap.recycle()
          onPdfPage(k)
        }
      }
      written[BookFormat.PDF] = file
    }
    val book = Book.of(pages, title)
    for (format in formats) {
      val file = File(out, format.file)
      when (format) {
        BookFormat.PDF -> continue
        BookFormat.DOCX -> file.outputStream().buffered().use { Docx.write(it, book, ::asset) }
        BookFormat.EPUB -> {
          val used = pages.flatMap { p -> p.assets.map { it.file } }.toSortedSet()
          val assets = used.mapNotNull { name -> asset("assets/$name")?.let { name to it } }.toMap()
          file.outputStream().buffered().use { Epub.write(it, book, assets) }
        }
        BookFormat.MARKDOWN -> file.writeText(Markdown.of(book))
        BookFormat.TEXT -> file.writeText(Markdown.text(book))
      }
      written[format] = file
    }
    return written
  }
}
