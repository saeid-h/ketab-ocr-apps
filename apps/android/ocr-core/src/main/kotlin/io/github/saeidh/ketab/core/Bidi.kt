// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/bidi.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core

/**
 * Reading order for mixed right-to-left / left-to-right text.
 *
 * The model reads a line left to right, so its output is in visual order. [logicalFromVisual] turns that back into
 * the order the text is read and stored in (Unicode bidi, UAX #9). [visualLabel] does the opposite and is used to
 * check candidates. Works on code points, like Python strings.
 */
object Bidi {
  private val MIRROR = mapOf(
    '('.code to ')'.code, ')'.code to '('.code, '['.code to ']'.code, ']'.code to '['.code,
    '{'.code to '}'.code, '}'.code to '{'.code, '<'.code to '>'.code, '>'.code to '<'.code,
    '«'.code to '»'.code, '»'.code to '«'.code, '‹'.code to '›'.code, '›'.code to '‹'.code,
  )
  private val BRACKETS = mapOf('('.code to ')'.code, '['.code to ']'.code, '{'.code to '}'.code)

  /** Visual (left-to-right) string -> logical reading order. */
  fun logicalFromVisual(visual: String): String {
    val v = visual.codePoints().toArray()
    if (!hasRtl(v)) return visual
    val candidates = listOf(islands(v, digitsJoin = true), reverseRuns(v), islands(v, digitsJoin = false))
    for (base in intArrayOf(1, 0)) {  // right-to-left paragraph first, then left-to-right
      for (candidate in candidates) {
        if (visualLabel(candidate, base).contentEquals(v)) return str(candidate)
      }
    }
    return str(candidates[0])
  }

  /** Logical text -> the left-to-right order it is displayed in (base 1 = right-to-left paragraph). */
  fun visualLabel(text: String, base: Int = 1): String = str(visualLabel(text.codePoints().toArray(), base))

  private fun visualLabel(text: IntArray, base: Int): IntArray {
    val levels = bidiLevels(text, base)
    return visualOrder(levels).map { i -> if (levels[i] % 2 != 0) MIRROR[text[i]] ?: text[i] else text[i] }
      .toIntArray()
  }

  /** The bidi class name Python's `unicodedata.bidirectional` gives ("ON" for unassigned code points). */
  fun bidiClass(cp: Int): String = when (Character.getDirectionality(cp)) {
    Character.DIRECTIONALITY_LEFT_TO_RIGHT -> "L"
    Character.DIRECTIONALITY_RIGHT_TO_LEFT -> "R"
    Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> "AL"
    Character.DIRECTIONALITY_EUROPEAN_NUMBER -> "EN"
    Character.DIRECTIONALITY_EUROPEAN_NUMBER_SEPARATOR -> "ES"
    Character.DIRECTIONALITY_EUROPEAN_NUMBER_TERMINATOR -> "ET"
    Character.DIRECTIONALITY_ARABIC_NUMBER -> "AN"
    Character.DIRECTIONALITY_COMMON_NUMBER_SEPARATOR -> "CS"
    Character.DIRECTIONALITY_NONSPACING_MARK -> "NSM"
    Character.DIRECTIONALITY_BOUNDARY_NEUTRAL -> "BN"
    Character.DIRECTIONALITY_PARAGRAPH_SEPARATOR -> "B"
    Character.DIRECTIONALITY_SEGMENT_SEPARATOR -> "S"
    Character.DIRECTIONALITY_WHITESPACE -> "WS"
    Character.DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING -> "LRE"
    Character.DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE -> "LRO"
    Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING -> "RLE"
    Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE -> "RLO"
    Character.DIRECTIONALITY_POP_DIRECTIONAL_FORMAT -> "PDF"
    Character.DIRECTIONALITY_LEFT_TO_RIGHT_ISOLATE -> "LRI"
    Character.DIRECTIONALITY_RIGHT_TO_LEFT_ISOLATE -> "RLI"
    Character.DIRECTIONALITY_FIRST_STRONG_ISOLATE -> "FSI"
    Character.DIRECTIONALITY_POP_DIRECTIONAL_ISOLATE -> "PDI"
    else -> "ON"
  }

