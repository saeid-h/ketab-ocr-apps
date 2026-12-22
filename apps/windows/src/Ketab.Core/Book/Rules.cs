// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/rules.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#; the rules-only path (no layout detector) is left out, the app always has the
// detector. See NOTICE in the repository root.
using System.Text;
using System.Text.RegularExpressions;
using static Ketab.Core.Book.Geo;

namespace Ketab.Core.Book;

/// <summary>Regex helpers with Python's meanings: a full match, and a match that starts at the beginning.</summary>
internal static class Rx
{
  /// <summary>A regex that only matches the whole string (Python's fullmatch, Kotlin's matches).</summary>
  public static Regex Full(string pattern, RegexOptions options = RegexOptions.None) =>
    new($@"\A(?:{pattern})\z", options | RegexOptions.CultureInvariant);

  public static Regex Of(string pattern, RegexOptions options = RegexOptions.None) =>
    new(pattern, options | RegexOptions.CultureInvariant);

  /// <summary>Python's re.match: a match at the start of the string, or null.</summary>
  public static Match? AtStart(this Regex r, string s)
  {
    var m = r.Match(s);
    return m.Success && m.Index == 0 ? m : null;
  }
}

/// <summary>
/// Page layout rules on top of the found lines: split two-page spreads, give each line a role, order the lines, mark
/// paragraph starts and couplets. Right-to-left throughout: columns right to left, a spread's right page first, a
/// couplet's right half first. The layout detector's regions arrive as per-line role hints and win where they exist.
/// </summary>
public static class Rules
{
  private static readonly HashSet<Role> Hinted =
    [Role.Heading, Role.Header, Role.Footnote, Role.Caption, Role.Table, Role.FigureText, Role.Code];
  private static readonly HashSet<Role> Flowing = [Role.Body, Role.Heading, Role.Poetry, Role.Caption, Role.Code];
  private static readonly Regex DigitsOnly = Rx.Full(@"^[\s\-–—()\[\]۰-۹٠-٩0-9.:/]+$");
  private static readonly Regex LeaderNumber = Rx.Full(@"^[\s.…·ـ_\-]*[0-9۰-۹٠-٩]{1,4}[\s.…·ـ_\-]*$");  // "۴۳......"
  private static readonly Regex Leader = Rx.Full(@"^[\s.…·ـ_\-]*$");
  public static readonly Regex PersianLetter = Rx.Of("[ء-يپچژکگیۀ]");
  private static readonly Dictionary<char, char> FoldMap = new()
  {
    ['ي'] = 'ی', ['ى'] = 'ی', ['ك'] = 'ک', ['ة'] = 'ه', ['ۀ'] = 'ه', ['أ'] = 'ا', ['إ'] = 'ا', ['آ'] = 'ا',
  };
  private static readonly Regex NoteNumber =
    Rx.Of($@"^{NW}{{0,2}}([0-9۰-۹٠-٩]{{1,3}})\s*[.)\-:]|^[^.:]{{1,40}}\.\s*([0-9۰-۹٠-٩]{{1,3}})\s*:");

  public sealed class Layout
  {
    public List<int> Order { get; } = [];
    public Dictionary<int, Role> Roles { get; } = [];
    public HashSet<int> Starts { get; } = [];
    public List<(int A, int B)> Pairs { get; set; } = [];  // couplets: (right half, left half)
    public List<(int Title, int Number)> Entries { get; set; } = [];  // contents rows: (title, page number)
    public bool Spread { get; set; }
  }

