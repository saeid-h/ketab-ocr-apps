package io.github.saeidh.ketab.core

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.core.Mat
import kotlin.math.abs

/**
 * The Kotlin port against the Python reference (samples/expected/reference.json and samples/golden/, written by
 * `uv run scripts/make_golden.py`): every step of every sample image, on a real device with the same OpenCV and ONNX
 * Runtime versions. All differences are collected and reported together.
 */
@RunWith(AndroidJUnit4::class)
class GoldenTest {
  companion object {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private lateinit var withFinder: KetabOcr
    private lateinit var plain: KetabOcr
    private lateinit var reference: JSONObject

    private fun bytes(path: String) = assets.open(path).use { it.readBytes() }

    @BeforeClass
    @JvmStatic
    fun load() {
      withFinder = KetabOcr(bytes("models/v10.onnx"), bytes("book/lines.onnx"))
      plain = KetabOcr(bytes("models/v10.onnx"), null)
      reference = JSONObject(String(bytes("expected/reference.json"))).getJSONObject("images")
    }

    @AfterClass
    @JvmStatic
    fun close() {
      withFinder.close()
      plain.close()
    }
  }

  private fun gray(path: String): Mat = Preprocess.toGray(assets.open(path).use(BitmapFactory::decodeStream))

  private fun names() = reference.keys().asSequence().toList().sorted()

  private fun stem(name: String) = name.substringAfter("/").substringBeforeLast(".")

  private fun check(failures: List<String>) = assertTrue(failures.joinToString("\n", "\n"), failures.isEmpty())

  @Test
  fun contrastMatchesPython() {
    val failures = mutableListOf<String>()
    for (name in names()) {
      val g = gray(name)
      for ((file, gentle) in listOf("contrast.png" to false, "contrast_gentle.png" to true)) {
        val expected = gray("golden/${stem(name)}/$file")
        val diff = Preprocess.meanAbsDiff(Preprocess.normalizeContrast(g, gentle), expected)
        if (diff > 0.5) failures.add("$name $file: mean difference $diff")
      }
    }
    check(failures)
  }

  @Test
  fun lineFinderBoxesMatchPython() {
    val failures = mutableListOf<String>()
    for (name in names()) {
      val expected = reference.getJSONObject(name).getJSONArray("finder_boxes").let { a ->
        List(a.length()) { i -> a.getJSONArray(i).let { b -> DoubleArray(4) { b.getDouble(it) } } }
      }.sortedWith(compareBy({ it[1] }, { it[0] }))
      val actual = withFinder.detectLines(Preprocess.normalizeContrast(gray(name)))
        .map { doubleArrayOf(it.x0, it.y0, it.x1, it.y1) }.sortedWith(compareBy({ it[1] }, { it[0] }))
      if (expected.size != actual.size) {
        failures.add("$name: ${actual.size} boxes, Python ${expected.size}")
        continue
      }
      for ((e, a) in expected.zip(actual)) {
        if ((0 until 4).any { abs(e[it] - a[it]) > 3 }) failures.add("$name: box ${a.toList()} vs Python ${e.toList()}")
      }
    }
    check(failures)
  }

  @Test
  fun lineCropsMatchPython() {
    val failures = mutableListOf<String>()
    for (name in names()) {
      val crops = withFinder.crops(gray(name))
      val expected = assets.list("golden/${stem(name)}")!!.filter { it.startsWith("crop_") }.sorted()
      if (crops.size != expected.size) {
        failures.add("$name: ${crops.size} crops, Python ${expected.size}")
        continue
      }
      for ((crop, file) in crops.zip(expected)) {
        val e = gray("golden/${stem(name)}/$file")
        if (abs(crop.rows() - e.rows()) > 2 || abs(crop.cols() - e.cols()) > 2) {
          failures.add("$name $file: ${crop.cols()}x${crop.rows()} vs Python ${e.cols()}x${e.rows()}")
        }
      }
    }
    check(failures)
  }

  @Test
  fun textMatchesPython() {
    val failures = mutableListOf<String>()
    for (name in names()) {
      for ((mode, ocr) in listOf("finder" to withFinder, "plain" to plain)) {
        val expected = reference.getJSONObject(name).getJSONObject(mode).getString("text")
        val actual = ocr.recognize(listOf(gray(name)))[0].text
        if (actual != expected) failures.add("$name ($mode):\n  got      $actual\n  expected $expected")
      }
    }
    check(failures)
  }
}
