package io.github.saeidh.ketab.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.FloatBuffer
import java.util.EnumSet

/**
 * Can a phone run the book layout model (RT-DETRv2, 172 MB)? Times one page on each execution provider. Needs the
 * model pushed first (skipped otherwise):
 *
 *     adb push models/.cache/book/layout.onnx /sdcard/Android/data/io.github.saeidh.ketab.core.test/files/
 */
@RunWith(AndroidJUnit4::class)
class LayoutBench {
  private fun log(message: String) = Log.i("KetabBench", message)

  @Test
  fun layout() {
    val file = File(InstrumentationRegistry.getInstrumentation().context.getExternalFilesDir(null), "layout.onnx")
    assumeTrue("push layout.onnx first", file.exists())
    val env = OrtEnvironment.getEnvironment()
    val providers: List<Pair<String, OrtSession.SessionOptions.() -> Unit>> = listOf(
      "cpu" to {},
      "xnnpack" to { addXnnpack(mapOf("intra_op_num_threads" to "4")) },
      "nnapi" to { addNnapi() },
      "nnapi-fp16" to { addNnapi(EnumSet.of(NNAPIFlags.USE_FP16)) },
    )
    val x = FloatArray(3 * 640 * 640) { ((it * 7919) % 255) / 255f }
    for ((name, configure) in providers) {
      try {
        var start = SystemClock.elapsedRealtime()
        val session = env.createSession(file.path, OrtSession.SessionOptions().apply(configure))
        log("layout $name: load ${SystemClock.elapsedRealtime() - start} ms, native heap ${Debug.getNativeHeapAllocatedSize() shr 20} MB")
        session.use { s ->
          repeat(3) { round ->
            start = SystemClock.elapsedRealtime()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(1, 3, 640, 640)).use { t ->
              s.run(mapOf("image" to t)).use { }
            }
            log("layout $name: run $round ${SystemClock.elapsedRealtime() - start} ms")
          }
        }
      } catch (e: Exception) {
        log("layout $name: failed ${e.message?.lineSequence()?.first()}")
      }
    }
  }
}
