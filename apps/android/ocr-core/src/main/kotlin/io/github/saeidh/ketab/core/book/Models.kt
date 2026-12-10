// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/layout_detector.py, couplets.py, english.py and tables.py
// (Apache-2.0, https://github.com/iw4p/ketab-ocr). The resize in [PilResize] follows Pillow's resampling
// (MIT-CMU licence). Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONArray
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** A page region found by the layout detector. Compared by identity, like the Python objects. */
class Region(val label: String, val box: Box, val score: Double)

/** [model]: the .onnx file (the layout model is too big to load into the Java heap). */
internal fun session(env: OrtEnvironment, model: String, threads: Int): OrtSession =
  env.createSession(model, OrtSession.SessionOptions().apply {
    setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
    if (threads > 0) setIntraOpNumThreads(threads)
    lowMemory()
  })

/**
 * Keeps a session's memory near its weights, for phones with 2-3 GB: no arena that keeps its peak, no memory plan,
 * no second (pre-packed) copy of the weights. The results are the same; a page takes a little longer.
 */
fun OrtSession.SessionOptions.lowMemory() {
  setCPUArenaAllocator(false)
  setMemoryPatternOptimization(false)
  addConfigEntry("session.disable_prepacking", "1")
}

private fun OrtSession.run1(env: OrtEnvironment, inputs: Map<String, Pair<FloatArray, LongArray>>): List<Pair<FloatArray, LongArray>> {
  val tensors = inputs.mapValues { (_, v) -> OnnxTensor.createTensor(env, FloatBuffer.wrap(v.first), v.second) }
  try {
    run(tensors).use { result ->
      return (0 until result.size()).map { k ->
        val t = result.get(k) as OnnxTensor
        val shape = t.info.shape
        FloatArray(shape.fold(1L) { a, b -> a * b }.toInt()).also { t.floatBuffer.get(it) } to shape
      }
    }
  } finally {
    tensors.values.forEach { it.close() }
  }
}

/**
 * Layout detector: an RT-DETRv2 model (a fine-tune of Docling's Heron, Apache-2.0). It finds page regions (text,
 * heading, footnote, picture, table, formula, ...). Post-processing is RT-DETR's: sigmoid scores, the top
 * (query, class) pairs, boxes from relative centre/size to page pixels.
 */
class LayoutDetector(private val env: OrtEnvironment, model: String, threads: Int = 0, private val threshold: Double = 0.3) :
  AutoCloseable {
  private val session = session(env, model, threads)
  private val labels: List<String>
  private val size: Int

  init {
    val meta = session.metadata.customMetadata
    labels = JSONArray(meta.getValue("labels")).let { a -> List(a.length()) { a.getString(it) } }
    size = meta["input_size"]?.toInt() ?: 640
  }

  fun detect(page: Gray): List<Region> {
    val small = PilResize.bilinear(page, size, size)
    val plane = FloatArray(size * size) { (small[it].toInt() and 0xff) / 255f }
    val x = FloatArray(3 * size * size).also { for (c in 0 until 3) System.arraycopy(plane, 0, it, c * plane.size, plane.size) }
    val (logits, boxes) = session.run1(env, mapOf("image" to (x to longArrayOf(1, 3, size.toLong(), size.toLong()))))
    val nClasses = logits.second[2].toInt()
    val nQueries = logits.second[1].toInt()
    val scores = FloatArray(nQueries * nClasses) { 1f / (1f + exp(-logits.first[it])) }
    val top = scores.indices.sortedByDescending { scores[it] }.take(nQueries)  // stable, like argsort(kind="stable")
    val w = page.width.toDouble()
    val h = page.height.toDouble()
    return top.filter { scores[it] > threshold }.map { k ->
      val q = k / nClasses
      val b = boxes.first
      val cx = b[q * 4].toDouble()
      val cy = b[q * 4 + 1].toDouble()
      val bw = b[q * 4 + 2].toDouble()
      val bh = b[q * 4 + 3].toDouble()
      Region(labels[k % nClasses], box((cx - bw / 2) * w, (cy - bh / 2) * h, (cx + bw / 2) * w, (cy + bh / 2) * h), scores[k].toDouble())
    }
  }

  override fun close() = session.close()
}

