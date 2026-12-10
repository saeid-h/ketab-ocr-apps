// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/text_lines.py (Apache-2.0, https://github.com/iw4p/ketab-ocr),
// which follows PaddleX's DBNet pre/post-processing (Apache-2.0). The polygon offset follows Clipper's ClipperOffset
// (Boost Software License 1.0, as used through pyclipper).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.geometry.Geometry
import org.opencv.imgproc.Imgproc
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** Text line finder: PaddleOCR's PP-OCRv5 mobile detector (DBNet, `book/lines.onnx`) run with ONNX Runtime. */
class LineFinder(private val env: OrtEnvironment, private val session: OrtSession) : AutoCloseable {
  private val inputName = session.inputNames.first()

  companion object {
    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    const val SMALL = 160  // images less tall than this are enlarged to this height before detection...
    const val MAX_ZOOM = 4.0  // ...by at most this much
    const val MARGIN = 8  // pixels of edge added around a small image first, so lines touching its edge are found
    const val LONG_SIDE = 960
    const val THRESHOLD = 0.3  // pixel probability that counts as text
    const val BOX_THRESHOLD = 0.6  // mean probability inside a box to keep it
    const val UNCLIP_RATIO = 1.5  // how far to grow the shrunk text kernel back
    const val MAX_CANDIDATES = 1000
    const val MIN_SIZE = 3
  }

  /** [gray]: an 8-bit image. Returns line boxes in its pixels. Small images get a margin and are enlarged first. */
  fun detect(gray: Mat): List<Box> {
    val height = gray.rows()
    val width = gray.cols()
    if (height >= SMALL) return detectRaw(gray)
    val padded = Mat()
    Core.copyMakeBorder(gray, padded, MARGIN, MARGIN, MARGIN, MARGIN, Core.BORDER_REPLICATE)
    val scale = min(MAX_ZOOM, SMALL.toDouble() / padded.rows())
    val big = if (scale > 1) {
      Mat().also { Imgproc.resize(padded, it, Size(), scale, scale, Imgproc.INTER_CUBIC) }
    } else padded
    return detectRaw(big).mapNotNull { b ->
      val x0 = max(0.0, b.x0 / scale - MARGIN)
      val y0 = max(0.0, b.y0 / scale - MARGIN)
      val x1 = min(width.toDouble(), b.x1 / scale - MARGIN)
      val y1 = min(height.toDouble(), b.y1 / scale - MARGIN)
      if (x1 - x0 >= 2 && y1 - y0 >= 2) Box(x0, y0, x1, y1) else null
    }
  }