  /// <summary><paramref name="hints"/>: per-line roles from the layout detector; <paramref name="figures"/>: picture
  /// boxes, which narrow the lines beside them.</summary>
  public static Layout Run(
    IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts, double width, double height,
    IReadOnlyDictionary<int, Role> hints, IReadOnlyList<double[]> figures)
  {
    var output = new Layout();
    if (boxes.Count == 0) return output;
    var hm = LineHeight(boxes);
    var spread = SplitSpread(boxes, width, height);
    output.Spread = spread != null;
    var pairs = new List<(int, int)>();
    var entries = new List<(int, int)>();
    var parts = spread is { } s ? new[] { s.Right, s.Left } : [Enumerable.Range(0, boxes.Count).ToList()];
    foreach (var ids in parts)
    {
      var part = PageLayout(ids, boxes, texts, hm, hints, figures);
      output.Order.AddRange(part.Order);
      foreach (var (k, v) in part.Roles) output.Roles[k] = v;
      output.Starts.UnionWith(part.Starts);
      pairs.AddRange(part.Pairs);
      entries.AddRange(part.Entries);
    }
    output.Pairs = pairs;
    output.Entries = entries;
    return output;
  }

  /// <summary>A landscape scan of two pages: the widest empty vertical band near the middle.</summary>
  public static (List<int> Right, List<int> Left)? SplitSpread(IReadOnlyList<double[]> boxes, double width, double height)
  {
    if (width < 1.1 * height || boxes.Count < 6) return null;
    var cover = new int[(int)width + 1];
    var cy = boxes.Select(b => (b[1] + b[3]) / 2).ToList();
    var yLo = Percentile(cy, 5.0);
    var yHi = Percentile(cy, 95.0);
    for (var k = 0; k < boxes.Count; k++)
    {
      var b = boxes[k];
      var c = cy[k];
      // only body lines count: a line spanning both pages would be a merge error, margins say nothing of the gutter
      if (b[2] - b[0] < 0.6 * width && yLo <= c && c <= yHi)
      {
        for (var x = (int)b[0]; x <= Math.Min((int)b[2], cover.Length - 1); x++) cover[x] += 1;
      }
    }
    var allowed = Math.Max(1, (int)(0.04 * boxes.Count));  // a speck or a stray mark may cross the gutter
    var bestRun = 0;
    int? gutter = null;
    var run = 0;
    for (var x = (int)(0.35 * width); x < (int)(0.65 * width); x++)
    {
      run = cover[x] <= allowed ? run + 1 : 0;
      if (run > bestRun)
      {
        bestRun = run;
        gutter = x - run / 2;
      }
    }
    if (gutter == null || bestRun < 0.01 * width) return null;
    var right = Enumerable.Range(0, boxes.Count).Where(i => (boxes[i][0] + boxes[i][2]) / 2 >= gutter).ToList();
    var left = Enumerable.Range(0, boxes.Count).Where(i => (boxes[i][0] + boxes[i][2]) / 2 < gutter).ToList();
    return (right, left);
  }

  /// <summary>Do these side-by-side rows rhyme like Persian verse? null when there is too little text to judge.</summary>
  public static bool? IsVerse(IReadOnlyList<(int A, int B)> pairs, IReadOnlyList<string> texts)
  {
    var both = pairs.Select(p => (Ending(texts[p.A], 1), Ending(texts[p.B], 1)))
      .Where(x => x.Item1 != null && x.Item2 != null).ToList();
    if (both.Count < 3) return null;
    if (both.Count(x => x.Item1 == x.Item2) >= 0.5 * both.Count) return true;  // masnavi: each couplet rhymes
    var ends = pairs.Select(p => Ending(texts[p.B], 2)).OfType<string>().ToList();
    // ghazal: one rhyme throughout
    return ends.Count >= 4 && ends.GroupBy(e => e).Max(g => g.Count()) >= 0.6 * ends.Count;
  }

  /// <summary>Lines grouped into rows (centres within half a line height), top to bottom.</summary>
  public static List<List<int>> Rows(IEnumerable<int> ids, IReadOnlyList<double[]> boxes, double hm)
  {
    var output = new List<(double Cy, List<int> Ids)>();
    foreach (var i in ids.OrderBy(i => (boxes[i][1] + boxes[i][3]) / 2))
    {
      var cy = (boxes[i][1] + boxes[i][3]) / 2;
      if (output.Count > 0 && Math.Abs(cy - output[^1].Cy) < 0.5 * hm) output[^1].Ids.Add(i);
      else output.Add((cy, [i]));
    }
    return output.Select(r => r.Ids).ToList();
  }

