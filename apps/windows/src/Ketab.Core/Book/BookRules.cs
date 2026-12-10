// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/book_rules.py (Apache-2.0, https://github.com/iw4p/ketab-ocr);
// SequenceMatcher follows CPython's difflib (PSF licence). Modified: ported from Python to C#. See NOTICE in the
// repository root.
using System.Text;
using System.Text.RegularExpressions;
using static Ketab.Core.Book.Geo;

namespace Ketab.Core.Book;

/// <summary>
/// Book-level role fixes: what one page can't tell but the whole book can (a header repeated on many pages, the book's
/// footnote style, a verse book's section titles, a scanner's stamp, numbered sections).
/// </summary>
public static class BookRules
{
  private static readonly Regex Persian = Rx.Of("[ء-يپچژکگی]");
  // [\W_ـ=\-–—]: Python's \W inside a class, spelled out as "not a letter or digit"
  private static readonly Regex NumberLine = Rx.Full($@"^(?:{NW}|[_ـ=\-–—])*[0-9۰-۹٠-٩]{{1,4}}(?:{NW}|[_ـ=\-–—])*$");
  private static readonly Regex SectionNumber = Rx.Full($@"^(?:{NW}|[_ـ\-–—])*([0-9۰-۹٠-٩]{{1,3}})(?:{NW}|[_ـ\-–—])*$");
  private static readonly Regex EnglishNote =
    Rx.Of(@"^[A-Za-z""'”“(].*[-–—]\s*[0-9۰-۹٠-٩.]{1,4}\s*$|^\s*[0-9۰-۹٠-٩]{1,4}\s*[-–—]\s*[A-Za-z]");
  // who made this copy: scanner, publisher, translator, editor... and web addresses. Never a heading.
  private static readonly Regex Credit = Rx.Of(
    $@"^{NW}*(scanned\s+by|اسکن|ناشر|انتشارات|نشر\s|ترجمه|ترجمهٔ|مترجم|گردآوری|تألیف|تالیف|نوشته|نوشتهٔ|ویراستار|ویرایش|" +
    @"به\s*کوشش|حروفچینی|صفحه\s*آرایی|طراح|لیتوگرافی|شابک|تیراژ|چاپ\s*(اول|دوم|سوم|:))",
    RegexOptions.IgnoreCase);
  private static readonly Regex Digit = Rx.Of("[0-9۰-۹٠-٩]");
  private static readonly Regex Web = Rx.Of($@"www\.|https?://|\.(com|ir|org|net)\b|@{W}", RegexOptions.IgnoreCase);
  private static readonly Regex Latin = Rx.Of("[A-Za-z]");
  private static readonly Regex NotKey = Rx.Of($@"[0-9۰-۹٠-٩\s]|{NW}");
  // letters that differ only by their dots look alike to the reader: the same running header misread on different
  // pages keeps its dotless skeleton
  private static readonly Dictionary<char, char> SkeletonMap = BuildSkeleton();

  private static Dictionary<char, char> BuildSkeleton()
  {
    var map = new Dictionary<char, char>();
    foreach (var (from, to) in new[]
             {
               ("بپتثنیيئى", 'ٮ'), ("جچحخ", 'ح'), ("دذ", 'د'), ("رزژ", 'ر'), ("سش", 'س'), ("صض", 'ص'), ("طظ", 'ط'),
               ("عغ", 'ع'), ("فق", 'ف'), ("کكگ", 'ک'), ("آأإ", 'ا'),
             })
    {
      foreach (var c in from) map[c] = to;
    }
    return map;
  }

  private static string Skeleton(string s)
  {
    var sb = new StringBuilder(s.Length);
    foreach (var c in s) sb.Append(SkeletonMap.TryGetValue(c, out var t) ? t : c);
    return sb.ToString();
  }

  /// <summary>Text without digits, spaces and punctuation: the same running header on two pages gives the same key.</summary>
  public static string LettersKey(string text) => NotKey.Replace(text, "");

  public static void FixBook(List<Page> pages)
  {
    FixRoles(pages);
    MarkCredits(pages);
    MarkRunningHeaders(pages);
    MarkSectionNumbers(pages);
    foreach (var p in pages) p.Pairs = p.Pairs.Where(x => p.Lines[x.A].Role == Role.Poetry && p.Lines[x.B].Role == Role.Poetry).ToList();
  }

