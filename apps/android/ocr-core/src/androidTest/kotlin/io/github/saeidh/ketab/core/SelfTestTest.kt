package io.github.saeidh.ketab.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A model update's self-test ([selfTestCer]) on the device: the bundled reader passes it, wrong texts fail it. */
@RunWith(AndroidJUnit4::class)
class SelfTestTest {
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val assets = instrumentation.context.assets
  private fun bytes(path: String) = assets.open(path).use { it.readBytes() }

  private fun lines(vararg pairs: Pair<String, String>) = pairs.map { (name, text) ->
    val file = File(instrumentation.targetContext.cacheDir, name)
    file.writeBytes(bytes("lines/$name"))
    file to text
  }

  private val truth = org.json.JSONObject(bytes("ground_truth.json").decodeToString())
  private val names = listOf("synth_digits.png", "synth_zwnj.png", "upstream_example_3.png")

  @Test
  fun theBundledReaderPassesAndWrongTextFails() {
    val good = SelfTest(0.05, lines(*names.map { it to truth.getString("lines/$it") }.toTypedArray()))
    val cer = selfTestCer(bytes("models/v10.onnx"), bytes("book/lines.onnx"), good)
    assertTrue("CER $cer", cer <= 0.05)
    val bad = SelfTest(0.05, lines(*names.map { it to "متنی کاملاً دیگر که در تصویر نیست" }.toTypedArray()))
    assertTrue(selfTestCer(bytes("models/v10.onnx"), bytes("book/lines.onnx"), bad) > 0.05)
  }
}