/** Pillow's `Image.resize(..., BILINEAR)` for one 8-bit channel: a triangle filter widened when shrinking, in
 *  fixed point, horizontal pass first. */
object PilResize {
  private const val PRECISION_BITS = 32 - 8 - 2

  private class Coeffs(val bounds: IntArray, val k: IntArray, val kSize: Int)

  private fun coeffs(inSize: Int, outSize: Int): Coeffs {
    val scale = inSize.toDouble() / outSize
    val filterScale = max(1.0, scale)
    val support = 1.0 * filterScale
    val kSize = ceil(support).toInt() * 2 + 1
    val k = IntArray(outSize * kSize)
    val bounds = IntArray(outSize * 2)
    val ss = 1.0 / filterScale
    val weights = DoubleArray(kSize)
    for (xx in 0 until outSize) {
      val center = (xx + 0.5) * scale
      val xmin = max((center - support + 0.5).toInt(), 0)
      val xmax = min((center + support + 0.5).toInt(), inSize) - xmin
      var ww = 0.0
      for (x in 0 until xmax) {
        val t = abs((x + xmin - center + 0.5) * ss)
        val w = if (t < 1.0) 1.0 - t else 0.0
        weights[x] = w
        ww += w
      }
      for (x in 0 until xmax) {
        val w = if (ww != 0.0) weights[x] / ww else 0.0
        k[xx * kSize + x] = if (w < 0) (-0.5 + w * (1 shl PRECISION_BITS)).toInt() else (0.5 + w * (1 shl PRECISION_BITS)).toInt()
      }
      bounds[xx * 2] = xmin
      bounds[xx * 2 + 1] = xmax
    }
    return Coeffs(bounds, k, kSize)
  }

  private fun clip8(v: Int): Int = (v shr PRECISION_BITS).coerceIn(0, 255)

  fun bilinear(src: Gray, outW: Int, outH: Int): ByteArray {
    var w = src.width
    val h = src.height
    var data = src.data
    if (outW != w) {
      val c = coeffs(w, outW)
      val out = ByteArray(outW * h)
      for (y in 0 until h) for (xx in 0 until outW) {
        val xmin = c.bounds[xx * 2]
        val xmax = c.bounds[xx * 2 + 1]
        var ss = 1 shl (PRECISION_BITS - 1)
        for (x in 0 until xmax) ss += (data[y * w + x + xmin].toInt() and 0xff) * c.k[xx * c.kSize + x]
        out[y * outW + xx] = clip8(ss).toByte()
      }
      data = out
      w = outW
    }
    if (outH != h) {
      val c = coeffs(h, outH)
      val out = ByteArray(w * outH)
      for (yy in 0 until outH) {
        val ymin = c.bounds[yy * 2]
        val ymax = c.bounds[yy * 2 + 1]
        for (x in 0 until w) {
          var ss = 1 shl (PRECISION_BITS - 1)
          for (y in 0 until ymax) ss += (data[(y + ymin) * w + x].toInt() and 0xff) * c.k[yy * c.kSize + y]
          out[yy * w + x] = clip8(ss).toByte()
        }
      }
      data = out
    }
    return data
  }
}

/** A second reader for lines Ketab OCR read as (mostly) Latin: PaddleOCR's English PP-OCRv5 mobile recognizer. */
class EnglishReader(private val env: OrtEnvironment, model: String, threads: Int = 0) : AutoCloseable {
  private val session = session(env, model, threads)
  private val input = session.inputNames.first()
  private val characters: List<String>