  /** Embedding level per character, following the UAX #9 rules named in the comments. */
  fun bidiLevels(text: IntArray, base: Int = 1): IntArray {
    val n = text.size
    val types = Array(n) { bidiClass(text[it]) }
    val real = (0 until n).filter { types[it] != "BN" }  // X9: boundary neutrals (e.g. ZWNJ) are skipped
    val t = real.map { types[it] }.toMutableList()
    val sos = if (base % 2 != 0) "R" else "L"
    val embedding = sos

    for (k in t.indices) {  // W1
      if (t[k] == "NSM") t[k] = if (k > 0) t[k - 1] else sos
    }
    var last = sos
    for (k in t.indices) {  // W2
      val x = t[k]
      if (x == "R" || x == "L" || x == "AL") last = x
      else if (x == "EN" && last == "AL") t[k] = "AN"
    }
    for (k in t.indices) if (t[k] == "AL") t[k] = "R"  // W3
    for (k in 1 until t.size - 1) {  // W4
      if (t[k] == "ES" && t[k - 1] == "EN" && t[k + 1] == "EN") t[k] = "EN"
      else if (t[k] == "CS" && t[k - 1] == t[k + 1] && (t[k - 1] == "EN" || t[k - 1] == "AN")) t[k] = t[k - 1]
    }
    for ((start, end) in runs(t) { it == "ET" }) {  // W5
      if ((start > 0 && t[start - 1] == "EN") || (end < t.size && t[end] == "EN")) {
        for (k in start until end) t[k] = "EN"
      }
    }
    for (k in t.indices) if (t[k] == "ES" || t[k] == "ET" || t[k] == "CS") t[k] = "ON"  // W6
    last = sos
    for (k in t.indices) {  // W7
      val x = t[k]
      if (x == "R" || x == "L") last = x
      else if (x == "EN" && last == "L") t[k] = "L"
    }

    // N0: a bracket pair takes the direction of the text inside it
    val chars = real.map { text[it] }
    for ((open, close) in bracketPairs(chars, t).sortedWith(compareBy({ it.first }, { it.second }))) {
      val inside = (open + 1 until close).mapNotNull { strong(t[it]) }.toSet()
      if (inside.isEmpty()) continue
      val direction = if (embedding in inside) embedding else {
        (open - 1 downTo 0).firstNotNullOfOrNull { strong(t[it]) } ?: sos
      }
      t[open] = direction
      t[close] = direction
    }

    for ((start, end) in runs(t) { it == "B" || it == "S" || it == "WS" || it == "ON" }) {  // N1, N2
      val before = if (start > 0) asStrong(t[start - 1]) else sos
      val after = if (end < t.size) asStrong(t[end]) else sos
      val value = if (before == after) before else embedding
      for (k in start until end) t[k] = value
    }

    val resolved = t.map { x ->  // I1, I2
      if (base % 2 == 0) base + (if (x == "R") 1 else if (x == "AN" || x == "EN") 2 else 0)
      else base + (if (x == "L" || x == "EN" || x == "AN") 1 else 0)
    }
    val levels = IntArray(n) { base }
    for ((k, i) in real.withIndex()) levels[i] = resolved[k]
    for (i in 0 until n) {  // boundary neutrals take their neighbour's level
      if (types[i] == "BN") levels[i] = if (i > 0) levels[i - 1] else if (i + 1 < n) levels[i + 1] else base
    }
    var i = n - 1
    while (i >= 0 && (types[i] == "WS" || types[i] == "BN")) {  // L1: trailing white space goes to the base level
      levels[i] = base
      i--
    }
    return levels
  }

  /** L2: character indices in left-to-right display order. */
  fun visualOrder(levels: IntArray): IntArray {
    val order = IntArray(levels.size) { it }
    val odd = levels.filter { it % 2 != 0 }
    if (odd.isEmpty()) return order
    for (level in levels.max() downTo odd.min()) {
      for ((start, end) in runs(order.toList()) { levels[it] >= level }) {
        order.reverse(start, end)
      }
    }
    return order
  }

  private fun strong(x: String): String? = if (x == "R" || x == "EN" || x == "AN") "R" else if (x == "L") "L" else null