  private static HashSet<int> InEntry(Page p) => p.Entries.SelectMany(e => new[] { e.Title, e.Number }).ToHashSet();

  private static Dictionary<string, int> CountsOf(IEnumerable<string> keys) =>
    keys.GroupBy(k => k).ToDictionary(g => g.Key, g => g.Count());

  /// <summary>Page numbers at the page edge, 'English term - number' footnotes, poetry with Latin or digits is not
  /// verse, and a verse book's short lines between couplets are section titles (or running headers).</summary>
  public static void FixRoles(List<Page> pages)
  {
    var lines = pages.SelectMany(p => p.Lines).ToList();
    var verseBook = lines.Count(l => l.Role == Role.Poetry) >= 0.5 * Math.Max(1, lines.Count);
    var topKeys = CountsOf(pages.SelectMany(p =>
      p.Lines.Where(l => (double)l.Box[1] / p.Height < 0.16).Select(l => LettersKey(l.Text)).Distinct()));
    var englishNotes = lines.Count(l => l.Role == Role.Footnote && EnglishNote.IsMatch(l.Text)) >= 3;
    foreach (var p in pages)
    {
      var inEntry = InEntry(p);
      for (var i = 0; i < p.Lines.Count; i++)
      {
        var line = p.Lines[i];
        if (inEntry.Contains(i)) continue;
        var t = line.Text.Trim();
        var y0 = (double)line.Box[1] / p.Height;
        var y1 = (double)line.Box[3] / p.Height;
        if (line.Role is Role.Footnote or Role.Body or Role.Other or Role.Caption or Role.Heading && NumberLine.IsMatch(t) &&
            (y1 > 0.88 || y0 < 0.08))
          line.Role = Role.PageNumber;
        else if (englishNotes && line.Role is Role.Body or Role.Poetry or Role.Other && y0 > 0.6 && EnglishNote.IsMatch(t))
          line.Role = Role.Footnote;
        else if (line.Role == Role.Poetry && (Latin.IsMatch(t) || DigitShare(t) >= 0.3))
          line.Role = Role.Body;
      }
      if (!verseBook) continue;
      for (var i = 0; i < p.Lines.Count; i++)
      {
        var line = p.Lines[i];
        var t = line.Text.Trim();
        var narrow = (double)(line.Box[2] - line.Box[0]) / p.Width < 0.45;
        if (line.Role == Role.Body && !inEntry.Contains(i) && Persian.Matches(t).Count >= 3 && !t.Contains('*') && narrow && t.Length < 60)
        {
          line.Role = topKeys.GetValueOrDefault(LettersKey(t)) >= 3 && (double)line.Box[1] / p.Height < 0.16
            ? Role.Header
            : Role.Heading;
        }
      }
    }
  }

  public static bool IsCredit(string text)
  {
    var t = text.Trim();
    return t.Length < 60 && (Credit.AtStart(t) != null || Web.IsMatch(t));
  }

  /// <summary>Credit lines are never headings; one that repeats on several pages is a stamp or watermark and is
  /// dropped.</summary>
  public static void MarkCredits(List<Page> pages)
  {
    var repeats = CountsOf(pages.SelectMany(p => p.Lines.Where(l => IsCredit(l.Text)).Select(l => LettersKey(l.Text)).Distinct()));
    foreach (var p in pages)
    {
      foreach (var line in p.Lines)
      {
        if (!IsCredit(line.Text) || line.Role is Role.Header or Role.PageNumber or Role.Other) continue;
        if (repeats.GetValueOrDefault(LettersKey(line.Text)) >= 2)
        {
          line.Role = Role.Other;
          foreach (var other in p.Lines)
          {
            if (other.Role is Role.Heading or Role.FigureText && Touches(other, line)) other.Role = Role.Other;
          }
        }
        else if (line.Role == Role.Heading)
        {
          line.Role = Role.Body;
          line.Start = true;
        }
      }
    }
  }