  init {
    val chars = JSONArray(session.metadata.customMetadata.getValue("characters"))
    characters = listOf("") + List(chars.length()) { chars.getString(it) } + listOf(" ")  // CTC blank first, space last
  }

  companion object {
    private val PERSIAN_LETTER = "[ء-يپچژکگی]"
    private val LATIN = Regex("[A-Za-z]")
    private val PERSIAN = Regex(PERSIAN_LETTER)
    private val PERSIAN_WORD = Regex("$PERSIAN_LETTER{3}")
    const val LINE_HEIGHT = 48
    const val MIN_WIDTH = 320
    const val MAX_WIDTH = 3200

    /** At least 3 Latin letters, Latin >= 70% of the letters, and no Persian word (3+ Persian letters in a row). */
    fun looksEnglish(text: String): Boolean {
      val latin = LATIN.findAll(text).count()
      val persian = PERSIAN.findAll(text).count()
      return latin >= 3 && latin >= 0.7 * (latin + persian) && !PERSIAN_WORD.containsMatchIn(text)
    }
  }

  /** One line crop (8-bit) -> (text, confidence: mean probability of the kept characters). */
  fun read(gray: Mat): Pair<String, Double> {
    val h = gray.rows()
    val w = gray.cols()
    val width = max(MIN_WIDTH, min(MAX_WIDTH, (LINE_HEIGHT * w.toDouble() / h).toInt()))
    val resizedW = min(width, ceil(LINE_HEIGHT * w.toDouble() / h).toInt())
    val resized = Mat().also { Imgproc.resize(gray, it, Size(resizedW.toDouble(), LINE_HEIGHT.toDouble())) }
    val pixels = ByteArray(resizedW * LINE_HEIGHT).also { resized.get(0, 0, it) }
    val x = FloatArray(3 * LINE_HEIGHT * width)
    for (c in 0 until 3) for (y in 0 until LINE_HEIGHT) for (xx in 0 until resizedW) {
      x[(c * LINE_HEIGHT + y) * width + xx] = ((pixels[y * resizedW + xx].toInt() and 0xff) / 255f - 0.5f) / 0.5f
    }
    val (probs, shape) = session.run1(env, mapOf(input to (x to longArrayOf(1, 3, LINE_HEIGHT.toLong(), width.toLong()))))[0]
    val frames = shape[1].toInt()
    val classes = shape[2].toInt()
    val text = StringBuilder()
    var sum = 0.0
    var kept = 0
    var prev = -1
    for (t in 0 until frames) {
      var best = 0
      for (c in 1 until classes) if (probs[t * classes + c] > probs[t * classes + best]) best = c
      if (best != prev && best != 0) {
        text.append(characters.getOrElse(best) { "" })
        sum += probs[t * classes + best]
        kept++
      }
      prev = best
    }
    return text.toString().trim() to if (kept > 0) sum / kept else 0.0
  }

  override fun close() = session.close()
}

/**
 * Couplet pairing: a small transformer over a page's lines that says which line is the other half of which. It sees
 * every line's geometry, a few text cues, the layout detector's region and the rules' own answer; two lines are a
 * couplet when each points to the other.
 */
class CoupletModel(private val env: OrtEnvironment, model: String, threads: Int = 0) : AutoCloseable {
  private val session = session(env, model, threads)

  companion object {
    private val ROLES = listOf("body", "heading", "header", "pagenum", "footnote", "poetry", "caption", "table", "figure_text", "other")
    private val REGIONS = listOf(
      "text", "section_header", "page_header", "page_footer", "footnote", "caption", "picture", "table", "formula",
      "list_item", "ornament",
    )
    private val REGION_ALIAS = mapOf(
      "title" to "section_header", "code" to "text", "key_value_region" to "text", "form" to "text",
      "document_index" to "text", "checkbox_selected" to "ornament", "checkbox_unselected" to "ornament",
    )
    private val FIGURE_TAG = Regex("^(شکل|جدول|نمودار|تصویر|عکس|نقشه)")
    private val NUMBERS_ONLY = Regex("[\\s\\-–—()\\[\\]۰-۹٠-٩0-9.:/]+")
    private val NUMBERED = Regex("^[۰-۹0-9]+\\s*[.\\-)]")
    private val N_BASE = 33 + REGIONS.size + 2
    val N_FEATURES = N_BASE + ROLES.size + 3
    const val N_PAIRWISE = 10
  }

