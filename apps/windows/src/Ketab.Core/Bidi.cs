// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/bidi.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.
using System.Text;

namespace Ketab.Core;

/// <summary>
/// Reading order for mixed right-to-left / left-to-right text.
///
/// The model reads a line left to right, so its output is in visual order. <see cref="LogicalFromVisual"/> turns that
/// back into the order the text is read and stored in (Unicode bidi, UAX #9). <see cref="VisualLabel(string,int)"/>
/// does the opposite and is used to check candidates. Works on code points, like Python strings.
/// </summary>
public static class Bidi
{
  private static readonly Dictionary<int, int> Mirror = new()
  {
    ['('] = ')', [')'] = '(', ['['] = ']', [']'] = '[', ['{'] = '}', ['}'] = '{', ['<'] = '>', ['>'] = '<',
    ['«'] = '»', ['»'] = '«', ['‹'] = '›', ['›'] = '‹',
  };

  private static readonly Dictionary<int, int> Brackets = new() { ['('] = ')', ['['] = ']', ['{'] = '}' };
  private static readonly HashSet<int> Closers = [')', ']', '}'];

  private static int Mirrored(int c) => Mirror.TryGetValue(c, out var m) ? m : c;

  /// <summary>Visual (left-to-right) string -> logical reading order.</summary>
  public static string LogicalFromVisual(string visual)
  {
    var v = CodePoints(visual);
    if (!HasRtl(v)) return visual;
    int[][] candidates = [Islands(v, digitsJoin: true), ReverseRuns(v), Islands(v, digitsJoin: false)];
    foreach (var @base in new[] { 1, 0 })  // right-to-left paragraph first, then left-to-right
    {
      foreach (var candidate in candidates)
      {
        if (VisualLabel(candidate, @base).AsSpan().SequenceEqual(v)) return Str(candidate);
      }
    }
    return Str(candidates[0]);
  }

  /// <summary>Logical text -> the left-to-right order it is displayed in (base 1 = right-to-left paragraph).</summary>
  public static string VisualLabel(string text, int @base = 1) => Str(VisualLabel(CodePoints(text), @base));

  private static int[] VisualLabel(int[] text, int @base)
  {
    var levels = BidiLevels(text, @base);
    return VisualOrder(levels).Select(i => levels[i] % 2 != 0 ? Mirrored(text[i]) : text[i]).ToArray();
  }

  /// <summary>The bidi class name Python's <c>unicodedata.bidirectional</c> gives ("ON" for unassigned code points).</summary>
  public static string BidiClass(int cp)
  {
    var i = Array.BinarySearch(BidiTable.Starts, cp);
    if (i < 0) i = ~i - 1;
    return BidiTable.Names[BidiTable.Kinds[i]];
  }

  /// <summary>Embedding level per character, following the UAX #9 rules named in the comments.</summary>
  public static int[] BidiLevels(int[] text, int @base = 1)
  {
    var n = text.Length;
    var types = text.Select(BidiClass).ToArray();
    var real = Enumerable.Range(0, n).Where(i => types[i] != "BN").ToList();  // X9: boundary neutrals are skipped
    var t = real.Select(i => types[i]).ToList();
    var sos = @base % 2 != 0 ? "R" : "L";
    var embedding = sos;

    for (var k = 0; k < t.Count; k++)  // W1
    {
      if (t[k] == "NSM") t[k] = k > 0 ? t[k - 1] : sos;
    }
    var last = sos;
    for (var k = 0; k < t.Count; k++)  // W2
    {
      var x = t[k];
      if (x is "R" or "L" or "AL") last = x;
      else if (x == "EN" && last == "AL") t[k] = "AN";
    }
    for (var k = 0; k < t.Count; k++) if (t[k] == "AL") t[k] = "R";  // W3
    for (var k = 1; k < t.Count - 1; k++)  // W4
    {
      if (t[k] == "ES" && t[k - 1] == "EN" && t[k + 1] == "EN") t[k] = "EN";
      else if (t[k] == "CS" && t[k - 1] == t[k + 1] && t[k - 1] is "EN" or "AN") t[k] = t[k - 1];
    }
    foreach (var (start, end) in Numerics.Runs(t, x => x == "ET"))  // W5
    {
      if ((start > 0 && t[start - 1] == "EN") || (end < t.Count && t[end] == "EN"))
      {
        for (var k = start; k < end; k++) t[k] = "EN";
      }
    }
    for (var k = 0; k < t.Count; k++) if (t[k] is "ES" or "ET" or "CS") t[k] = "ON";  // W6
    last = sos;
    for (var k = 0; k < t.Count; k++)  // W7
    {
      var x = t[k];
      if (x is "R" or "L") last = x;
      else if (x == "EN" && last == "L") t[k] = "L";
    }

    // N0: a bracket pair takes the direction of the text inside it
    var chars = real.Select(i => text[i]).ToList();
    foreach (var (open, close) in BracketPairs(chars, t).OrderBy(p => p.Open).ThenBy(p => p.Close))
    {
      var inside = new HashSet<string>();
      for (var k = open + 1; k < close; k++) if (Strong(t[k]) is { } s) inside.Add(s);
      if (inside.Count == 0) continue;
      var direction = embedding;
      if (!inside.Contains(embedding))
      {
        direction = sos;
        for (var k = open - 1; k >= 0; k--)
        {
          if (Strong(t[k]) is { } s)
          {
            direction = s;
            break;
          }
        }
      }
      t[open] = direction;
      t[close] = direction;
    }

    foreach (var (start, end) in Numerics.Runs(t, x => x is "B" or "S" or "WS" or "ON"))  // N1, N2
    {
      var before = start > 0 ? AsStrong(t[start - 1]) : sos;
      var after = end < t.Count ? AsStrong(t[end]) : sos;
      var value = before == after ? before : embedding;
      for (var k = start; k < end; k++) t[k] = value;
    }

    var resolved = t.Select(x => @base % 2 == 0  // I1, I2
      ? @base + (x == "R" ? 1 : x is "AN" or "EN" ? 2 : 0)
      : @base + (x is "L" or "EN" or "AN" ? 1 : 0)).ToList();
    var levels = Enumerable.Repeat(@base, n).ToArray();
    for (var k = 0; k < real.Count; k++) levels[real[k]] = resolved[k];
    for (var i = 0; i < n; i++)  // boundary neutrals take their neighbour's level
    {
      if (types[i] == "BN") levels[i] = i > 0 ? levels[i - 1] : i + 1 < n ? levels[i + 1] : @base;
    }
    for (var i = n - 1; i >= 0 && types[i] is "WS" or "BN"; i--) levels[i] = @base;  // L1: trailing white space
    return levels;
  }