  /// <summary>Lines that read alike once dots are ignored.</summary>
  private sealed class Cluster(string skeleton)
  {
    public readonly List<Line> Lines = [];
    public readonly List<int> Pages = [];

    public bool Matches(string key)
    {
      var m = new SequenceMatcher(key, skeleton);
      return m.RealQuickRatio() >= 0.75 && m.Ratio() >= 0.75;
    }
  }

  /// <summary>Short lines at the top or bottom of the page that repeat (give or take misread dots) on >= minPages
  /// pages are running headers or footers.</summary>
  public static void MarkRunningHeaders(List<Page> pages, int minPages = 3)
  {
    var clusters = new List<Cluster>();
    var away = new List<string>();  // short lines inside the page
    for (var k = 0; k < pages.Count; k++)
    {
      var p = pages[k];
      var (top, bottom, h) = EdgeRows(p);
      var inEntry = InEntry(p);
      for (var i = 0; i < p.Lines.Count; i++)
      {
        var line = p.Lines[i];
        var key = Skeleton(LettersKey(line.Text));
        if (key.Length < 2 || line.Text.Length > 60 || line.Box[2] - line.Box[0] > 0.6 * p.Width || inEntry.Contains(i)) continue;
        // running heads are set small: a chapter title opening the page is taller than the text
        if ((!top.Contains(line) && !bottom.Contains(line)) || line.Box[3] - line.Box[1] > 1.4 * h)
        {
          away.Add(key);
        }
        else if (line.Role != Role.Poetry)
        {
          var cluster = clusters.FirstOrDefault(c => c.Matches(key));
          if (cluster == null)
          {
            cluster = new Cluster(key);
            clusters.Add(cluster);
          }
          cluster.Lines.Add(line);
          cluster.Pages.Add(k);
        }
      }
    }
    foreach (var c in clusters)
    {
      if (c.Pages.Distinct().Count() < minPages) continue;
      if (!c.Lines.Any(l => l.Role == Role.Header) && 3 * away.Count(c.Matches) >= c.Lines.Count) continue;
      for (var n = 0; n < c.Lines.Count; n++)
      {
        var x = c.Lines[n];
        // the chapter title on the chapter's first page comes before the headers that repeat it
        var opensChapter = n == 0 && x.Role == Role.Heading && c.Pages[1] > c.Pages[0] && !Digit.IsMatch(x.Text);
        if (x.Role is Role.Body or Role.Heading or Role.Other or Role.Caption && !opensChapter) x.Role = Role.Header;
      }
    }
  }

  /// <summary>Sections that open with a bare number on its own line are headings, once the numbers go up through the
  /// book.</summary>
  public static void MarkSectionNumbers(List<Page> pages)
  {
    var found = new List<(int Number, Line Line)>();
    foreach (var p in pages)
    {
      var inEntry = InEntry(p);
      var (_, bottom, _) = EdgeRows(p);
      var heights = p.Lines.Where(l => l.Role == Role.Body).Select(l => (double)(l.Box[3] - l.Box[1])).Order().ToList();
      if (heights.Count == 0) heights = [1.0];
      var h = heights[heights.Count / 2];
      for (var i = 0; i < p.Lines.Count; i++)
      {
        var line = p.Lines[i];
        var m = SectionNumber.Match(line.Text);
        if (m.Success && !inEntry.Contains(i) && !bottom.Contains(line) && line.Role is Role.Body or Role.Heading &&
            line.Box[2] - line.Box[0] < 3 * h && SetApart(p, line, h))
          found.Add((int.Parse(ToAscii(m.Groups[1].Value)), line));
      }
    }
    var rising = found.Zip(found.Skip(1)).Count(x => x.Second.Number > x.First.Number);
    if (found.Count < 2 || rising < 0.5 * (found.Count - 1)) return;
    foreach (var (_, line) in found)
    {
      line.Role = Role.Heading;
      line.Start = true;
    }
  }