  /** -> [(right half, left half)] */
  fun pairs(boxes: List<Box>, texts: List<String>, width: Double, height: Double, regions: List<Region>, rules: Rules.Layout): List<Pair<Int, Int>> {
    val n = boxes.size
    if (n < 2) return emptyList()
    val (f, g) = features(boxes, texts, width, height, regions, rules)
    val (scores, _) = session.run1(
      env,
      mapOf(
        "lines" to (f to longArrayOf(1, n.toLong(), N_FEATURES.toLong())),
        "pairwise" to (g to longArrayOf(1, n.toLong(), n.toLong(), N_PAIRWISE.toLong())),
      ),
    )[0]  // [n, n + 1]; column n = no partner
    val partner = IntArray(n) { i ->
      var best = 0
      for (j in 1..n) if (scores[i * (n + 1) + j] > scores[i * (n + 1) + best]) best = j
      best
    }
    return (0 until n).filter { i -> partner[i] < n && partner[partner[i]] == i && i < partner[i] }
      .map { i -> listOf(i, partner[i]).sortedBy { -boxes[it][2] }.let { it[0] to it[1] } }
  }

  fun features(
    boxes: List<Box>, texts: List<String>, width: Double, height: Double, regions: List<Region>, rules: Rules.Layout,
  ): Pair<FloatArray, FloatArray> {
    val n = boxes.size
    val hm = max(4.0, lineHeight(boxes))
    val x0 = DoubleArray(n) { boxes[it][0] }
    val y0 = DoubleArray(n) { boxes[it][1] }
    val x1 = DoubleArray(n) { boxes[it][2] }
    val y1 = DoubleArray(n) { boxes[it][3] }
    val cx = DoubleArray(n) { (x0[it] + x1[it]) / 2 }
    val cy = DoubleArray(n) { (y0[it] + y1[it]) / 2 }
    val w = DoubleArray(n) { x1[it] - x0[it] }
    val h = DoubleArray(n) { y1[it] - y0[it] }
    val tx0 = percentile(x0.toList(), 10.0)
    val tx1 = percentile(x1.toList(), 90.0)
    val ty0 = y0.min()
    val ty1 = y1.max()
    val th = max(1.0, ty1 - ty0)
    val medianW = median(w.toList())
    val nf = N_FEATURES
    val f = FloatArray(n * nf)
    fun set(i: Int, k: Int, v: Double) { f[i * nf + k] = v.toFloat() }
    fun clip(v: Double, lo: Double, hi: Double) = v.coerceIn(lo, hi)
    for (i in 0 until n) {
      set(i, 0, x0[i] / width); set(i, 1, x1[i] / width); set(i, 2, y0[i] / height); set(i, 3, y1[i] / height)
      set(i, 4, w[i] / width); set(i, 5, clip(h[i] / hm / 3, 0.0, 3.0)); set(i, 6, cx[i] / width); set(i, 7, cy[i] / height)
      set(i, 8, clip((tx1 - x1[i]) / hm / 10, -1.0, 3.0)); set(i, 9, clip((x0[i] - tx0) / hm / 10, -1.0, 3.0))
      set(i, 10, (y0[i] - ty0) / th); set(i, 11, (ty1 - y1[i]) / th)
      set(i, 12, clip(w[i] / max(1.0, medianW), 0.0, 3.0))
      val up = mutableListOf<Int>()
      val down = mutableListOf<Int>()
      for (j in 0 until n) {
        if (j == i) continue
        val overlap = (min(x1[j], x1[i]) - max(x0[j], x0[i])) > 0.3 * min(w[j], w[i])
        if (overlap && y1[j] <= cy[i]) up.add(j)
        if (overlap && y0[j] >= cy[i]) down.add(j)
      }
      set(i, 13, if (up.isNotEmpty()) clip((y0[i] - up.maxOf { y1[it] }) / hm / 5, 0.0, 3.0) else 3.0)
      set(i, 14, if (down.isNotEmpty()) clip((down.minOf { y0[it] } - y1[i]) / hm / 5, 0.0, 3.0) else 3.0)
      val row = (0 until n).filter { abs(cy[it] - cy[i]) < 0.5 * hm }
      set(i, 15, row.size / 4.0)
      set(i, 16, row.count { x1[it] > x1[i] } / 4.0)
      set(i, 17, clip(median(row.map { h[it] }) / max(1.0, h[i]), 0.0, 3.0))
      if (up.isNotEmpty()) {
        val j = up.maxBy { y1[it] }  // first of the highest, like argmax
        set(i, 18, clip((x1[j] - x1[i]) / hm / 5, -3.0, 3.0))
        set(i, 19, clip((x0[i] - x0[j]) / hm / 5, -3.0, 3.0))
        set(i, 20, clip(h[j] / max(1.0, h[i]), 0.0, 3.0))
      }
      if (down.isNotEmpty()) {
        val j = down.minBy { y0[it] }
        set(i, 21, clip((x1[j] - x1[i]) / hm / 5, -3.0, 3.0))
        set(i, 22, clip(h[j] / max(1.0, h[i]), 0.0, 3.0))
      }
      val t = texts[i].trim()
      val length = t.codePointCount(0, t.length)
      set(i, 23, if (t.isNotEmpty()) 1.0 else 0.0)
      set(i, 24, min(length, 200) / 100.0)
      set(i, 25, if (t.isNotEmpty() && NUMBERS_ONLY.matches(t)) 1.0 else 0.0)
      set(i, 26, if (t.isNotEmpty() && t.substring(0, t.offsetByCodePoints(0, 1)) in listOf("-", "–", "—", "•", "▪", "*")) 1.0 else 0.0)
      set(i, 27, if (NUMBERED.containsMatchIn(t)) 1.0 else 0.0)
      set(i, 28, if (FIGURE_TAG.containsMatchIn(t)) 1.0 else 0.0)
      set(i, 29, if (t.endsWith(":")) 1.0 else 0.0)
      set(i, 30, t.codePoints().filter { it < 128 && Character.isLetter(it) }.count().toDouble() / max(1, length))
      set(i, 31, width / height)
      set(i, 32, n / 100.0)
    }
    for (i in 0 until n) {
      val region = regions.filter { containsCenter(it.box, boxes[i]) }.minByOrNull { area(it.box) }
      if (region == null) {
        set(i, 33 + REGIONS.size, 1.0)
        continue
      }
      val label = REGION_ALIAS[region.label] ?: region.label
      if (label in REGIONS) set(i, 33 + REGIONS.indexOf(label), 1.0)
      set(i, 34 + REGIONS.size, region.score)
    }
    // the rules' answer as input: the model learned where to trust it
    val position = rules.order.withIndex().associate { (k, i) -> i to k }
    val partner = rules.pairs.toMap() + rules.pairs.associate { (a, b) -> b to a }
    for (i in 0 until n) {
      val role = rules.roles[i]?.value ?: "body"
      set(i, N_BASE + ROLES.indexOf(role).coerceAtLeast(0), 1.0)
      set(i, N_BASE + ROLES.size, if (i in rules.starts) 1.0 else 0.0)
      set(i, N_BASE + ROLES.size + 1, if (i in partner) 1.0 else 0.0)
      set(i, N_BASE + ROLES.size + 2, (position[i] ?: n).toDouble() / max(1, n))
    }
    val np = N_PAIRWISE
    val g = FloatArray(n * n * np)
    fun gi(i: Int, j: Int, k: Int) = (i * n + j) * np + k
    for ((p, q) in rules.order.zipWithNext()) g[gi(p, q, 8)] = 1f
    for ((p, q) in partner) g[gi(p, q, 9)] = 1f
    for (i in 0 until n) for (j in 0 until n) {
      g[gi(i, j, 0)] = ((cx[j] - cx[i]) / width).toFloat()
      g[gi(i, j, 1)] = ((cy[j] - cy[i]) / height).toFloat()
      g[gi(i, j, 2)] = clip((y0[j] - y1[i]) / hm / 5, -3.0, 3.0).toFloat()
      g[gi(i, j, 3)] = clip((x1[j] - x0[i]) / hm / 10, -3.0, 3.0).toFloat()
      val minW = max(1.0, min(w[i], w[j]))
      val minH = max(1.0, min(h[i], h[j]))
      g[gi(i, j, 4)] = clip((min(x1[i], x1[j]) - max(x0[i], x0[j])) / minW, -2.0, 1.0).toFloat()
      g[gi(i, j, 5)] = clip((min(y1[i], y1[j]) - max(y0[i], y0[j])) / minH, -2.0, 1.0).toFloat()
      g[gi(i, j, 6)] = clip((x1[j] - x1[i]) / hm / 10, -3.0, 3.0).toFloat()
      g[gi(i, j, 7)] = clip((x0[j] - x0[i]) / hm / 10, -3.0, 3.0).toFloat()
    }
    return f to g
  }

