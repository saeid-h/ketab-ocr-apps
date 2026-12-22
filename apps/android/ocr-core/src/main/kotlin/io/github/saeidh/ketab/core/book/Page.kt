// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/page.py, roles.py and geometry.py (Apache-2.0,
// https://github.com/iw4p/ketab-ocr). Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor
import io.github.saeidh.ketab.core.Bidi
import kotlin.math.max
import kotlin.math.min

/** What a line is on the page. */
enum class Role(val value: String) {
  BODY("body"),
  HEADING("heading"),
  HEADER("header"),  // running header (book or chapter title repeated at the top of pages)
  PAGE_NUMBER("pagenum"),
  FOOTNOTE("footnote"),
  POETRY("poetry"),  // one half of a couplet
  CAPTION("caption"),
  TABLE("table"),  // text inside a table
  FIGURE_TEXT("figure_text"),  // text inside a picture or chart
  CODE("code"),  // program code, kept as printed
  OTHER("other");  // ornaments, watermarks: not part of the text

  override fun toString() = value

  companion object {
    fun of(value: String) = entries.first { it.value == value }

    /** Lines that never go into the running text. */
    val OUT_OF_FLOW = setOf(HEADER, PAGE_NUMBER, FIGURE_TEXT, OTHER, TABLE)
  }
}

/** A box `(x0, y0, x1, y1)` in page pixels, y downwards. */
typealias Box = DoubleArray

fun box(x0: Double, y0: Double, x1: Double, y1: Double): Box = doubleArrayOf(x0, y0, x1, y1)

class Line(
  val box: IntArray,
  text: String,  // logical (reading) order
  visual: String,  // left-to-right as printed, for the searchable PDF's text layer
  var role: Role = Role.BODY,
  var start: Boolean = false,  // starts a paragraph (or a heading, footnote, couplet)
  val reader: String = "ketab",  // "english" when the English reader's text was kept
  val confidence: Double? = null,  // how sure the reader was; null in pages saved before 0.3 (not in the reference)
  checked: Boolean = false,  // the user looked at the line, and corrected it or not
) {
  var text = text
    private set
  var visual = visual
    private set
  var checked = checked
    private set

  /** The user should look at this line: the reader was unsure, and it goes into the running text. */
  val unsure get() = !checked && text.isNotEmpty() && confidence != null && confidence < LOW_CONFIDENCE && role !in Role.OUT_OF_FLOW

  /** The user looked at the line: [correction] is its text, right as it was or corrected. */
  fun check(correction: String) {
    checked = true
    if (correction == text) return
    text = correction
    visual = if (reader == "english") correction else Bidi.visualLabel(correction)
  }

  companion object {
    /** Below this mean letter confidence a line is marked for checking, in every app. */
    const val LOW_CONFIDENCE = 0.85
  }
}

class Asset(
  val label: String,  // picture, table, formula, ornament
  val box: IntArray,
  val file: String,  // image file name inside the book's assets
  val score: Double,
  var cells: List<List<String>> = emptyList(),  // tables: rows of cells, right to left
  var spans: List<List<IntArray>> = emptyList(),  // tables: (rowspan, colspan) per cell (empty: all 1x1)
  val captionLines: MutableList<Int> = mutableListOf(),
  val text: Boolean = false,  // a picture made mostly of text lines: its lines are output too
)

/** Where a page came from (PDF pages only). */
class Source(
  val pdf: String,
  val index: Int,  // 0-based page index in the PDF
  val scale: Double,  // pixels per PDF point of the rendered image
  val hasText: Boolean,  // the PDF page already carries real text (no text layer needed)
  val scan: Boolean,  // the page is one big image
)

