package io.github.saeidh.ketab.core.book

import org.junit.Assert.assertEquals
import org.junit.Test

/** The reading order of side-by-side lines: ketab-ocr 1.8.1's own cases (tests/book/test_rules.py). */
class RulesTest {
  private fun order(boxes: List<Box>, texts: List<String>, code: List<Int> = emptyList()) =
    Rules.layout(boxes, texts, 1000.0, 1400.0, code.associateWith { Role.CODE }, emptyList()).order

  private fun b(vararg v: Int): Box = DoubleArray(4) { v[it].toDouble() }

  @Test
  fun halvesOnOneRowReadRightFirst() {
    val boxes = listOf(
      b(100, 100, 900, 124), b(550, 151, 850, 175), b(150, 150, 450, 174), b(100, 200, 900, 224),
    )
    val texts = listOf("سطر اول نثر", "نیمهٔ راست", "نیمهٔ چپ", "سطر بعد")
    assertEquals(listOf(0, 1, 2, 3), order(boxes, texts))
  }

  @Test
  fun twoColumnsUnderASpanningLine() {
    val boxes = listOf(
      b(100, 100, 900, 124), b(550, 151, 900, 175), b(100, 150, 450, 174), b(550, 201, 900, 225),
      b(100, 200, 450, 224), b(550, 251, 900, 275), b(100, 250, 450, 274), b(550, 301, 900, 325),
      b(100, 300, 450, 324), b(550, 351, 900, 375), b(100, 350, 450, 374), b(550, 401, 900, 425),
      b(100, 400, 450, 424), b(550, 451, 900, 475), b(100, 450, 450, 474),
    )
    val texts = listOf("عنوان سرتاسری", "این کتاب", "در سال", "چاپ شد و", "به دست", "خوانندگان", "رسید که", "و بعد", "از آن", "نیز", "بارها", "دوباره", "به چاپ", "رسید تا", "امروز")
    assertEquals(listOf(0, 1, 3, 5, 7, 9, 11, 13, 2, 4, 6, 8, 10, 12, 14), order(boxes, texts))
  }

  @Test
  fun codeKeepsItsOrder() {
    val boxes = listOf(
      b(100, 100, 900, 124), b(100, 150, 400, 174), b(600, 151, 900, 175), b(100, 200, 900, 224),
    )
    val texts = listOf("سطر اول نثر", "x = load(path)", "# cached", "سطر بعد")
    assertEquals(listOf(0, 1, 2, 3), order(boxes, texts, listOf(1, 2)))
  }

  @Test
  fun latinRowKeepsItsOrder() {
    val boxes = listOf(
      b(100, 100, 900, 124), b(100, 150, 400, 174), b(600, 151, 900, 175), b(100, 200, 900, 224),
    )
    val texts = listOf("سطر اول نثر", "Golestan,", "Saadi", "سطر بعد")
    assertEquals(listOf(0, 1, 2, 3), order(boxes, texts))
  }

  @Test
  fun labelBesideAFormula() {
    val boxes = listOf(
      b(100, 100, 900, 124), b(100, 150, 400, 174), b(600, 151, 900, 175), b(100, 200, 900, 224),
    )
    val texts = listOf("سطر اول نثر", "2*2 = 4", "مثال :", "سطر بعد")
    assertEquals(listOf(0, 2, 1, 3), order(boxes, texts))
  }

  @Test
  fun equationNumber() {
    val boxes = listOf(
      b(100, 100, 900, 124), b(100, 150, 400, 174), b(600, 151, 900, 175), b(100, 200, 900, 224),
    )
    val texts = listOf("سطر اول نثر", "E = mc2", "(۵-۳)", "سطر بعد")
    assertEquals(listOf(0, 2, 1, 3), order(boxes, texts))
  }
}
