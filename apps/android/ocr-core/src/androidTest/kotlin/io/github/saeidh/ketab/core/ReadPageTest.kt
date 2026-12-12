package io.github.saeidh.ketab.core

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The app's whole-page path ([KetabOcr.readPage]) finds and reads the lines of a full newspaper page. */
@RunWith(AndroidJUnit4::class)
class ReadPageTest {
  private val assets = InstrumentationRegistry.getInstrumentation().context.assets
  private fun bytes(path: String) = assets.open(path).use { it.readBytes() }

  @Test
  fun wholePageHasLines() {
    KetabOcr(bytes("models/v10.onnx"), bytes("book/lines.onnx")).use { ocr ->
      for (name in listOf("pages/kaveh_1921_no11_p2.jpg", "pages/kaveh_1921_no11_p3.jpg")) {
        val bitmap = assets.open(name).use(BitmapFactory::decodeStream)
        val lines = ocr.readPage(bitmap)
        Log.i("ReadPage", "$name ${bitmap.width}x${bitmap.height} config=${bitmap.config}: ${lines.size} lines\n" + lines.take(8).joinToString("\n") { it.recognition.text })
        assertTrue("$name: ${lines.size} lines", lines.size > 50)
      }
    }
  }
}
