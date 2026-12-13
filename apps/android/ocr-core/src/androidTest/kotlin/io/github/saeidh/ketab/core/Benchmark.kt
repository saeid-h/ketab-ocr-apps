package io.github.saeidh.ketab.core

import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.util.EnumSet

/**
 * Where the time goes on a whole scanned page, and how the reader and line finder run on each execution provider
 * this ONNX Runtime build offers. Not a pass/fail test: run it on a device and read the log (tag KetabBench).
 *
 *     ./gradlew :ocr-core:connectedDebugAndroidTest \
 *       -Pandroid.testInstrumentationRunnerArguments.class=io.github.saeidh.ketab.core.Benchmark
 */
@RunWith(AndroidJUnit4::class)
class Benchmark {
  private val assets = InstrumentationRegistry.getInstrumentation().context.assets
  private fun bytes(path: String) = assets.open(path).use { it.readBytes() }
  private fun log(message: String) = Log.i("KetabBench", message)

  private inline fun <T> timed(label: String, block: () -> T): T {
    val start = SystemClock.elapsedRealtimeNanos()
    val result = block()
    log("%-28s %8.0f ms".format(label, (SystemClock.elapsedRealtimeNanos() - start) / 1e6))
    return result
  }

  private val providers: List<Pair<String, OrtSession.SessionOptions.() -> Unit>> = listOf(
    "cpu" to {},
    "xnnpack" to { addXnnpack(mapOf("intra_op_num_threads" to "4")) },
    "nnapi" to { addNnapi() },
    "nnapi-fp16" to { addNnapi(EnumSet.of(NNAPIFlags.USE_FP16)) },
    "nnapi-npu-only" to { addNnapi(EnumSet.of(NNAPIFlags.USE_FP16, NNAPIFlags.CPU_DISABLED)) },
  )

  @Test
  fun page() {
    val reader = bytes("models/v10.onnx")
    val lines = bytes("book/lines.onnx")
    val bitmap = BitmapFactory.decodeStream(assets.open("pages/kaveh_1921_no11_p3.jpg"))
    log("page ${bitmap.width}x${bitmap.height}, cores ${Runtime.getRuntime().availableProcessors()}")

    val cpu = KetabOcr(reader, lines)
    // the paper estimate's closing (a third of the page wide): OpenCV against EllipseMorph
    run {
      val g = Preprocess.toGray(bitmap)
      val k = maxOf(3, (minOf(g.rows(), g.cols()) / 3) or 1)
      val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k.toDouble(), k.toDouble()))
      repeat(2) {
        timed("close k=$k OpenCV") { Mat().also { Imgproc.morphologyEx(g, it, Imgproc.MORPH_CLOSE, kernel) } }
        timed("close k=$k EllipseMorph") { EllipseMorph.close(g, k) }
      }
    }
    // stage by stage, twice: the first run includes one-time warm-up
    var crops: List<Mat> = emptyList()
    for (round in 1..2) {
      log("-- stages, round $round")
      val gray = timed("toGray") { Preprocess.toGray(bitmap) }
      val contrast = timed("normalizeContrast") { Preprocess.normalizeContrast(gray) }
      timed("lineFinder.detect") { cpu.detectLines(contrast) }
      crops = timed("lineCrops (incl. finder)") { cpu.crops(gray) }
      timed("scaleToHeight x${crops.size}") { crops.forEach { Preprocess.scaleToHeight(it, cpu.lineHeight) } }
      timed("reader x${crops.size}") { cpu.recognize(crops, crop = false) }
      timed("whole read()") { cpu.read(bitmap) }
    }
    cpu.close()

    // the two models on each execution provider
    val gray = Preprocess.toGray(bitmap)
    val contrast = Preprocess.normalizeContrast(gray)
    for ((name, configure) in providers) {
      val ocr = try {
        timed("$name: create sessions") { KetabOcr(reader, lines, configure = configure) }
      } catch (e: Exception) {
        log("$name: not available (${e.message?.lineSequence()?.first()})"); continue
      }
      ocr.use {
        try {
          it.recognize(crops.take(2), crop = false)  // warm-up
          it.detectLines(contrast)
          val text = timed("$name: reader x${crops.size}") { it.recognize(crops, crop = false) }
          timed("$name: lineFinder") { it.detectLines(contrast) }
          log("$name: first line ${text.firstOrNull()?.text?.take(40)}")
        } catch (e: Exception) {  // a provider that can't run a model here (e.g. NNAPI on an emulator) is only reported
          log("$name: failed (${e.message?.lineSequence()?.first()})")
        }
      }
    }
  }
}