  /// <summary>L2: character indices in left-to-right display order.</summary>
  public static int[] VisualOrder(int[] levels)
  {
    var order = Enumerable.Range(0, levels.Length).ToArray();
    var odd = levels.Where(l => l % 2 != 0).ToList();
    if (odd.Count == 0) return order;
    for (var level = levels.Max(); level >= odd.Min(); level--)
    {
      foreach (var (start, end) in Numerics.Runs(order, i => levels[i] >= level)) Array.Reverse(order, start, end - start);
    }
    return order;
  }

  private static string? Strong(string x) => x is "R" or "EN" or "AN" ? "R" : x == "L" ? "L" : null;

  /// <summary>N1: numbers count as right-to-left.</summary>
  private static string AsStrong(string x) => x is "R" or "EN" or "AN" ? "R" : x;

  private static List<(int Open, int Close)> BracketPairs(List<int> chars, List<string> types)
  {
    var stack = new List<(int Closing, int Position)>();
    var pairs = new List<(int, int)>();
    for (var k = 0; k < chars.Count; k++)
    {
      if (types[k] != "ON") continue;
      var ch = chars[k];
      if (Brackets.TryGetValue(ch, out var closing))
      {
        if (stack.Count < 63) stack.Add((closing, k));
      }
      else if (Brackets.ContainsValue(ch))
      {
        for (var depth = stack.Count - 1; depth >= 0; depth--)
        {
          if (stack[depth].Closing == ch)
          {
            pairs.Add((stack[depth].Position, k));
            stack.RemoveRange(depth, stack.Count - depth);
            break;
          }
        }
      }
    }
    return pairs;
  }

  private static bool HasRtl(int[] s) => s.Any(c => BidiClass(c) is "R" or "AL");

  /// <summary>Candidate: reverse the whole line, then restore the order of its left-to-right runs.</summary>
  private static int[] ReverseRuns(int[] visual)
  {
    var reversed = visual.Reverse().Select(Mirrored).ToArray();
    var levels = BidiLevels(reversed, 1);
    var output = new List<int>();
    var i = 0;
    while (i < reversed.Length)
    {
      if (levels[i] % 2 == 0)
      {
        var j = i;
        while (j < reversed.Length && levels[j] % 2 == 0) j++;
        output.AddRange(reversed[i..j].Reverse().Select(Mirrored));
        i = j;
      }
      else
      {
        output.Add(reversed[i]);
        i++;
      }
    }
    return output.ToArray();
  }

  /// <summary>
  /// Candidate: reverse the line but keep each left-to-right stretch (Latin words, numbers and the punctuation between
  /// them) together and in its own order.
  /// </summary>
  private static int[] Islands(int[] visual, bool digitsJoin)
  {
    string Kind(int c)
    {
      var b = BidiClass(c);
      if (b == "L" || (digitsJoin && b is "EN" or "AN")) return "ltr";
      if (b is "R" or "AL") return "rtl";
      return b is "EN" or "AN" ? "digit" : "neutral";
    }

    var kinds = visual.Select(Kind).ToArray();
    var tokens = new List<int[]>();
    var i = 0;
    while (i < visual.Length)
    {
      if (kinds[i] is "ltr" or "digit")
      {
        var k = kinds[i];
        var j = i;
        var last = i;
        while (j < visual.Length && kinds[j] != "rtl" && !(kinds[j] is "ltr" or "digit" && kinds[j] != k))
        {
          if (kinds[j] == k) last = j;
          j++;
        }
        // a stretch that opens a bracket also takes its closing bracket
        while (last + 1 < visual.Length && Closers.Contains(visual[last + 1]) && OpenBrackets(visual[i..(last + 1)]) > 0)
        {
          last++;
        }
        tokens.Add(visual[i..(last + 1)]);
        i = last + 1;
      }
      else
      {
        tokens.Add([Mirrored(visual[i])]);
        i++;
      }
    }
    tokens.Reverse();
    return tokens.SelectMany(x => x).ToArray();
  }

  private static int OpenBrackets(int[] s) =>
    new[] { ('(', ')'), ('[', ']'), ('{', '}') }.Sum(p => s.Count(c => c == p.Item1) - s.Count(c => c == p.Item2));

  public static int[] CodePoints(string s)
  {
    var output = new List<int>(s.Length);
    foreach (var r in s.EnumerateRunes()) output.Add(r.Value);
    return output.ToArray();
  }

  private static string Str(int[] cps)
  {
    var sb = new StringBuilder(cps.Length);
    foreach (var c in cps) sb.Append(char.ConvertFromUtf32(c));
    return sb.ToString();
  }
}