  /// <summary>The lines with no text above them, and those with no text below them, in their own column; and the
  /// typical line height. Compared by identity.</summary>
  private static (HashSet<Line> First, HashSet<Line> Last, double H) EdgeRows(Page p)
  {
    if (p.Lines.Count == 0) return ([], [], 1.0);
    var heights = p.Lines.Select(l => (double)(l.Box[3] - l.Box[1])).Order().ToList();
    var h = heights[heights.Count / 2];
    bool Over(Line a, Line b)  // b is above a, in the same column
    {
      var overlap = Math.Min(a.Box[2], b.Box[2]) - Math.Max(a.Box[0], b.Box[0]);
      return overlap > 0 && b.Box[3] <= a.Box[1] + 0.3 * h;
    }
    var first = p.Lines.Where(a => !p.Lines.Any(b => !ReferenceEquals(b, a) && Over(a, b)))
      .ToHashSet();  // Line has no Equals of its own: by identity
    var last = p.Lines.Where(b => !p.Lines.Any(a => !ReferenceEquals(a, b) && Over(a, b)))
      .ToHashSet();  // Line has no Equals of its own: by identity
    return (first, last, h);
  }

  /// <summary>No running text right above or below the line (within half a line height); a heading next to it is
  /// fine.</summary>
  private static bool SetApart(Page p, Line line, double h)
  {
    foreach (var other in p.Lines)
    {
      if (ReferenceEquals(other, line) || other.Role is not (Role.Body or Role.Poetry or Role.Footnote)) continue;
      var overlap = Math.Min(line.Box[2], other.Box[2]) - Math.Max(line.Box[0], other.Box[0]);
      var gap = Math.Max(other.Box[1] - line.Box[3], line.Box[1] - other.Box[3]);
      if (overlap > -2 * h && gap < 0.5 * h) return false;
    }
    return true;
  }

  private static bool Touches(Line a, Line b)
  {
    var h = Math.Max(a.Box[3] - a.Box[1], b.Box[3] - b.Box[1]);
    var overlap = Math.Min(a.Box[2], b.Box[2]) - Math.Max(a.Box[0], b.Box[0]);
    var gap = Math.Max(a.Box[1] - b.Box[3], b.Box[1] - a.Box[3]);
    return overlap > 0 && gap < 0.5 * h;
  }

  private static double DigitShare(string text) => (double)Digit.Matches(text).Count / Math.Max(1, text.Replace(" ", "").Length);
}

/// <summary>CPython's difflib.SequenceMatcher (no junk; autojunk only matters for 200+ characters, and keys here are
/// short).</summary>
public sealed class SequenceMatcher(string a, string b)
{
  private readonly Dictionary<char, List<int>> _b2j = Enumerable.Range(0, b.Length).GroupBy(i => b[i])
    .ToDictionary(g => g.Key, g => g.ToList());

  public double RealQuickRatio() => Ratio(Math.Min(a.Length, b.Length), a.Length + b.Length);

  public double Ratio()
  {
    var matches = 0;
    var queue = new List<(int, int, int, int)> { (0, a.Length, 0, b.Length) };
    while (queue.Count > 0)
    {
      var (alo, ahi, blo, bhi) = queue[^1];
      queue.RemoveAt(queue.Count - 1);
      var (i, j, k) = LongestMatch(alo, ahi, blo, bhi);
      if (k <= 0) continue;
      matches += k;
      if (alo < i && blo < j) queue.Add((alo, i, blo, j));
      if (i + k < ahi && j + k < bhi) queue.Add((i + k, ahi, j + k, bhi));
    }
    return Ratio(matches, a.Length + b.Length);
  }

  private static double Ratio(int matches, int length) => length > 0 ? 2.0 * matches / length : 1.0;

  private (int, int, int) LongestMatch(int alo, int ahi, int blo, int bhi)
  {
    var besti = alo;
    var bestj = blo;
    var bestSize = 0;
    var j2len = new Dictionary<int, int>();
    for (var i = alo; i < ahi; i++)
    {
      var next = new Dictionary<int, int>();
      if (_b2j.TryGetValue(a[i], out var js))
      {
        foreach (var j in js)
        {
          if (j < blo) continue;
          if (j >= bhi) break;
          var k = j2len.GetValueOrDefault(j - 1) + 1;
          next[j] = k;
          if (k > bestSize)
          {
            besti = i - k + 1;
            bestj = j - k + 1;
            bestSize = k;
          }
        }
      }
      j2len = next;
    }
    return (besti, bestj, bestSize);
  }
}
