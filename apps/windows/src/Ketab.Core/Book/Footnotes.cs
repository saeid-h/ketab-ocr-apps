// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/footnotes.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.
namespace Ketab.Core.Book;

/// <summary>An 8-bit grayscale page, row by row.</summary>
public sealed class Gray(int width, int height, byte[] data)
{
  public int Width { get; } = width;
  public int Height { get; } = height;
  public byte[] Data { get; } = data;

  public int this[int x, int y] => Data[y * Width + x];
}

/// <summary>
/// Footnotes from the separator rule: the short horizontal line printed above a page's footnotes. A line becomes a
/// footnote when it lies wholly below the lowest rule that has text both above and below it, and it is no taller than
/// the body text; when most lines under the rule pass that test, the rest are footnotes too.
/// </summary>
public static class Footnotes
{
  private const double MaxHeight = 0.92;  // a footnote line is at most this tall, relative to the body text

  public sealed record Rule(int X0, int X1, double Y);

  /// <summary>Thin dark horizontal runs in the lower 60% of the page.</summary>
  public static List<Rule> SeparatorRules(Gray gray, double minFrac = 0.08, double maxFrac = 0.5)
  {
    var height = gray.Height;
    var width = gray.Width;
    bool Dark(int x, int y) => gray[x, y] < 128;
    double DarkShare(int y0, int y1, int x0, int x1)  // mean of dark[y0:y1, x0:x1]
    {
      var ya = Math.Max(0, y0);
      var yb = Math.Min(height, y1);
      if (yb <= ya || x1 <= x0) return double.NaN;
      var n = 0;
      for (var y = ya; y < yb; y++) for (var x = x0; x < x1; x++) if (Dark(x, y)) n++;
      return (double)n / ((yb - ya) * (x1 - x0));
    }
    var output = new List<Rule>();
    var row = (int)(height * 0.4);
    while (row < height - 2)
    {
      var y = row;
      var count = 0;
      for (var x = 0; x < width; x++) if (Dark(x, y)) count++;
      if (count >= minFrac * width)
      {
        // the longest run of dark pixels in the row
        int x0 = 0, x1 = 0, xi = 0;
        while (xi < width)
        {
          if (Dark(xi, y))
          {
            var s = xi;
            while (xi < width && Dark(xi, y)) xi++;
            if (xi - s > x1 - x0)
            {
              x0 = s;
              x1 = xi;
            }
          }
          else
          {
            xi++;
          }
        }
        if (minFrac * width <= x1 - x0 && x1 - x0 <= maxFrac * width)
        {
          var thick = 1;
          while (y + thick < height && DarkShare(y + thick, y + thick + 1, x0, x1) > 0.8) thick++;
          var above = y > 4 ? DarkShare(Math.Max(0, y - 4), y - 1, x0, x1) : 0.0;
          var below = y + thick + 4 < height ? DarkShare(y + thick + 1, y + thick + 4, x0, x1) : 0.0;
          // thin, with little ink just above and below: a rule, not a line of text; and free-standing, not the
          // edge of a table or a frame (those meet vertical strokes at their ends)
          if (thick <= Math.Max(3, height / 400) && above < 0.15 && below < 0.15 &&
              Math.Max(Stroke(gray, x0, y, thick), Stroke(gray, x1 - 1, y, thick)) < 0.01 * height)
          {
            output.Add(new Rule(x0, x1, y + thick / 2.0));
            row = y + thick + 2;
            continue;
          }
        }
      }
      row = y + 1;
    }
    return output;
  }

  /// <summary>Longest vertical dark run leaving the rule at column x (+-2 px), up or down.</summary>
  private static int Stroke(Gray gray, int x, int y, int thick)
  {
    var best = 0;
    for (var col = Math.Max(0, x - 2); col < Math.Min(gray.Width, x + 3); col++)
    {
      var up = 0;
      while (y - 1 - up >= 0 && gray[col, y - 1 - up] < 128) up++;
      var down = 0;
      while (y + thick + down < gray.Height && gray[col, y + thick + down] < 128) down++;
      best = Math.Max(best, Math.Max(up, down));
    }
    return best;
  }

  /// <summary><paramref name="regions"/>: table and picture boxes; a rule inside one is part of it, not a footnote
  /// separator.</summary>
  public static Dictionary<int, Role> ApplySeparatorRule(
    IReadOnlyDictionary<int, Role> roles, IReadOnlyList<double[]> boxes, Gray gray, IReadOnlyList<Rule> rules,
    IReadOnlyList<double[]> regions)
  {
    var output = new Dictionary<int, Role>(roles);
    if (boxes.Count == 0) return output;
    var pad = 0.01 * gray.Height;
    var left = boxes.Min(b => b[0]);
    var right = boxes.Max(b => b[2]);
    var found = rules.Where(r =>  // rules over these lines (one page of a spread), outside tables and pictures
    {
      var cx = (r.X0 + r.X1) / 2.0;
      return left - pad <= cx && cx <= right + pad &&
             !regions.Any(g => g[0] - pad <= cx && cx <= g[2] + pad && g[1] - pad <= r.Y && r.Y <= g[3] + pad);
    }).ToList();
    if (found.Count == 0) return output;
    var all = Enumerable.Range(0, boxes.Count).ToList();
    var heights = all.Where(i => roles.GetValueOrDefault(i) is Role.Body or Role.Poetry && roles.ContainsKey(i))
      .Select(i => boxes[i][3] - boxes[i][1]).Order().ToList();
    if (heights.Count == 0) heights = boxes.Select(b => b[3] - b[1]).Order().ToList();
    var bodyHeight = heights[heights.Count / 2];
    double? ruleY = null;
    foreach (var r in found.OrderBy(r => -r.Y))
    {
      var aboveIds = all.Where(i => boxes[i][3] < r.Y && roles.TryGetValue(i, out var role) &&
                                    role is Role.Body or Role.Poetry or Role.Heading).ToList();
      var belowIds = all.Where(i => boxes[i][1] > r.Y).ToList();
      if (aboveIds.Count > 0 && belowIds.Count > 0 && belowIds.Count < 0.6 * boxes.Count)
      {
        ruleY = r.Y;
        break;
      }
    }
    if (ruleY == null) return output;
    var below = all.Where(i => boxes[i][1] > ruleY).ToList();
    foreach (var i in below)
    {
      var b = boxes[i];
      if (roles.TryGetValue(i, out var role) && role is Role.Body or Role.Other or Role.Heading or Role.Caption &&
          b[3] - b[1] <= MaxHeight * bodyHeight)
        output[i] = Role.Footnote;
    }
    if (below.Count(i => output.TryGetValue(i, out var role) && role == Role.Footnote) >= 0.5 * below.Count)
    {
      foreach (var i in below)
      {
        if (output.TryGetValue(i, out var role) && role is Role.Body or Role.Other or Role.Caption) output[i] = Role.Footnote;
      }
    }
    return output;
  }
}
