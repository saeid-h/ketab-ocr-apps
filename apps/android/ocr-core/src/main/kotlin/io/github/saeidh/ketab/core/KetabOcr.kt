// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import io.github.saeidh.ketab.core.book.Analyze
import io.github.saeidh.ketab.core.book.Rules
import io.github.saeidh.ketab.core.book.lowMemory
import org.json.JSONArray
import org.opencv.android.OpenCVLoader
import org.opencv.core.Mat
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** One image's result: text in logical (reading) order, as printed left to right, and the mean letter confidence. */
data class Recognition(val text: String, val visual: String, val confidence: Float)

/** One line read from an image, and where it is in that image (pixels). */
data class ReadLine(val recognition: Recognition, val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * Persian OCR for printed text lines: the Kotlin counterpart of ketab-ocr's `KetabOCR` with its line finder.
 *
 * An image holding several lines one above the other is read line by line (lines joined with "\n"); `split = false`
 * reads it as one line; `crop = false` uses the image exactly as given.
 */
class KetabOcr(
  reader: ByteArray,
  lines: ByteArray?,
  threads: Int = 0,
  /** Extra session settings, e.g. an execution provider (NNAPI, XNNPACK); the default runs on the CPU. */
  private val configure: OrtSession.SessionOptions.() -> Unit = {},
) : AutoCloseable {
  companion object {
    const val LINE_HEIGHT = 48  // used when a model does not say which line height it reads
    const val BATCH_PIXELS = 64 * 1024
    const val PAD_RIGHT = 16  // blank columns after each line, as the model saw in training

    init {
      check(OpenCVLoader.initLocal()) { "OpenCV native library failed to load" }
    }
  }

  private val env = OrtEnvironment.getEnvironment()
  private val session: OrtSession = env.createSession(reader, options(threads))
  private val finder: LineFinder? = lines?.let { LineFinder(env, env.createSession(it, options(threads))) }
  val alphabet: List<String>
  val lineHeight: Int

  init {
    val meta = session.metadata.customMetadata
    alphabet = JSONArray(meta.getValue("alphabet")).let { a -> List(a.length()) { a.getString(it) } }
    lineHeight = meta["line_height"]?.toInt() ?: LINE_HEIGHT
  }

  private fun options(threads: Int) = OrtSession.SessionOptions().apply {
    setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
    if (threads > 0) setIntraOpNumThreads(threads)
    lowMemory()
    configure()
  }

  fun read(bitmap: Bitmap, crop: Boolean = true, split: Boolean = true): Recognition =
    recognize(listOf(Preprocess.toGray(bitmap)), crop, split)[0]

  /** The image's lines one by one, with their places, top to bottom; lines with no text are left out. */
  fun readLines(bitmap: Bitmap): List<ReadLine> {
    val gray = Preprocess.toGray(bitmap)
    val crops = Preprocess.lineCropsWithBoxes(gray, true, finder?.let { it::detect })
    val lines = recognizeLines(crops.map { Preprocess.scaleToHeight(it.first, lineHeight) })
    return crops.indices.filter { lines[it].text.isNotEmpty() }.map { i ->
      val r = crops[i].second
      ReadLine(lines[i], r.x, r.y, r.x + r.width, r.y + r.height)
    }
  }

  /**
   * A whole page, as book mode reads it: every line the line finder sees, read on its own, in reading order
   * (columns right to left, footnotes last; the book rules without the layout model). The reader's own line split
   * ([readLines]) is made for a paragraph and finds nothing on a page with columns, pictures and a dark border.
   * Falls back to [readLines] when the line finder finds no line.
   */
  fun readPage(bitmap: Bitmap): List<ReadLine> {
    val gray = Preprocess.toGray(bitmap)
    val found = detectLines(gray)
    if (found.isEmpty()) return readLines(bitmap)
    val boxes = found.map { io.github.saeidh.ketab.core.book.box(it.x0, it.y0, it.x1, it.y1) }
    val crops = boxes.map { Analyze.lineCrop(gray, it) }
    val reads = recognize(crops, crop = true, split = false)
    crops.forEach { it.release() }
    val texts = reads.map { it.text }
    val order = Rules.layout(boxes, texts, gray.cols().toDouble(), gray.rows().toDouble(), emptyMap(), emptyList()).order
    val ids = order + boxes.indices.filter { it !in order }
    return ids.filter { texts[it].isNotEmpty() }.map { i ->
      val b = boxes[i]
      ReadLine(reads[i], b[0].toInt(), b[1].toInt(), b[2].toInt(), b[3].toInt())
    }
  }

  /** The line crops an image is cut into (what [recognize] reads), for display and tests. */
  fun crops(gray: Mat, split: Boolean = true): List<Mat> =
    Preprocess.lineCrops(gray, split, if (finder != null && split) finder::detect else null)

  fun detectLines(gray: Mat): List<Box> = finder?.detect(gray) ?: emptyList()

  fun recognize(grays: List<Mat>, crop: Boolean = true, split: Boolean = true): List<Recognition> {
    val groups = mutableListOf<IntRange>()
    val inputs = mutableListOf<Pair<FloatArray, Int>>()
    for (gray in grays) {
      val crops = if (crop) crops(gray, split) else listOf(gray)
      groups.add(inputs.size until inputs.size + crops.size)
      crops.forEach { inputs.add(Preprocess.scaleToHeight(it, lineHeight)) }
    }
    val lines = recognizeLines(inputs)
    return groups.map { g ->
      val parts = g.map { lines[it] }.filter { it.text.isNotEmpty() }
      when {
        g.count() == 1 -> lines[g.first]
        parts.isEmpty() -> Recognition("", "", 0f)
        else -> Recognition(
          parts.joinToString("\n") { it.text },
          parts.joinToString("\n") { it.visual },
          parts.map { it.confidence }.average().toFloat(),
        )
      }
    }
  }

  private fun recognizeLines(inputs: List<Pair<FloatArray, Int>>): List<Recognition> {
    val results = MutableList(inputs.size) { Recognition("", "", 0f) }
    for (batch in batches(inputs.map { it.second })) {
      val width = roundUp(batch.maxOf { inputs[it].second } + PAD_RIGHT, 4)
      val x = FloatArray(batch.size * lineHeight * width)
      for ((row, i) in batch.withIndex()) {
        val (pixels, w) = inputs[i]
        for (y in 0 until lineHeight) System.arraycopy(pixels, y * w, x, (row * lineHeight + y) * width, w)
      }
      val widths = LongArray(batch.size) { inputs[batch[it]].second.toLong() }
      val image = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(batch.size.toLong(), 1, lineHeight.toLong(), width.toLong()))
      val widthsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(widths), longArrayOf(batch.size.toLong()))
      image.use {
        widthsTensor.use {
          session.run(mapOf("image" to image, "widths" to widthsTensor)).use { result ->
            val logprobs = result.get(0) as OnnxTensor
            val (_, frames, classes) = logprobs.info.shape.map { it.toInt() }
            val values = FloatArray(batch.size * frames * classes).also { logprobs.floatBuffer.get(it) }
            val lengths = LongArray(batch.size).also { (result.get(1) as OnnxTensor).longBuffer.get(it) }
            for ((row, i) in batch.withIndex()) {
              val (raw, confidences) = Ctc.decode(values, row * frames * classes, lengths[row].toInt(), classes, alphabet)
              val visual = raw.trim()
              val confidence = if (confidences.isEmpty()) 0f else confidences.average().toFloat()
              results[i] = Recognition(Bidi.logicalFromVisual(visual).trim(), visual, confidence)
            }
          }
        }
      }
    }
    return results
  }

  /** Indices grouped by similar width, each group at most BATCH_PIXELS wide in total. */
  private fun batches(widths: List<Int>): List<List<Int>> {
    val order = widths.indices.sortedBy { widths[it] }
    val out = mutableListOf<List<Int>>()
    var start = 0
    while (start < order.size) {
      var end = start + 1
      while (end < order.size && (end - start + 1) * widths[order[end]] <= BATCH_PIXELS) end++
      out.add(order.subList(start, end))
      start = end
    }
    return out
  }

  private fun roundUp(n: Int, multiple: Int) = (n + multiple - 1) / multiple * multiple

  override fun close() {
    finder?.close()
    session.close()
  }
}