  private sealed class Group(double x1, List<int> ids)
  {
    public double X1 = x1;
    public readonly List<int> Ids = ids;
  }

  /// <summary>Lines grouped into columns by horizontal overlap, right to left.</summary>
  public static List<List<int>> Columns(IEnumerable<int> ids, IReadOnlyList<double[]> boxes, double hm)
  {
    var groups = new List<Group>();
    foreach (var i in ids.OrderBy(i => boxes[i][0]))
    {
      if (groups.Count > 0 && boxes[i][0] <= groups[^1].X1 - 0.4 * hm)
      {
        groups[^1].Ids.Add(i);
        groups[^1].X1 = Math.Max(groups[^1].X1, boxes[i][2]);
      }
      else
      {
        groups.Add(new Group(boxes[i][2], [i]));
      }
    }
    return groups.OrderBy(g => -g.X1).Select(g => g.Ids).ToList();
  }

  public static string Fold(string text)
  {
    var sb = new StringBuilder(text.Length);
    foreach (var c in text) sb.Append(FoldMap.TryGetValue(c, out var f) ? f : c);
    return sb.ToString();
  }

  private static string? Ending(string text, int n)
  {
    var letters = string.Concat(PersianLetter.Matches(Fold(text)).Select(m => m.Value));
    return letters.Length >= n ? letters[^n..] : null;
  }

  /// <summary>Rows of exactly two boxes with a gap between them, the gaps lined up over >= 2 rows -> (right, left).</summary>
  private static List<(int, int)> CoupletRows(IReadOnlyList<int> ids, IReadOnlyList<double[]> boxes, double hm)
  {
    var candidates = new List<(int A, int B, double Gap)>();
    foreach (var row in Rows(ids, boxes, hm))
    {
      if (row.Count != 2) continue;
      var sorted = row.OrderBy(i => -boxes[i][2]).ToList();
      var (a, b) = (sorted[0], sorted[1]);
      if (boxes[a][0] - boxes[b][2] > 0.8 * hm) candidates.Add((a, b, (boxes[a][0] + boxes[b][2]) / 2));
    }
    if (candidates.Count < 2) return [];
    var mid = Median(candidates.Select(c => c.Gap).ToList());
    var span = candidates.Max(c => boxes[c.A][2]) - candidates.Min(c => boxes[c.B][0]);
    return candidates.Where(c => Math.Abs(c.Gap - mid) < 0.08 * span).Select(c => (c.A, c.B)).ToList();
  }

  /// <summary>Rows of a contents page: a title on the right, its page number on the left (>= 3 rows).</summary>
  public static List<(int, int)> ContentsRows(
    IReadOnlyList<int> ids, IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts, double hm)
  {
    var found = new List<(int, int)>();
    foreach (var row in Rows(ids, boxes, hm))
    {
      var r = row.OrderBy(i => -boxes[i][2]).Where(i => !Leader.IsMatch(texts[i])).ToList();
      if (r.Count != 2) continue;
      var (title, number) = (r[0], r[1]);
      if (LeaderNumber.IsMatch(texts[number]) && PersianLetter.Matches(texts[title]).Count >= 2) found.Add((title, number));
    }
    return found.Count >= 3 ? found : [];
  }

