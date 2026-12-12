package io.github.saeidh.ketab.core

import android.graphics.BitmapFactory

/** The mean character error rate of a reader (with its line finder) on the self-test lines: a model update's check. */
fun selfTestCer(reader: ByteArray, lines: ByteArray, test: SelfTest): Double =
  KetabOcr(reader, lines).use { ocr ->
    test.lines.map { (image, text) ->
      val bitmap = BitmapFactory.decodeFile(image.path) ?: error("cannot read ${image.name}")
      ModelUpdates.cer(ocr.read(bitmap).text, text)
    }.average()
  }
