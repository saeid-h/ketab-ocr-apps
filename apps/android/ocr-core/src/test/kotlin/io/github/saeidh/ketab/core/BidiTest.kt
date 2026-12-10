package io.github.saeidh.ketab.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class BidiTest {
  // the cases of upstream/ketab-ocr/tests/test_bidi.py
  private val roundTrip = listOf(
    "کتاب خواندن بهترین راه برای یادگیری است.",
    "این کتاب در سال ۱۴۰۲ چاپ شد.",
    "قیمت: 250,000 تومان",
    "نسخهٔ Python 3.12 (جدید) آمد.",
    "می‌خواهم «کتاب» را بخوانم",
  )

  @Test
  fun roundTrip() {
    for (text in roundTrip) assertEquals(text, Bidi.logicalFromVisual(Bidi.visualLabel(text)))
  }

  @Test
  fun leftToRightTextIsUnchanged() {
    assertEquals("Hello 123", Bidi.logicalFromVisual("Hello 123"))
  }

  /** Every visual string the Python reference decoded on samples/ turns into the reference's logical text. */
  @Test
  fun matchesPythonReference() {
    val reference = JSONObject(javaClass.getResource("/reference.json")!!.readText()).getJSONObject("images")
    var checked = 0
    for (name in reference.keys()) {
      for (mode in listOf("plain", "finder")) {
        val r = reference.getJSONObject(name).getJSONObject(mode)
        val text = r.getString("visual").split("\n").joinToString("\n") { Bidi.logicalFromVisual(it).trim() }
        assertEquals("$name ($mode)", r.getString("text"), text)
        checked++
      }
    }
    assert(checked >= 30) { "only $checked reference strings found" }
  }
}