  private static Layout PageLayout(
    List<int> ids, IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts, double hm,
    IReadOnlyDictionary<int, Role> hints, IReadOnlyList<double[]> figures)
  {
    var output = new Layout();
    if (ids.Count == 0) return output;
    var roles = output.Roles;
    var starts = output.Starts;
    var top = ids.Min(i => boxes[i][1]);
    var bottom = ids.Max(i => boxes[i][3]);
    var span = Math.Max(1.0, bottom - top);
    var byY = ids.OrderBy(i => boxes[i][1]).ToList();
    var gaps = byY.Zip(byY.Skip(1), (a, b) => boxes[b][1] - boxes[a][1]).Where(g => g > 0 && g < 3 * hm).ToList();

    // contents rows: the title and its page number are one entry, read together
    output.Entries = ContentsRows(ids, boxes, texts, hm);
    foreach (var (title, number) in output.Entries)
    {
      roles[title] = Role.Body;
      roles[number] = Role.Body;
      starts.Add(title);
    }

    // page numbers: digits only, at the top or bottom edge of the text area
    foreach (var i in ids)
    {
      if (roles.ContainsKey(i)) continue;
      var t = texts[i].Trim();
      var atEdge = boxes[i][1] - top < 0.06 * span || bottom - boxes[i][3] < 0.06 * span;
      if (atEdge && ((t.Length > 0 && DigitsOnly.IsMatch(t) && t.Length <= 6) ||
                     (t.Length == 0 && boxes[i][2] - boxes[i][0] < 2.5 * hm)))
        roles[i] = Role.PageNumber;
    }

    // the detector's roles win over the rules below
    for (var k = 0; k < byY.Count; k++)
    {
      var i = byY[k];
      if (!hints.TryGetValue(i, out var hint) || !Hinted.Contains(hint) || roles.ContainsKey(i)) continue;
      roles[i] = hint;
      int? prev = k > 0 ? byY[k - 1] : null;
      var opensBlock = prev == null || !roles.TryGetValue(prev.Value, out var pr) || pr != hint ||
                       boxes[i][1] - boxes[prev.Value][3] > 0.8 * hm;
      // a program line stands on its own; a heading, note or caption starts where its block starts
      if (hint == Role.Code || (hint is Role.Heading or Role.Footnote or Role.Caption && opensBlock)) starts.Add(i);
    }
    var rest = byY.Where(i => !roles.ContainsKey(i)).ToList();

    // couplets: rows of two that rhyme
    var pairs = CoupletRows(rest, boxes, hm);
    if (IsVerse(pairs, texts) == false) pairs = [];
    foreach (var (a, b) in pairs)
    {
      roles[a] = Role.Poetry;
      roles[b] = Role.Poetry;
      starts.Add(a);
    }
    output.Pairs = pairs;
    rest = rest.Where(i => !roles.ContainsKey(i)).ToList();

    foreach (var col in Columns(rest, boxes, hm)) ColumnRoles(col, boxes, roles, starts, hm, figures);

    output.Order.AddRange(Order(ids, boxes, texts, roles, pairs.Concat(output.Entries).ToList(), hm));
    _ = gaps;  // the reference computes the line step here but no longer uses it
    return output;
  }

  /// <summary>Body and paragraph starts in one column.</summary>
  private static void ColumnRoles(
    List<int> col, IReadOnlyList<double[]> boxes, Dictionary<int, Role> roles, HashSet<int> starts, double hm,
    IReadOnlyList<double[]> figures)
  {
    var x0 = Percentile(col.Select(i => boxes[i][0]).ToList(), 10.0);
    var x1 = Percentile(col.Select(i => boxes[i][2]).ToList(), 90.0);
    var width = Math.Max(1.0, x1 - x0);
    var (left, right) = TextEdges(col, boxes, figures, x0, x1, hm);
    var ys = col.OrderBy(i => boxes[i][1]).ToList();
    foreach (var i in col) roles.TryAdd(i, Role.Body);
    // a paragraph starts after a short line, or with an indented first line (measured from the edges of the text
    // beside it: a picture in the column narrows the lines next to it, which are neither short nor indented)
    var body = ys.Where(i => roles[i] == Role.Body).ToList();
    for (var k = 0; k + 1 < body.Count; k++)
    {
      var (p, i) = (body[k], body[k + 1]);
      var shortBy = right[i] - boxes[i][2];
      if ((0.8 * hm < shortBy && shortBy < 0.5 * width) || boxes[p][0] - left[p] > 2.0 * hm) starts.Add(i);
    }
    if (body.Count > 0)
    {
      var k = ys.IndexOf(body[0]);
      var first = body[0];
      var shortBy = right[first] - boxes[first][2];
      if ((k > 0 && roles[ys[k - 1]] == Role.Heading) || (0.8 * hm < shortBy && shortBy < 0.5 * width)) starts.Add(first);
    }
  }