  override fun close() = session.close()
}

/**
 * Table -> rows of cells (right to left). The table model (SLANet+, PaddleOCR's table structure model in RapidAI's
 * ONNX export, Apache-2.0) gives the grid from the table's image; our reader's lines are put into the cell they
 * overlap most. Without a grid the rows and columns come from where the text sits ([cellsFromText]).
 */
class TableModel(private val env: OrtEnvironment, model: String, threads: Int = 0) : AutoCloseable {
  private val session = session(env, model, threads)
  private val input = session.inputNames.first()
  private val tokens: List<String>

  init {
    val chars = session.metadata.customMetadata.getValue("character").lines().toMutableList()
    if ("<td></td>" !in chars) chars.add("<td></td>")
    chars.remove("<td>")
    tokens = listOf("sos") + chars + listOf("eos")
  }

  class Cell(val box: Box, val row: Int, val col: Int, val rowspan: Int = 1, val colspan: Int = 1)

  /** Rows of cell text, right to left; [spans]: each cell's (rowspan, colspan) when there are merged cells. */
  class Table(val rows: List<List<String>>, val spans: List<List<IntArray>>)

  companion object {
    const val SIZE = 488
    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    private val TD = setOf("<td>", "<td", "<td></td>")
    const val PAD = 8

    private fun spanValue(attr: String): Int = attr.filter { it.isDigit() }.let { if (it.isEmpty()) 1 else max(1, it.toInt()) }

    fun decode(tokens: List<String>, probs: FloatArray, nTokens: Int, steps: Int, boxes: FloatArray, boxSize: Int, side: Double, x0: Double, y0: Double): List<Cell> {
      val seq = mutableListOf<Pair<String, Int>>()
      for (k in 0 until steps) {
        var best = 0
        for (c in 1 until nTokens) if (probs[k * nTokens + c] > probs[k * nTokens + best]) best = c
        val token = tokens[best]
        if (token == "eos" && k > 0) break
        if (token != "sos" && token != "eos") seq.add(token to k)
      }
      val cells = mutableListOf<Cell>()
      val taken = mutableSetOf<Pair<Int, Int>>()
      var row = 0
      var col = 0
      var i = 0
      while (i < seq.size) {
        val (token, k) = seq[i]
        if (token == "<tr>") col = 0
        else if (token == "</tr>") row += 1
        else if (token in TD) {
          var rowspan = 1
          var colspan = 1
          if (token == "<td") {  // attributes until '>'
            while (i + 1 < seq.size && !seq[i + 1].first.startsWith(">")) {
              i += 1
              val attr = seq[i].first
              if ("colspan=" in attr) colspan = spanValue(attr) else if ("rowspan=" in attr) rowspan = spanValue(attr)
            }
          }
          while ((row to col) in taken) col += 1
          val q = DoubleArray(boxSize) { boxes[k * boxSize + it] * side }  // fractions of the square input
          if (q.any { it != 0.0 }) {
            val xs = q.filterIndexed { j, _ -> j % 2 == 0 }
            val ys = q.filterIndexed { j, _ -> j % 2 == 1 }
            cells.add(Cell(box(xs.min() + x0, ys.min() + y0, xs.max() + x0, ys.max() + y0), row, col, rowspan, colspan))
          }
          for (r in row until row + rowspan) for (c in col until col + colspan) taken.add(r to c)
          col += colspan
        }
        i += 1
      }
      return cells
    }

    /** The model's cells filled with our lines (each to the cell it overlaps most); null without a real grid. */
    fun gridTable(cells: List<Cell>, boxes: List<Box>, texts: List<String>): Table? {
      if (cells.size < 2) return null
      val got = mutableMapOf<Int, MutableList<Int>>()
      for ((i, b) in boxes.withIndex()) {
        var best = 0
        for (k in 1 until cells.size) if (better(fit(b, cells[k].box), fit(b, cells[best].box))) best = k
        got.getOrPut(best) { mutableListOf() }.add(i)
      }
      val rows = mutableListOf<List<String>>()
      val spans = mutableListOf<List<IntArray>>()
      for (r in cells.map { it.row }.toSortedSet()) {
        val ks = cells.indices.filter { cells[it].row == r }.sortedBy { -cells[it].col }  // right to left
        rows.add(ks.map { join(got[it] ?: emptyList(), boxes, texts) })
        spans.add(ks.map { intArrayOf(cells[it].rowspan, cells[it].colspan) })
      }
      val plain = spans.all { row -> row.all { it[0] == 1 && it[1] == 1 } }
      return Table(rows, if (plain) emptyList() else spans)
    }

    private fun fit(line: Box, cell: Box): DoubleArray {
      val overlap = max(0.0, min(line[2], cell[2]) - max(line[0], cell[0])) * max(0.0, min(line[3], cell[3]) - max(line[1], cell[1]))
      val distance = abs(line[0] + line[2] - cell[0] - cell[2]) + abs(line[1] + line[3] - cell[1] - cell[3])
      return doubleArrayOf(overlap, -distance)
    }

    private fun better(a: DoubleArray, b: DoubleArray) = a[0] > b[0] || (a[0] == b[0] && a[1] > b[1])

    /** A cell's lines in reading order: top to bottom, right to left within a line's height. */
    private fun join(ids: List<Int>, boxes: List<Box>, texts: List<String>): String {
      if (ids.isEmpty()) return ""
      val h = median(ids.map { boxes[it][3] - boxes[it][1] }).let { if (it == 0.0) 1.0 else it }
      val order = ids.sortedWith(compareBy<Int> { pyRoundInt(boxes[it][1] / (0.7 * h)) }.thenBy { -boxes[it][2] })
      return order.map { texts[it] }.filter { it.isNotEmpty() }.joinToString(" ").trim()
    }

    /** Lines inside a table -> rows (by height) x columns (by empty vertical bands), right to left. */
    fun cellsFromText(boxes: List<Box>, texts: List<String>): List<List<String>> {
      if (boxes.isEmpty()) return emptyList()
      val hm = median(boxes.map { it[3] - it[1] })
      val edges = columnEdges(boxes, hm)
      val nCols = edges.size - 1
      class Row(val cy: Double, val ids: MutableList<Int>)
      val rows = mutableListOf<Row>()
      for (i in boxes.indices.sortedBy { (boxes[it][1] + boxes[it][3]) / 2 }) {
        val cy = (boxes[i][1] + boxes[i][3]) / 2
        val col = column(boxes[i], edges)
        if (rows.isNotEmpty() && cy - rows.last().cy < 0.7 * hm && rows.last().ids.all { column(boxes[it], edges) != col }) {
          rows.last().ids.add(i)
        } else rows.add(Row(cy, mutableListOf(i)))
      }
      return rows.map { row ->
        val cells = MutableList(nCols) { "" }
        for (i in row.ids.sortedBy { boxes[it][1] }) {
          val c = column(boxes[i], edges)
          cells[c] = "${cells[c]} ${texts[i]}".trim()
        }
        cells.reversed()
      }
    }

    private fun columnEdges(boxes: List<Box>, hm: Double): List<Double> {
      val x0 = boxes.minOf { it[0] }
      val x1 = boxes.maxOf { it[2] }
      val cover = IntArray((x1 - x0).toInt() + 2)
      for (b in boxes) for (x in (b[0] - x0).toInt()..min((b[2] - x0).toInt(), cover.size - 1)) cover[x] += 1
      val cuts = mutableListOf<Double>()
      var run = 0
      for ((x, c) in cover.withIndex()) {
        if (c == 0) {
          run += 1
          continue
        }
        if (run > 0.6 * hm) cuts.add(x0 + x - run / 2.0)
        run = 0
      }
      return listOf(x0 - 1) + cuts + listOf(x1 + 1)
    }

    private fun column(box: Box, edges: List<Double>): Int {
      val cx = (box[0] + box[2]) / 2
      val k = (0 until edges.size - 1).firstOrNull { edges[it] <= cx && cx <= edges[it + 1] } ?: 0
      return k.coerceIn(0, edges.size - 2)
    }
  }

