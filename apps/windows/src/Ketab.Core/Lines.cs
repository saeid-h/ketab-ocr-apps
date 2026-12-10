// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.
namespace Ketab.Core;

public static class Lines
{
  public const double Gap = 0.15;  // row gaps up to this (in line heights) are inside a line

  /// <summary>
  /// Row ranges [top, bottom) that hold a line of text. Thin bands next to a line (dots, vowel marks) join it, thin
  /// bands farther away are lines of smaller print (or specks, if very thin); a cut-off piece of another line at the
  /// top or bottom edge is dropped.
  /// </summary>
  public static List<int[]> TextBands(Mask ink)
  {
    var h = ink.Height;
    var w = ink.Width;
    var rows = new bool[h];
    for (var y = 0; y < h; y++) rows[y] = ink.RowCount(y) > Math.Max(1.0, 0.003 * w);
    var runs = Numerics.Runs(rows, v => v).Select(r => new[] { r.Start, r.End }).ToList();
    if (runs.Count == 0) return [];
    var tallest = runs.Max(r => r[1] - r[0]);
    var joined = new List<int[]> { (int[])runs[0].Clone() };  // small gaps are inside a line (letters, dots, marks)
    foreach (var r in runs.Skip(1))
    {
      if (r[0] - joined[^1][1] <= Math.Max(1.0, Gap * tallest)) joined[^1][1] = r[1];
      else joined.Add((int[])r.Clone());
    }
    runs = joined;
    tallest = runs.Max(r => r[1] - r[0]);
    var bands = runs.Where(r => r[1] - r[0] >= 0.4 * tallest).Select(r => (int[])r.Clone()).ToList();
    var lines = new List<int[]>();
    // thin runs, tallest first (a stable sort, as in Python)
    foreach (var r in runs.Where(r => r[1] - r[0] < 0.4 * tallest).OrderBy(r => r[0] - r[1]))
    {
      var (a, b) = (r[0], r[1]);
      var near = bands.MinBy(x => Math.Max(a - x[1], x[0] - b))!;
      if (Math.Max(a - near[1], near[0] - b) <= 0.5 * (near[1] - near[0]))  // dots and marks of the closest line
      {
        near[0] = Math.Min(near[0], a);
        near[1] = Math.Max(near[1], b);
      }
      else if (b - a >= 0.25 * tallest)  // a line of smaller print
      {
        lines.Add([a, b]);
      }
    }
    bands.AddRange(lines);
    bands = bands.OrderBy(x => x[0]).ThenBy(x => x[1]).ToList();
    var full = bands.Where(x => !((x[0] == 0 || x[1] == h) && x[1] - x[0] < 0.75 * tallest)).ToList();
    return full.Count > 0 ? full : bands;
  }

  /// <summary>Share of the ink inside the boxes.</summary>
  public static double InkIn(IReadOnlyList<Box> boxes, Mask ink)
  {
    var inside = new Mask(ink.Height, ink.Width);
    foreach (var b in boxes)
    {
      var y0 = (int)Math.Max(0.0, b.Y0);
      var y1 = Math.Min(ink.Height, (int)Math.Ceiling(b.Y1));
      var x0 = (int)Math.Max(0.0, b.X0);
      var x1 = Math.Min(ink.Width, (int)Math.Ceiling(b.X1));
      for (var y = y0; y < y1; y++) for (var x = x0; x < x1; x++) inside[y, x] = true;
    }
    var total = ink.Count();
    if (total == 0) return 0.0;
    var both = 0;
    for (var i = 0; i < ink.Data.Length; i++) if (ink.Data[i] && inside.Data[i]) both++;
    return (double)both / total;
  }

  /// <summary>
  /// Line boxes -> row ranges [top, bottom): boxes that overlap by half their height are one row; rows less than 0.4
  /// of the tallest (specks, marks) are dropped; neighbouring rows are cut halfway between them (the finder's boxes of
  /// touching lines overlap) and trimmed to their ink. A cut-off piece of another line at the top or bottom edge is
  /// dropped, as in <see cref="TextBands"/>.
  /// </summary>
  public static List<int[]> FinderRows(IReadOnlyList<Box> boxes, Mask ink)
  {
    var h = ink.Height;
    var rows = new List<double[]>();
    foreach (var b in boxes.OrderBy(b => b.Y0 - b.Y1))  // tallest first: specks and marks join their line
    {
      var r = rows.FirstOrDefault(r =>
        Math.Min(r[1], b.Y1) - Math.Max(r[0], b.Y0) >= 0.5 * Math.Min(r[1] - r[0], b.Y1 - b.Y0));
      if (r != null)
      {
        r[0] = Math.Min(r[0], b.Y0);
        r[1] = Math.Max(r[1], b.Y1);
      }
      else
      {
        rows.Add([b.Y0, b.Y1]);
      }
    }
    if (rows.Count == 0) return [];
    var tallest = rows.Max(r => r[1] - r[0]);
    rows = rows.Where(r => r[1] - r[0] >= 0.4 * tallest).OrderBy(r => r[0]).ThenBy(r => r[1]).ToList();
    var kept = rows.Where(r => !((r[0] <= 1 || r[1] >= h - 1) && r[1] - r[0] < 0.75 * tallest)).ToList();
    if (kept.Count > 0) rows = kept;
    var cuts = new List<int> { 0 };
    for (var k = 0; k + 1 < rows.Count; k++) cuts.Add(Numerics.PyRound((rows[k][1] + rows[k + 1][0]) / 2));
    cuts.Add(h);
    var output = new List<int[]>();
    for (var k = 0; k < rows.Count; k++)
    {
      var r = rows[k];
      var margin = 0.15 * (r[1] - r[0]);  // dots and marks just outside the box, not a neighbour's cut-off piece
      var top = Math.Max(cuts[k], (int)(r[0] - margin));
      var bottom = Math.Min(cuts[k + 1], (int)Math.Ceiling(r[1] + margin));
      int first = -1, last = -1;
      for (var y = Math.Max(0, top); y < Math.Min(h, bottom); y++)
      {
        if (ink.RowCount(y) <= 0) continue;
        if (first < 0) first = y;
        last = y;
      }
      if (first >= 0) output.Add([first, last + 1]);
    }
    return output;
  }
}