  /// <summary>Left and right text edges of each line: the column's, or for lines beside a picture, the text's.</summary>
  private static (Dictionary<int, double> Left, Dictionary<int, double> Right) TextEdges(
    List<int> col, IReadOnlyList<double[]> boxes, IReadOnlyList<double[]> figures, double x0, double x1, double hm)
  {
    var left = col.ToDictionary(i => i, _ => x0);
    var right = col.ToDictionary(i => i, _ => x1);
    foreach (var f in figures)
    {
      var beside = col.Where(i => boxes[i][1] < f[3] && boxes[i][3] > f[1]).ToList();
      var onLeft = beside.Where(i => f[2] <= boxes[i][0] + 0.5 * hm).ToList();  // picture to the left of the line
      var onRight = beside.Where(i => f[0] >= boxes[i][2] - 0.5 * hm).ToList();
      if (onLeft.Count >= 2)
      {
        var edge = Percentile(onLeft.Select(i => boxes[i][0]).ToList(), 10.0);
        foreach (var i in onLeft) left[i] = Math.Max(left[i], edge);
      }
      if (onRight.Count >= 2)
      {
        var edge = Percentile(onRight.Select(i => boxes[i][2]).ToList(), 90.0);
        foreach (var i in onRight) right[i] = Math.Min(right[i], edge);
      }
    }
    return (left, right);
  }

  /// <summary>Numbered notes follow their numbers; kept as they are unless every note is numbered.</summary>
  private static List<int> ByNoteNumber(List<int> notes, IReadOnlyList<string> texts)
  {
    var groups = new List<(int Number, List<int> Ids)>();
    foreach (var i in notes)
    {
      var m = NoteNumber.AtStart(texts[i]);
      if (m != null)
      {
        var number = m.Groups[1].Success ? m.Groups[1].Value : m.Groups[2].Value;
        groups.Add((int.Parse(ToAscii(number)), [i]));
      }
      else if (groups.Count > 0)
      {
        groups[^1].Ids.Add(i);
      }
      else
      {
        return notes;
      }
    }
    if (groups.Count < 2) return notes;
    return groups.OrderBy(g => g.Number).SelectMany(g => g.Ids).ToList();
  }

  private static bool Is(Dictionary<int, Role> roles, int i, Role role) => roles.TryGetValue(i, out var r) && r == role;

  private const int MinColumnRows = 3;  // rows of two lines that show where a gutter runs
  private const int ColumnRows = 6;  // rows side by side that are two columns of running text, not couplets or labels
  private const double FullWidth = 0.7;  // running text: the median line fills this share of its column's width

  private static bool IsLatin(char c) => c is (>= 'A' and <= 'Z') or (>= 'a' and <= 'z');

  /// <summary>More Persian or Arabic letters than Latin ones: a line read right to left.</summary>
  private static bool IsRtl(string text) => text.Count(c => c is >= '\u0600' and <= '\u06FF') > text.Count(IsLatin);