class Page(
  val name: String,
  val width: Int,
  val height: Int,
  val lines: List<Line>,
  val order: List<Int>,
  var pairs: List<Pair<Int, Int>>,  // couplets: (right half, left half)
  val assets: List<Asset>,
  val source: Source? = null,
  val entries: List<Pair<Int, Int>> = emptyList(),  // contents rows: (title, page number)
) {
  fun inOrder(): List<Line> = order.map { lines[it] }

  fun toJson(): JSONObject = JSONObject().apply {
    put("name", name)
    put("width", width)
    put("height", height)
    put("lines", JSONArray(lines.map { l ->
      JSONObject().put("box", ints(l.box)).put("text", l.text).put("visual", l.visual).put("role", l.role.value)
        .put("start", l.start).put("reader", l.reader)
        .apply { if (l.confidence != null) put("confidence", l.confidence) }.apply { if (l.checked) put("checked", true) }
    }))
    put("order", JSONArray(order))
    put("pairs", JSONArray(pairs.map { JSONArray(listOf(it.first, it.second)) }))
    put("assets", JSONArray(assets.map { a ->
      JSONObject().put("label", a.label).put("box", ints(a.box)).put("file", a.file).put("score", a.score)
        .put("cells", JSONArray(a.cells.map { JSONArray(it) }))
        .put("spans", JSONArray(a.spans.map { row -> JSONArray(row.map { ints(it) }) }))
        .put("caption_lines", JSONArray(a.captionLines)).put("text", a.text)
    }))
    put("source", source?.let {
      JSONObject().put("pdf", it.pdf).put("index", it.index).put("scale", it.scale).put("has_text", it.hasText)
        .put("scan", it.scan)
    } ?: JSONObject.NULL)
    put("entries", JSONArray(entries.map { JSONArray(listOf(it.first, it.second)) }))
  }

  companion object {
    private fun ints(a: IntArray) = JSONArray(a.toList())

    private fun intArray(a: JSONArray) = IntArray(a.length()) { a.getInt(it) }

    private fun pairs(a: JSONArray?) =
      if (a == null) emptyList() else List(a.length()) { a.getJSONArray(it).let { p -> p.getInt(0) to p.getInt(1) } }

    fun fromJson(d: JSONObject): Page {
      val lines = d.getJSONArray("lines")
      val assets = d.getJSONArray("assets")
      val source = d.optJSONObject("source")
      return Page(
        name = d.getString("name"),
        width = d.getInt("width"),
        height = d.getInt("height"),
        lines = List(lines.length()) { k ->
          val x = lines.getJSONObject(k)
          Line(
            intArray(x.getJSONArray("box")), x.getString("text"), x.getString("visual"), Role.of(x.getString("role")),
            x.getBoolean("start"), x.optString("reader", "ketab"),
            if (x.has("confidence")) x.getDouble("confidence") else null, x.optBoolean("checked"),
          )
        },
        order = intArray(d.getJSONArray("order")).toList(),
        pairs = pairs(d.getJSONArray("pairs")),
        assets = List(assets.length()) { k ->
          val a = assets.getJSONObject(k)
          val cells = a.getJSONArray("cells")
          val spans = a.getJSONArray("spans")
          Asset(
            a.getString("label"), intArray(a.getJSONArray("box")), a.getString("file"), a.getDouble("score"),
            List(cells.length()) { r -> cells.getJSONArray(r).let { row -> List(row.length()) { row.getString(it) } } },
            List(spans.length()) { r ->
              spans.getJSONArray(r).let { row -> List(row.length()) { intArray(row.getJSONArray(it)) } }
            },
            intArray(a.getJSONArray("caption_lines")).toMutableList(),
            a.getBoolean("text"),
          )
        },
        source = source?.let {
          Source(it.getString("pdf"), it.getInt("index"), it.getDouble("scale"), it.getBoolean("has_text"), it.getBoolean("scan"))
        },
        entries = pairs(d.optJSONArray("entries")),
      )
    }
  }
}

// ---------------------------------------------------------------- geometry (geometry.py) and numpy helpers

fun center(b: DoubleArray) = doubleArrayOf((b[0] + b[2]) / 2, (b[1] + b[3]) / 2)

fun containsCenter(outer: DoubleArray, inner: DoubleArray): Boolean {
  val cx = (inner[0] + inner[2]) / 2
  val cy = (inner[1] + inner[3]) / 2
  return outer[0] <= cx && cx <= outer[2] && outer[1] <= cy && cy <= outer[3]
}

fun area(b: DoubleArray): Double = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])

fun iou(a: DoubleArray, b: DoubleArray): Double {
  val w = max(0.0, min(a[2], b[2]) - max(a[0], b[0]))
  val h = max(0.0, min(a[3], b[3]) - max(a[1], b[1]))
  val inter = w * h
  val union = area(a) + area(b) - inter
  return if (union > 0) inter / union else 0.0
}

/** Typical text height: the median height of line-shaped boxes (at least 3x wider than tall), else of all boxes. */
fun lineHeight(boxes: List<DoubleArray>): Double {
  if (boxes.isEmpty()) return 0.0
  val long = boxes.filter { it[2] - it[0] > 3 * (it[3] - it[1]) }.map { it[3] - it[1] }
  return median(long.ifEmpty { boxes.map { it[3] - it[1] } })
}

fun IntArray.d(): DoubleArray = DoubleArray(4) { this[it].toDouble() }

/** numpy's median. */
fun median(values: List<Double>): Double = percentile(values, 50.0)

/** numpy's percentile (linear interpolation). */
fun percentile(values: List<Double>, q: Double): Double {
  require(values.isNotEmpty())
  val a = values.sorted()
  val index = q / 100.0 * (a.size - 1)
  val lo = floor(index).toInt()
  val hi = ceil(index).toInt()
  return a[lo] + (a[hi] - a[lo]) * (index - lo)
}

/** Python's round (half to even) to an int. */
fun pyRoundInt(v: Double): Int = Math.rint(v).toInt()

// Python's \w, \W, \d for str patterns, which Java's regex does not have by default (\w there is ASCII, or with
// UNICODE_CHARACTER_CLASS also counts marks and joiners such as ZWNJ)
internal const val W = "[\\p{L}\\p{N}_]"
internal const val NW = "[^\\p{L}\\p{N}_]"
internal const val D = "\\p{Nd}"
