// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core

import kotlin.math.exp

object Ctc {
  /**
   * Greedy CTC decoding (class 0 is the blank) of [frames] x [classes] log-probabilities starting at [offset] in
   * [logprobs] -> the left-to-right string and each letter's peak probability.
   */
  fun decode(
    logprobs: FloatArray, offset: Int, frames: Int, classes: Int, alphabet: List<String>,
  ): Pair<String, List<Float>> {
    val chars = StringBuilder()
    val confidences = mutableListOf<Float>()
    var previous = 0
    for (t in 0 until frames) {
      val row = offset + t * classes
      var best = 0
      for (c in 1 until classes) if (logprobs[row + c] > logprobs[row + best]) best = c  // first maximum, as argmax
      val p = exp(logprobs[row + best])
      if (best != 0 && best != previous) {
        chars.append(alphabet[best - 1])
        confidences.add(p)
      } else if (best != 0) {
        confidences[confidences.size - 1] = maxOf(confidences.last(), p)
      }
      previous = best
    }
    return chars.toString() to confidences
  }
}
