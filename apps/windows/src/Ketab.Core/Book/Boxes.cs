// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/lines/boxes.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.

using OpenCvSharp;
using static Ketab.Core.Book.Geo;

namespace Ketab.Core.Book;

/// <summary>Line boxes on pages of couplets: halves cut apart, half-lines in pieces joined, specks between the halves
/// dropped.</summary>
public static class Boxes
{
  private const double WideHalf = 4;  // a couplet half is at least this many line heights wide
  private const double HalfGap = 0.5;  // and the blank between the halves at least this many line heights
  private const int GutterRows = 4;  // rows of couplets that make a gutter
  private const double GutterCross = 0.1;  // share of the lines that may cross the gutter
  private const double CoupletShare = 0.5;  // share of the lines that are couplet halves
  private const double JoinGap = 2.5;  // pieces of a half-line at most this many line heights apart are joined

  /// <summary>Two wide boxes side by side on one row (the halves of a couplet) that overlap a little are cut apart at
  /// the blank gap between them: the line finder sometimes stretches one half into the other, and the reader then reads
  /// the other half's last letters too.</summary>
  public static List<double[]> PartOverlaps(List<double[]> boxes, Mat gray)
  {
    if (boxes.Count < 2) return boxes;
    var t = Otsu(gray);
    var width = gray.Cols;
    var pixels = Images.Bytes(gray);
    var output = boxes.Select(b => (double[])b.Clone()).ToList();
    for (var i = 0; i < output.Count; i++)
    {
      for (var j = i + 1; j < output.Count; j++)
      {
        var (a, b) = (output[i], output[j]);
        var (left, right) = a[0] <= b[0] ? (a, b) : (b, a);
        var (hl, hr) = (left[3] - left[1], right[3] - right[1]);
        var h = Math.Min(hl, hr);
        if (h <= 0 || h < 0.75 * Math.Max(hl, hr) || Math.Min(left[2] - left[0], right[2] - right[0]) < WideHalf * h) continue;
        var (y0, y1) = ((int)Math.Max(left[1], right[1]), (int)Math.Min(left[3], right[3]));
        if (y1 - y0 < 0.5 * h || left[2] <= right[0] || left[2] - right[0] > h) continue;
        var (x0, x1) = ((int)Math.Max(left[0], right[0] - 3 * h), (int)Math.Min(right[2], left[2] + 3 * h));
        (x0, x1, y0, y1) = (Math.Max(0, x0), Math.Min(width, x1), Math.Max(0, y0), Math.Min(gray.Rows, y1));  // as numpy slices
        var cols = new bool[Math.Max(0, x1 - x0)];
        for (var x = 0; x < cols.Length; x++)
          for (var y = y0; y < y1 && !cols[x]; y++)
            cols[x] = pixels[y * width + x0 + x] <= t;
        if (WidestBlank(cols) is not { } gap || gap.End - gap.Start < HalfGap * h) continue;
        var (g0, g1) = (x0 + gap.Start, x0 + gap.End);
        if (g0 > right[0] || g1 < left[2] - h) continue;
        left[2] = Math.Min(left[2], Math.Max(g0 + 1, right[0]));
        right[0] = Math.Max(right[0], Math.Min(g1 - 1, left[2]));
      }
    }
    return output;
  }