  /** N1: numbers count as right-to-left. */
  private fun asStrong(x: String): String = if (x == "R" || x == "EN" || x == "AN") "R" else x

  /** (start, end) of each maximal stretch of items passing [test]. */
  internal fun <T> runs(items: List<T>, test: (T) -> Boolean): List<Pair<Int, Int>> {
    val out = mutableListOf<Pair<Int, Int>>()
    var start = -1
    for ((k, item) in items.withIndex()) {
      if (test(item)) {
        if (start < 0) start = k
      } else if (start >= 0) {
        out.add(start to k)
        start = -1
      }
    }
    if (start >= 0) out.add(start to items.size)
    return out
  }

  private fun bracketPairs(chars: List<Int>, types: List<String>): List<Pair<Int, Int>> {
    val stack = mutableListOf<Pair<Int, Int>>()  // (expected closing bracket, position)
    val pairs = mutableListOf<Pair<Int, Int>>()
    for ((k, ch) in chars.withIndex()) {
      if (types[k] != "ON") continue
      val closing = BRACKETS[ch]
      if (closing != null) {
        if (stack.size < 63) stack.add(closing to k)
      } else if (ch in BRACKETS.values) {
        for (depth in stack.indices.reversed()) {
          if (stack[depth].first == ch) {
            pairs.add(stack[depth].second to k)
            while (stack.size > depth) stack.removeAt(stack.size - 1)
            break
          }
        }
      }
    }
    return pairs
  }

  private fun hasRtl(s: IntArray) = s.any { bidiClass(it) == "R" || bidiClass(it) == "AL" }

  /** Candidate: reverse the whole line, then restore the order of its left-to-right runs. */
  private fun reverseRuns(visual: IntArray): IntArray {
    val reversed = visual.reversedArray().map { MIRROR[it] ?: it }
    val levels = bidiLevels(reversed.toIntArray(), 1)
    val out = mutableListOf<Int>()
    var i = 0
    while (i < reversed.size) {
      if (levels[i] % 2 == 0) {
        var j = i
        while (j < reversed.size && levels[j] % 2 == 0) j++
        out += reversed.subList(i, j).reversed().map { MIRROR[it] ?: it }
        i = j
      } else {
        out.add(reversed[i])
        i++
      }
    }
    return out.toIntArray()
  }

  /**
   * Candidate: reverse the line but keep each left-to-right stretch (Latin words, numbers and the punctuation between
   * them) together and in its own order.
   */
  private fun islands(visual: IntArray, digitsJoin: Boolean): IntArray {
    fun kind(c: Int): String {
      val b = bidiClass(c)
      if (b == "L" || (digitsJoin && (b == "EN" || b == "AN"))) return "ltr"
      if (b == "R" || b == "AL") return "rtl"
      return if (b == "EN" || b == "AN") "digit" else "neutral"
    }

    val kinds = visual.map(::kind)
    val tokens = mutableListOf<IntArray>()
    var i = 0
    while (i < visual.size) {
      if (kinds[i] == "ltr" || kinds[i] == "digit") {
        val k = kinds[i]
        var j = i
        var last = i
        while (j < visual.size && kinds[j] != "rtl" && !((kinds[j] == "ltr" || kinds[j] == "digit") && kinds[j] != k)) {
          if (kinds[j] == k) last = j
          j++
        }
        // a stretch that opens a bracket also takes its closing bracket
        while (last + 1 < visual.size && visual[last + 1] in CLOSERS &&
          openBrackets(visual.copyOfRange(i, last + 1)) > 0
        ) {
          last++
        }
        tokens.add(visual.copyOfRange(i, last + 1))
        i = last + 1
      } else {
        tokens.add(intArrayOf(MIRROR[visual[i]] ?: visual[i]))
        i++
      }
    }
    return tokens.reversed().flatMap { it.asList() }.toIntArray()
  }

  private val CLOSERS = setOf(')'.code, ']'.code, '}'.code)

  private fun openBrackets(s: IntArray): Int =
    listOf('(' to ')', '[' to ']', '{' to '}').sumOf { (o, c) -> s.count { it == o.code } - s.count { it == c.code } }

  private fun str(cps: IntArray): String = String(cps, 0, cps.size)
}
