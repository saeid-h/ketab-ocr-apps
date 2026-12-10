package io.github.saeidh.ketab.core

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.random.Random

/** EllipseMorph.close must give exactly OpenCV's MORPH_CLOSE with its elliptic kernel, pixel for pixel. */
@RunWith(AndroidJUnit4::class)
class EllipseMorphTest {
  init {
    check(OpenCVLoader.initLocal())
  }

  private fun opencv(src: Mat, k: Int): ByteArray {
    val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k.toDouble(), k.toDouble()))
    val out = Mat().also { Imgproc.morphologyEx(src, it, Imgproc.MORPH_CLOSE, kernel) }
    return ByteArray(src.rows() * src.cols()).also { out.get(0, 0, it) }
  }

  private fun ours(src: Mat, k: Int) = ByteArray(src.rows() * src.cols()).also { EllipseMorph.close(src, k).get(0, 0, it) }

  private fun noise(h: Int, w: Int, seed: Int): Mat {
    val random = Random(seed)
    // text-like: mostly paper with dark marks, plus some smooth shading
    val px = ByteArray(h * w) { i ->
      val shade = 200 + 40 * (i % w) / w
      (if (random.nextInt(10) == 0) random.nextInt(0, 120) else shade - random.nextInt(0, 15)).toByte()
    }
    return Mat(h, w, CvType.CV_8UC1).also { it.put(0, 0, px) }
  }

  @Test
  fun randomImagesMatchOpenCv() {
    var seed = 0
    for ((h, w) in listOf(1 to 1, 7 to 3, 40 to 90, 97 to 61, 200 to 333, 301 to 180)) {
      for (k in listOf(1, 3, 5, 9, 33, 61, 101, 201, 401)) {
        val src = noise(h, w, seed++)
        assertArrayEquals("h=$h w=$w k=$k", opencv(src, k), ours(src, k))
      }
    }
  }

  @Test
  fun scannedPageMatchesOpenCv() {
    val assets = InstrumentationRegistry.getInstrumentation().context.assets
    val gray = Preprocess.toGray(assets.open("pages/kaveh_1921_no11_p3.jpg").use(BitmapFactory::decodeStream))
    val k = maxOf(3, (minOf(gray.rows(), gray.cols()) / 3) or 1)  // the paper estimate's kernel
    assertArrayEquals("k=$k", opencv(gray, k), ours(gray, k))
    val inverted = Mat().also { Core.bitwise_not(gray, it) }
    assertArrayEquals("inverted, k=$k", opencv(inverted, k), ours(inverted, k))
  }
}