  /// <summary>A column's lines in reading order. Rows of two lines show where a gutter runs; rows with a line across it
  /// (a spanning title, a masthead) cut the column into segments. A segment of ColumnRows or more rows with running text
  /// on both sides is two columns that Columns() joined because of the spanning lines: right column top to bottom, then
  /// the left one. Everything else (a couplet or two in prose, a label table, a label beside a formula) goes row by row,
  /// each row right to left unless it is code or Latin with no Persian line.</summary>
  private static List<int> InRows(
    List<int> col, IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts, Dictionary<int, Role> roles, double hm)
  {
    var rs = Rows(col, boxes, hm);
    bool Ltr(List<int> ids) => ids.Any(i => Is(roles, i, Role.Code))
      || (!ids.Any(i => IsRtl(texts[i])) && ids.Any(i => texts[i].Any(IsLatin)));
    IEnumerable<int> ByRows(IEnumerable<List<int>> part) => part.SelectMany(row =>
    {
      var left = Ltr(row);
      return row.OrderBy(i => left ? boxes[i][0] : -boxes[i][2]);
    });
    var gaps = new List<double>();
    foreach (var row in rs.Where(r => r.Count == 2))
    {
      var s = row.OrderBy(i => -boxes[i][2]).ToList();
      if (boxes[s[1]][2] < boxes[s[0]][0]) gaps.Add((boxes[s[1]][2] + boxes[s[0]][0]) / 2);
    }
    if (gaps.Count < MinColumnRows) return ByRows(rs).ToList();
    var x = Median(gaps);
    // running text: most lines as wide as their column (labels are ragged)
    bool Full(List<int> side)
    {
      if (side.Count == 0) return false;
      var w = side.Select(i => boxes[i][2] - boxes[i][0]).Order().ToList();
      return w[w.Count / 2] >= FullWidth * (side.Max(i => boxes[i][2]) - side.Min(i => boxes[i][0]));
    }
    var output = new List<int>();
    var seg = new List<List<int>>();
    void Flush()
    {
      var both = seg.Count(row => row.Any(i => boxes[i][2] <= x) && row.Any(i => boxes[i][0] >= x));
      var ids = seg.SelectMany(row => row).ToList();
      var right = ids.Where(i => boxes[i][0] >= x).ToList();
      var left = ids.Where(i => boxes[i][2] <= x).ToList();
      if (both >= ColumnRows && ids.Count < col.Count && Full(right) && Full(left))
      {
        var (first, second) = Ltr(ids) ? (left, right) : (right, left);
        output.AddRange(InRows(first, boxes, texts, roles, hm));
        output.AddRange(InRows(second, boxes, texts, roles, hm));
      }
      else output.AddRange(ByRows(seg));
      seg.Clear();
    }
    foreach (var row in rs)
    {
      if (row.Any(i => boxes[i][0] < x && x < boxes[i][2]))
      {
        Flush();
        output.AddRange(ByRows([row]));
      }
      else seg.Add(row);
    }
    Flush();
    return output;
  }

  /// <summary>Header, columns right to left (a pair's second line right after the first), tables and figure text as
  /// blocks where they start, footnotes, page numbers last.</summary>
  private static List<int> Order(
    List<int> ids, IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts, Dictionary<int, Role> roles,
    List<(int, int)> pairs, double hm)
  {
    var leftOf = new Dictionary<int, int>();
    foreach (var (a, b) in pairs) leftOf[a] = b;
    var seconds = leftOf.Values.ToHashSet();
    var main = ids.Where(i => roles.TryGetValue(i, out var r) && Flowing.Contains(r) && !seconds.Contains(i)).ToList();
    var flow = new List<int>();
    foreach (var col in Columns(main, boxes, hm))
    {
      foreach (var i in InRows(col, boxes, texts, roles, hm))
      {
        flow.Add(i);
        if (leftOf.TryGetValue(i, out var second)) flow.Add(second);
      }
    }
    foreach (var kind in new[] { Role.Table, Role.FigureText })
    {
      var block = ids.Where(i => Is(roles, i, kind)).ToList();
      if (block.Count == 0) continue;
      var seq = Rows(block, boxes, hm).SelectMany(row => row.OrderBy(i => -boxes[i][2])).ToList();
      var y0 = block.Min(i => boxes[i][1]);
      var at = flow.FindIndex(i => boxes[i][1] > y0 && !Is(roles, i, Role.Caption));
      flow.InsertRange(at < 0 ? flow.Count : at, seq);
    }
    var header = ids.Where(i => Is(roles, i, Role.Header)).OrderBy(i => boxes[i][1]).ThenBy(i => -boxes[i][2]);
    // notes set in two columns are read column by column, right column first
    var notes = ByNoteNumber(
      Columns(ids.Where(i => Is(roles, i, Role.Footnote)), boxes, hm).SelectMany(col => col.OrderBy(i => boxes[i][1])).ToList(),
      texts);
    var numbers = ids.Where(i => Is(roles, i, Role.PageNumber));
    return header.Concat(flow).Concat(notes).Concat(numbers).ToList();
  }
}
