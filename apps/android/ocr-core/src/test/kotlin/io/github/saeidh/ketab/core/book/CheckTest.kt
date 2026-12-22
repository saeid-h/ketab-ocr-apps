package io.github.saeidh.ketab.core.book

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The Check step on a saved page: which lines it shows, and what a correction changes. */
class CheckTest {
  private fun line(text: String, visual: String, confidence: Double?, role: Role = Role.BODY) =
    Line(intArrayOf(0, 0, 100, 20), text, visual, role, confidence = confidence)

  @Test
  fun unsureLinesAreShownInOrderAndCorrectionsKept() {
    val dir = Files.createTempDirectory("check").toFile()
    val lines = listOf(
      line("کتاب ۱۲", "۱۲ باتک", 0.99), line("گلستن", "نتسلگ", 0.5), line("سر صفحه", "هحفص رس", 0.4, Role.HEADER),
      line("بوستان", "ناتسوب", 0.7), line("old", "old", null),
    )
    File(dir, "pages").mkdirs()
    val saved = Page("book_p0001", 100, 100, lines, listOf(2, 0, 3, 1, 4), emptyList(), emptyList())
    File(dir, "pages/book_p0001.json").writeText(saved.toJson().toString())
    val job = BookJob(dir)
    assertEquals(listOf(3, 1), job.unsure(0))
    job.check(0, 1, "گلستان ۱۲")
    assertEquals(listOf(3), job.unsure(0))
    job.check(0, 3, "بوستان")
    val page = job.load(0)
    assertEquals("گلستان ۱۲", page.lines[1].text)
    assertEquals("۱۲ ناتسلگ", page.lines[1].visual)
    assertEquals("ناتسوب", page.lines[3].visual)
    assertEquals(0.5, page.lines[1].confidence!!, 0.0)
    assertFalse(page.lines.any { it.unsure })
    dir.deleteRecursively()
  }
}