  private fun detectRaw(gray: Mat): List<Box> {
    val (input, shape) = preprocess(gray)
    OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
      session.run(mapOf(inputName to tensor)).use { result ->
        val out = result.get(0) as OnnxTensor
        val outShape = out.info.shape  // [1, 1, H, W]
        val ph = outShape[2].toInt()
        val pw = outShape[3].toInt()
        val prob = FloatArray(ph * pw).also { out.floatBuffer.get(it) }
        return boxesFromMap(prob, ph, pw, gray.cols(), gray.rows()).map(::axisBox)
      }
    }
  }

  /** Resize (long side at most 960, both sides multiples of 32), 3 channels, ImageNet normalisation; NCHW. */
  private fun preprocess(gray: Mat): Pair<FloatArray, LongArray> {
    val h = gray.rows()
    val w = gray.cols()
    val ratio = if (max(h, w) > LONG_SIDE) LONG_SIDE.toDouble() / max(h, w) else 1.0
    val rh = max(pyRound((h * ratio).toInt() / 32.0) * 32, 32)
    val rw = max(pyRound((w * ratio).toInt() / 32.0) * 32, 32)
    // the three BGR channels of a gray image are equal, so resizing the gray image gives each of them
    val img = if (rh != h || rw != w) Mat().also { Imgproc.resize(gray, it, Size(rw.toDouble(), rh.toDouble())) } else gray
    val px = Preprocess.bytes(img)
    val plane = rh * rw
    val out = FloatArray(3 * plane)
    for (c in 0 until 3) {
      for (i in 0 until plane) out[c * plane + i] = ((px[i].toInt() and 0xFF).toFloat() / 255f - MEAN[c]) / STD[c]
    }
    return out to longArrayOf(1, 3, rh.toLong(), rw.toLong())
  }

  /** DBNet post-processing: text-probability map -> quadrilaterals in image pixels. */
  private fun boxesFromMap(prob: FloatArray, ph: Int, pw: Int, width: Int, height: Int): List<Array<DoubleArray>> {
    val maskPx = ByteArray(prob.size) { if (prob[it] > THRESHOLD) 255.toByte() else 0 }
    val mask = Preprocess.fromBytes(maskPx, ph, pw)
    val probMat = Mat(ph, pw, CvType.CV_32FC1).also { it.put(0, 0, prob) }
    val contours = mutableListOf<MatOfPoint>()
    Imgproc.findContours(mask, contours, Mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
    val sx = width.toDouble() / pw
    val sy = height.toDouble() / ph
    val out = mutableListOf<Array<DoubleArray>>()
    for (contour in contours.take(MAX_CANDIDATES)) {
      val (points, shortSide) = miniBox(contour.toArray().map { doubleArrayOf(it.x, it.y) })
      if (shortSide < MIN_SIZE || meanScore(probMat, points) < BOX_THRESHOLD) continue
      val (grown, grownShort) = miniBox(unclip(points, UNCLIP_RATIO))
      if (grownShort < MIN_SIZE + 2) continue
      for (p in grown) {
        p[0] = Math.rint(p[0] * sx).coerceIn(0.0, width.toDouble()).toInt().toDouble()
        p[1] = Math.rint(p[1] * sy).coerceIn(0.0, height.toDouble()).toInt().toDouble()
      }
      out.add(grown)
    }
    return out
  }

  private fun axisBox(quad: Array<DoubleArray>) =
    Box(quad.minOf { it[0] }, quad.minOf { it[1] }, quad.maxOf { it[0] }, quad.maxOf { it[1] })

  /** Minimum-area rectangle, corners ordered top-left, top-right, bottom-right, bottom-left (float32 like cv2). */
  private fun miniBox(points: List<DoubleArray>): Pair<Array<DoubleArray>, Double> {
    val rect = Geometry.minAreaRect(MatOfPoint2f(*points.map { Point(it[0], it[1]) }.toTypedArray()))
    val corners = Mat().also { Geometry.boxPoints(rect, it) }
    val buf = FloatArray(8).also { corners.get(0, 0, it) }
    val p = (0 until 4).map { doubleArrayOf(buf[2 * it].toDouble(), buf[2 * it + 1].toDouble()) }.sortedBy { it[0] }
    val left = if (p[1][1] > p[0][1]) p[0] to p[1] else p[1] to p[0]  // (top, bottom)
    val right = if (p[3][1] > p[2][1]) p[2] to p[3] else p[3] to p[2]
    return arrayOf(left.first, right.first, right.second, left.second) to min(rect.size.width, rect.size.height)
  }

  private fun meanScore(prob: Mat, box: Array<DoubleArray>): Double {
    val h = prob.rows()
    val w = prob.cols()
    val x0 = max(0, min(floor(box.minOf { it[0] }).toInt(), w - 1))
    val x1 = max(0, min(ceil(box.maxOf { it[0] }).toInt(), w - 1))
    val y0 = max(0, min(floor(box.minOf { it[1] }).toInt(), h - 1))
    val y1 = max(0, min(ceil(box.maxOf { it[1] }).toInt(), h - 1))
    val mask = Mat.zeros(y1 - y0 + 1, x1 - x0 + 1, CvType.CV_8UC1)
    val poly = MatOfPoint(*box.map { Point((it[0] - x0).toInt().toDouble(), (it[1] - y0).toInt().toDouble()) }.toTypedArray())
    Imgproc.fillPoly(mask, listOf(poly), Scalar(1.0))
    return Core.mean(Mat(prob, Rect(x0, y0, x1 - x0 + 1, y1 - y0 + 1)), mask).`val`[0]
  }

  /** Grow the shrunk text kernel back to the full line (DBNet's 'unclip'), as pyclipper's round offset does. */
  private fun unclip(box: Array<DoubleArray>, ratio: Double): List<DoubleArray> {
    val contour = MatOfPoint2f(*box.map { Point(it[0], it[1]) }.toTypedArray())
    val distance = Geometry.contourArea(contour) * ratio / Geometry.arcLength(contour, true)
    return Clipper.offsetRound(box.map { longArrayOf(it[0].toLong(), it[1].toLong()) }, distance)
      .map { doubleArrayOf(it[0].toDouble(), it[1].toDouble()) }
  }

  override fun close() = session.close()
}

