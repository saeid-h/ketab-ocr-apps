// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.
using System.Text;

namespace Ketab.Core;

public static class Ctc
{
  /// <summary>
  /// Greedy CTC decoding (class 0 is the blank) of <paramref name="frames"/> x <paramref name="classes"/>
  /// log-probabilities starting at <paramref name="offset"/> -> the left-to-right string and each letter's peak
  /// probability.
  /// </summary>
  public static (string Text, List<float> Confidences) Decode(
    ReadOnlySpan<float> logprobs, int offset, int frames, int classes, IReadOnlyList<string> alphabet)
  {
    var chars = new StringBuilder();
    var confidences = new List<float>();
    var previous = 0;
    for (var t = 0; t < frames; t++)
    {
      var row = offset + t * classes;
      var best = 0;
      for (var c = 1; c < classes; c++) if (logprobs[row + c] > logprobs[row + best]) best = c;  // first maximum
      var p = MathF.Exp(logprobs[row + best]);
      if (best != 0 && best != previous)
      {
        chars.Append(alphabet[best - 1]);
        confidences.Add(p);
      }
      else if (best != 0)
      {
        confidences[^1] = Math.Max(confidences[^1], p);
      }
      previous = best;
    }
    return (chars.ToString(), confidences);
  }
}
