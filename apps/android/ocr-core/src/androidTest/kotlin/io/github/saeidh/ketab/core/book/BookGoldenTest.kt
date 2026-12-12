package io.github.saeidh.ketab.core.book

import ai.onnxruntime.OrtEnvironment
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.saeidh.ketab.core.KetabOcr
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Book mode against the Python reference (samples/expected/book, written by `uv run scripts/make_golden.py`): every
 * page of samples/book/test_book.pdf analysed on the device and compared line by line (found, text, role, reading
 * order), then the Markdown of the whole book.
 */
@RunWith(AndroidJUnit4::class)
class BookGoldenTest {
  private val assets = InstrumentationRegistry.getInstrumentation().context.assets
  private val target = InstrumentationRegistry.getInstrumentation().targetContext

  private fun bytes(path: String) = assets.open(path).use { it.readBytes() }

  /** An asset as a file (ONNX Runtime reads big models from a path). */
  private fun file(path: String): String {
    val f = File(target.cacheDir, path.replace("/", "_"))
    if (!f.exists()) f.outputStream().use { o -> assets.open(path).use { it.copyTo(o) } }
    return f.path
  }

  private fun expected(name: String) = JSONObject(String(bytes("expected/book/$name")))

  @Test
  fun bookMatchesPython() {
    val env = OrtEnvironment.getEnvironment()
    val models = BookModels(
      reader = KetabOcr(bytes("models/v10.onnx"), bytes("book/lines.onnx")),
      layout = LayoutDetector(env, file("book/layout.onnx")),
      couplets = CoupletModel(env, file("book/couplets.onnx")),
      english = EnglishReader(env, file("book/english.onnx")),
      tables = TableModel(env, file("book/tables.onnx")),
    )
    val pdf = File(target.cacheDir, "test_book.pdf").also { f -> f.outputStream().use { o -> assets.open("book/test_book.pdf").use { it.copyTo(o) } } }
    val dir = File(target.cacheDir, "book-golden").also { it.deleteRecursively() }
    val job = BookJob(dir, "test_book").also { it.readPageSizes(pdf) }
    val report = StringBuilder()
    var lines = 0
    var found = 0
    var sameText = 0
    var sameRole = 0
    var orderSteps = 0
    var sameSteps = 0
    var markdownSame = false
    PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
      val indices = (0 until renderer.pageCount).toList()
      for (index in indices) {
        val started = System.nanoTime()
        val page = job.analyze(models, renderer, index, "samples/book/test_book.pdf")
        val seconds = (System.nanoTime() - started) / 1e9
        val want = Page.fromJson(expected("${page.name}.json"))
        report.append("\n${page.name}: ${page.lines.size} lines (python ${want.lines.size}), %.1f s\n".format(seconds))
        // match each expected line to the found line it overlaps most
        val match = want.lines.map { w -> page.lines.indices.maxByOrNull { iou(w.box.d(), page.lines[it].box.d()) }?.takeIf { iou(w.box.d(), page.lines[it].box.d()) > 0.5 } }
        for ((k, w) in want.lines.withIndex()) {
          lines++
          val m = match[k]
          if (m == null) {
            report.append("  missing: ${w.role} '${w.text}'\n")
            continue
          }
          found++
          val got = page.lines[m]
          if (got.text == w.text) sameText++ else report.append("  text: '${w.text}' -> '${got.text}'\n")
          if (got.role == w.role) sameRole++ else report.append("  role: '${w.text}' ${w.role} -> ${got.role}\n")
        }
        val mapped = want.order.mapNotNull { match[it] }
        val position = page.order.withIndex().associate { (k, i) -> i to k }
        for ((a, b) in mapped.zipWithNext()) {
          orderSteps++
          if ((position[b] ?: -1) == (position[a] ?: -2) + 1) sameSteps++
        }
        if (page.pairs.size != want.pairs.size) report.append("  couplets: ${want.pairs.size} -> ${page.pairs.size}\n")
        if (page.assets.map { it.label } != want.assets.map { it.label }) {
          report.append("  assets: ${want.assets.map { it.label }} -> ${page.assets.map { it.label }}\n")
        }
      }
      val out = File(dir, "out")
      val written = job.write(indices, "گلستان", BookFormat.entries.toSet(), renderer, out)
      val markdown = written.getValue(BookFormat.MARKDOWN).readText()
      val want = String(bytes("expected/book/book.md"))
      val similarity = SequenceMatcher(want.take(4000), markdown.take(4000)).ratio()
      report.append("\nmarkdown similarity %.3f; files %s\n".format(similarity, written.values.map { "${it.name} ${it.length()}" }))
      markdownSame = markdown == want
      if (!markdownSame) report.append("---- markdown\n$markdown\n---- expected\n$want\n")
    }
    models.close()
    report.insert(0, "lines $found/$lines found, text $sameText, roles $sameRole, order steps $sameSteps/$orderSteps")
    report.toString().lines().forEach { Log.i("BookGolden", it) }
    // the same lines, text, roles and order as Python, and the same Markdown; a little room for the reader's text
    assertTrue(report.toString(), found == lines && sameRole == found && sameText >= 0.98 * found && sameSteps == orderSteps && markdownSame)
  }
}