/** The part of Clipper 6 (ClipperOffset, round joins, one closed polygon) that DBNet's unclip uses. */
internal object Clipper {
  private const val ARC_TOLERANCE = 0.25

  private fun round(v: Double): Long = if (v < 0) (v - 0.5).toLong() else (v + 0.5).toLong()

  private fun area(poly: List<LongArray>): Double {
    var a = 0.0
    var j = poly.size - 1
    for (i in poly.indices) {
      a += (poly[j][0].toDouble() + poly[i][0]) * (poly[j][1].toDouble() - poly[i][1])
      j = i
    }
    return -a * 0.5
  }

  fun offsetRound(points: List<LongArray>, delta: Double): List<LongArray> {
    // clean up: drop repeated points (and a closing point equal to the first), orient positively
    var src = points.filterIndexed { i, p -> i == 0 || !p.contentEquals(points[i - 1]) }
    if (src.size > 1 && src.first().contentEquals(src.last())) src = src.dropLast(1)
    if (src.size < 3 || delta <= 0) return src
    if (area(src) < 0) src = src.reversed()

    var steps = PI / acos(1 - ARC_TOLERANCE / abs(delta))
    if (steps > abs(delta) * PI) steps = abs(delta) * PI  // ie excessive precision check
    val sinStep = sin(2 * PI / steps)
    val cosStep = cos(2 * PI / steps)
    val stepsPerRad = steps / (2 * PI)

    val n = src.size
    val normals = Array(n) { j ->
      val a = src[j]
      val b = src[(j + 1) % n]
      val dx = (b[0] - a[0]).toDouble()
      val dy = (b[1] - a[1]).toDouble()
      if (dx == 0.0 && dy == 0.0) doubleArrayOf(0.0, 0.0)
      else {
        val f = 1.0 / sqrt(dx * dx + dy * dy)
        doubleArrayOf(dy * f, -dx * f)
      }
    }
    val out = mutableListOf<LongArray>()
    fun add(x: Double, y: Double) = out.add(longArrayOf(round(x), round(y)))
    var k = n - 1
    for (j in 0 until n) {
      val p = src[j]
      val nk = normals[k]
      val nj = normals[j]
      var sinA = nk[0] * nj[1] - nj[0] * nk[1]
      if (abs(sinA * delta) < 1.0) {
        val cosA = nk[0] * nj[0] + nj[1] * nk[1]
        if (cosA > 0) {  // angle close to 0 degrees
          add(p[0] + nk[0] * delta, p[1] + nk[1] * delta)
          k = j
          continue
        }
      } else if (sinA > 1.0) sinA = 1.0
      else if (sinA < -1.0) sinA = -1.0
      if (sinA * delta < 0) {  // concave corner
        add(p[0] + nk[0] * delta, p[1] + nk[1] * delta)
        out.add(longArrayOf(p[0], p[1]))
        add(p[0] + nj[0] * delta, p[1] + nj[1] * delta)
      } else {  // round join
        val a = atan2(sinA, nk[0] * nj[0] + nk[1] * nj[1])
        val count = max((stepsPerRad * abs(a)).roundToLong(), 1L)
        var x = nk[0]
        var y = nk[1]
        for (i in 0 until count) {
          add(p[0] + x * delta, p[1] + y * delta)
          val x2 = x
          x = x * cosStep - sinStep * y
          y = x2 * sinStep + y * cosStep
        }
        add(p[0] + nj[0] * delta, p[1] + nj[1] * delta)
      }
      k = j
    }
    return out
  }
}
