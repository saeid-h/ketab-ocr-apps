package io.github.saeidh.ketab.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class LinesTest {
  /** A page of [lines] text rows, each [height] rows tall with [gap] blank rows between them. */
  private fun page(lines: Int, height: Int = 20, gap: Int = 10, width: Int = 200): Mask {
    val mask = Mask(lines * (height + gap) + gap, width)
    for (l in 0 until lines) {
      val top = gap + l * (height + gap)
      for (y in top until top + height) for (x in 20 until 180) mask[y, x] = true
    }
    return mask
  }

  @Test
  fun bandsFindEachLine() {
    val bands = Lines.textBands(page(3))
    assertEquals(3, bands.size)
    assertArrayEquals(intArrayOf(10, 30), bands[0])
    assertArrayEquals(intArrayOf(70, 90), bands[2])
  }

  @Test
  fun dotsJoinTheirLine() {
    val mask = page(1)
    for (x in 50..60) mask[5, x] = true  // a dot five rows above the line
    assertArrayEquals(intArrayOf(5, 30), Lines.textBands(mask).single())
  }

  @Test
  fun finderRowsSplitTouchingLines() {
    val mask = Mask(40, 200)
    for (y in 0 until 40) for (x in 20 until 180) mask[y, x] = true  // two lines whose ink touches
    val rows = Lines.finderRows(listOf(Box(20.0, 0.0, 180.0, 21.0), Box(20.0, 19.0, 180.0, 40.0)), mask)
    assertEquals(2, rows.size)
    assertEquals(rows[0][1], rows[1][0])
  }

  @Test
  fun numpyPercentileAndPythonRound() {
    val pixels = ByteArray(5) { (it * 10).toByte() }  // 0, 10, 20, 30, 40
    val hist = histogram(pixels)
    assertEquals(0.4, percentile(hist, 5, 1.0), 1e-9)
    assertEquals(39.6, percentile(hist, 5, 99.0), 1e-9)
    assertEquals(2, pyRound(2.5))
    assertEquals(4, pyRound(3.5))
  }

  @Test
  fun ctcCollapsesRepeatsAndBlanks() {
    val alphabet = listOf("a", "b")
    val ln = { p: Float -> kotlin.math.ln(p) }
    // frames: a a blank a b  -> "aab"
    val frames = listOf(1, 1, 0, 1, 2)
    val logprobs = FloatArray(frames.size * 3) { ln(0.05f) }
    frames.forEachIndexed { t, c -> logprobs[t * 3 + c] = ln(0.9f) }
    assertEquals("aab", Ctc.decode(logprobs, 0, frames.size, 3, alphabet).first)
  }

  @Test
  fun clipperGrowsARectangleByTheDistance() {
    val out = Clipper.offsetRound(listOf(longArrayOf(0, 0), longArrayOf(10, 0), longArrayOf(10, 4), longArrayOf(0, 4)), 2.0)
    assertEquals(-2L, out.minOf { it[0] })
    assertEquals(12L, out.maxOf { it[0] })
    assertEquals(-2L, out.minOf { it[1] })
    assertEquals(6L, out.maxOf { it[1] })
  }
}