  /// <summary>On a page of couplets (a gutter with rows that rhyme across it), the pieces of one half-line are joined
  /// into one box, and specks inside the gutter are dropped. Pages without a gutter or rhyme stay as found (the same
  /// list).</summary>
  public static List<double[]> VerseRows(List<double[]> boxes, List<string> texts)
  {
    if (Gutter(boxes) is not { } gutter || Rules.IsVerse(gutter.Rows, texts) != true) return boxes;
    var (g0, g1) = (gutter.X0, gutter.X1);
    var h = LineHeight(boxes);
    bool InGutter(double[] b) => g0 <= (b[0] + b[2]) / 2 && (b[0] + b[2]) / 2 <= g1 && b[2] - b[0] < 1.5 * h;
    string? Side(double[] b) => b[0] >= g0 ? "right" : b[2] <= g1 ? "left" : null;
    var output = new List<double[]>();
    foreach (var b in boxes.Where(b => !InGutter(b)).OrderBy(b => -b[2]))
    {
      var joined = false;
      foreach (var o in output)
      {
        var sameRow = Math.Min(o[3], b[3]) - Math.Max(o[1], b[1]) >= 0.5 * Math.Min(o[3] - o[1], b[3] - b[1]);
        var sameSide = Side(b) is { } s && s == Side(o);
        var near = o[0] - b[2] <= JoinGap * h;
        var ratio = (b[3] - b[1]) / Math.Max(1.0, o[3] - o[1]);
        if (sameRow && sameSide && near && ratio >= 0.6 && ratio <= 1.6)
        {
          (o[0], o[1], o[3]) = (Math.Min(o[0], b[0]), Math.Min(o[1], b[1]), Math.Max(o[3], b[3]));
          joined = true;
          break;
        }
      }
      if (!joined) output.Add((double[])b.Clone());
    }
    if (output.Count == boxes.Count) return boxes;
    return output.OrderBy(b => b[1]).ThenBy(b => -b[2]).ToList();
  }

  /// <summary>(x0, x1, rows) of the blank band between the halves of couplets: at least GutterRows rows with a wide
  /// box ending right of it and another starting left of it (rows: their (right, left) ids), couplets making up
  /// CoupletShare of the lines, and hardly any box crossing the band. Null when the page has no such band.</summary>
  private static (double X0, double X1, List<(int A, int B)> Rows)? Gutter(List<double[]> boxes)
  {
    var h = LineHeight(boxes);
    var lines = boxes.Where(b => 0.6 * h <= b[3] - b[1] && b[3] - b[1] <= 1.8 * h && b[2] - b[0] >= h).ToHashSet();
    if (lines.Count < 2 * GutterRows) return null;
    var (lo, hi) = (lines.Min(b => b[0]), lines.Max(b => b[2]));
    var span = hi - lo;
    var (start, end) = ((int)(lo + 0.3 * span), (int)(lo + 0.7 * span));
    if (end <= start) return null;
    var notBlank = new bool[end - start];
    for (var k = 0; k < notBlank.Length; k++)
    {
      var x = start + k;
      notBlank[k] = lines.Count(b => b[0] <= x && x <= b[2]) > GutterCross * lines.Count;
    }
    if (WidestBlank(notBlank) is not { } run || run.End - run.Start < 0.3 * h) return null;
    var (g0, g1) = ((double)(start + run.Start), (double)(start + run.End - 1));
    var pairs = new List<(int, int)>();
    for (var i = 0; i < boxes.Count; i++)
    {
      var b = boxes[i];
      if (!lines.Contains(b) || b[0] < g1) continue;
      var left = Enumerable.Range(0, boxes.Count).Where(k =>
      {
        var c = boxes[k];
        return lines.Contains(c) && c[2] <= g0 &&
               Math.Min(b[3], c[3]) - Math.Max(b[1], c[1]) >= 0.5 * Math.Min(b[3] - b[1], c[3] - c[1]);
      }).ToList();
      if (left.Count == 0) continue;
      var best = left[0];
      foreach (var k in left) if (boxes[k][2] > boxes[best][2]) best = k;  // the first of the widest, as Python's max
      if (Math.Min(b[2] - b[0], boxes[best][2] - boxes[best][0]) >= WideHalf * h) pairs.Add((i, best));
    }
    if (pairs.Count < GutterRows || 2 * pairs.Count < CoupletShare * lines.Count) return null;
    return (g0, g1, pairs);
  }

  private static double Otsu(Mat gray)
  {
    using var output = new Mat();
    return Cv2.Threshold(gray, output, 0, 255, ThresholdTypes.Binary | ThresholdTypes.Otsu);
  }

  /// <summary>(start, end) of the longest run of false in cols, null when there is none.</summary>
  private static (int Start, int End)? WidestBlank(bool[] cols)
  {
    (int Start, int End)? best = null;
    int? start = null;
    for (var k = 0; k <= cols.Length; k++)
    {
      var v = k == cols.Length || cols[k];
      if (!v && start == null) start = k;
      else if (v && start is { } s)
      {
        if (best == null || k - s > best.Value.End - best.Value.Start) best = (s, k);
        start = null;
      }
    }
    return best;
  }
}