  /** The grid of the table at [box] on the page. */
  fun cells(gray: Mat, box: IntArray): List<Cell> {
    val height = gray.rows()
    val width = gray.cols()
    val x0 = max(0, box[0] - PAD)
    val y0 = max(0, box[1] - PAD)
    val x1 = min(width, box[2] + PAD)
    val y1 = min(height, box[3] + PAD)
    if (x1 <= x0 || y1 <= y0) return emptyList()
    val crop = gray.submat(y0, y1, x0, x1)
    val h = y1 - y0
    val w = x1 - x0
    val ratio = SIZE.toDouble() / max(h, w)
    val sw = max(1, (w * ratio).toInt())
    val sh = max(1, (h * ratio).toInt())
    val small = Mat().also { Imgproc.resize(crop, it, Size(sw.toDouble(), sh.toDouble())) }
    val pixels = ByteArray(sw * sh).also { small.get(0, 0, it) }
    val x = FloatArray(3 * SIZE * SIZE)
    for (c in 0 until 3) for (yy in 0 until sh) for (xx in 0 until sw) {
      x[(c * SIZE + yy) * SIZE + xx] = ((pixels[yy * sw + xx].toInt() and 0xff) / 255f - MEAN[c]) / STD[c]
    }
    val outputs = session.run1(env, mapOf(input to (x to longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong()))))
    val probs = outputs.first { it.second.last().toInt() == tokens.size }
    val boxes = outputs.first { it !== probs }
    return decode(
      tokens, probs.first, tokens.size, probs.second[1].toInt(), boxes.first, boxes.second.last().toInt(),
      max(h, w).toDouble(), x0.toDouble(), y0.toDouble(),
    )
  }

  override fun close() = session.close()
}
