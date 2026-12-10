// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/render.py and toc.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#; the renderer keeps each chunk as blocks (what export.py reads back out of the
// XHTML) and writes the XHTML from them. See NOTICE in the repository root.
using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using static Ketab.Core.Book.Geo;

namespace Ketab.Core.Book;

public enum BlockKind { Heading, Paragraph, Couplet, Note, Code, Table, Figure, Ornament }

/// <summary>One piece of the book's text, in reading order.</summary>
public sealed class Block(
  BlockKind kind, string text = "", List<string>? parts = null, List<List<string>>? rows = null,
  List<List<int[]>>? spans = null, string src = "", string caption = "", string anchor = "")
{
  public BlockKind Kind { get; } = kind;
  public string Text { get; set; } = text;
  public List<string> Parts { get; } = parts ?? [];  // couplet: right half, left half
  public List<List<string>> Rows { get; } = rows ?? [];  // table: rows of cells, right to left
  public List<List<int[]>> Spans { get; } = spans ?? [];  // table: (rowspan, colspan) of each cell
  public string Src { get; } = src;  // figure, ornament: assets/<file>
  public string Caption { get; } = caption;
  public string Anchor { get; } = anchor;  // heading: its id in the chunk

  /// <summary>The block as the renderer's XHTML.</summary>
  public string Html() => Kind switch
  {
    BlockKind.Paragraph => $"<p>{Esc(Text)}</p>",
    BlockKind.Note => $"<aside class=\"fn\">{Esc(Text)}</aside>",
    BlockKind.Heading => $"<h3 id=\"{Anchor}\">{Esc(Text)}</h3>",
    BlockKind.Couplet => $"<div class=\"beyt\"><span>{Esc(Parts[0])}</span><span>{Esc(Parts[1])}</span></div>",
    BlockKind.Code => $"<pre>{Esc(Text)}</pre>",
    BlockKind.Table =>
      $"<table>{(Caption.Length > 0 ? $"<caption>{Esc(Caption)}</caption>" : "")}" +
      string.Concat(Rows.Select((row, r) => "<tr>" + string.Concat(row.Select((c, k) => $"<td{Span(r, k)}>{Esc(c)}</td>")) + "</tr>")) +
      "</table>",
    BlockKind.Ornament => $"<div class=\"orn\"><img src=\"{Src}\" alt=\"\"/></div>",
    _ => $"<figure><img src=\"{Src}\" alt=\"{Esc(Caption)}\"/>{(Caption.Length > 0 ? $"<figcaption>{Esc(Caption)}</figcaption>" : "")}</figure>",
  };

  private string Span(int r, int k)
  {
    if (r >= Spans.Count || k >= Spans[r].Count) return "";
    var (rowspan, colspan) = (Spans[r][k][0], Spans[r][k][1]);
    return (rowspan > 1 ? $" rowspan=\"{rowspan}\"" : "") + (colspan > 1 ? $" colspan=\"{colspan}\"" : "");
  }

  /// <summary>Python's html.escape.</summary>
  public static string Esc(string s)
  {
    var sb = new StringBuilder(s.Length);
    foreach (var c in s)
    {
      sb.Append(c switch
      {
        '&' => "&amp;",
        '<' => "&lt;",
        '>' => "&gt;",
        '"' => "&quot;",
        '\'' => "&#x27;",
        _ => c.ToString(),
      });
    }
    return sb.ToString();
  }
}

public sealed record Heading(string Text, int Chunk, string Anchor);

/// <summary>
/// Pages -> chunks of blocks, one chunk per page. A paragraph that runs over a page break stays one paragraph;
/// footnotes are placed after the paragraph they interrupt. Headings are collected for the table of contents.
/// </summary>
public sealed class BookRenderer
{
  public List<Heading> Headings { get; } = [];
  public List<List<Block>> Chunks { get; } = [];
  private readonly List<string> _para = [];  // the open paragraph's lines
  private readonly List<Block> _notes = [];  // the notes that interrupted it
  private string? _source;

  private static readonly Regex NoteStart = Rx.Of(@"^[(\[]?[0-9۰-۹٠-٩*]");
  private static readonly Regex TermNote = Rx.Of(@"^[^.:]{1,40}\.\s*[0-9۰-۹٠-٩]{1,3}\s*:");  // "Limoge .۲: ..."
  private static readonly Regex NoteInside = Rx.Of(@"\s(?=[^\s.:]{2,40}\s?\.\s*[0-9۰-۹٠-٩]{1,3}\s*:)");  // a new note
  private static readonly Regex NumberStart = Rx.Of("^[0-9۰-۹٠-٩]");
  private static readonly Regex Wordy = Rx.Of(W + "{2,}");

  public const string Css = "body{direction:rtl;font-family:serif;line-height:1.8}" +
    " .beyt{display:flex;justify-content:space-between;margin:.2em 2em} .beyt span{width:45%;text-align:center}" +
    " figure{text-align:center} figure img{max-width:100%} .orn{text-align:center} .orn img{max-height:2em}" +
    " aside.fn{font-size:.85em;border-top:1px solid #999}" +
    " table{border-collapse:collapse;margin:auto} td{border:1px solid #888;padding:.2em .5em}" +
    " pre{direction:ltr;text-align:left;background:#f4f4f4;padding:.5em;white-space:pre-wrap}";

  public List<List<Block>> Render(IReadOnlyList<Page> pages)
  {
    foreach (var page in pages)
    {
      var src = page.Source?.Pdf;
      if (Chunks.Count > 0 && src != _source) Close();  // a paragraph never runs from one file into the next
      _source = src;
      Chunks.Add(PageBlocks(page));
    }
    Close();
    return Chunks;
  }

  private void Close()
  {
    var tail = FlushParts();
    if (Chunks.Count > 0) Chunks[^1].AddRange(tail);
  }

  private List<Block> FlushParts()
  {
    var output = new List<Block>();
    if (_para.Count > 0) output.Add(new Block(BlockKind.Paragraph, string.Join(" ", _para)));
    output.AddRange(_notes);
    _para.Clear();
    _notes.Clear();
    return output;
  }

  private List<Block> PageBlocks(Page p)
  {
    var output = new List<Block>();
    var lines = p.Lines;
    var partner = new Dictionary<int, int>();
    foreach (var (a, b) in p.Pairs) partner[a] = b;
    foreach (var (a, b) in p.Pairs) partner[b] = a;
    var inAsset = p.Assets.Where(a => a.Label is "table" or "picture" && !a.Text)
      .SelectMany(a => Enumerable.Range(0, lines.Count).Where(i => ContainsCenter(a.Box.D(), lines[i].Box.D()))).ToHashSet();
    var captionOf = new Dictionary<int, int>();
    for (var k = 0; k < p.Assets.Count; k++) foreach (var i in p.Assets[k].CaptionLines) captionOf[i] = k;
    var pending = Enumerable.Range(0, p.Assets.Count).OrderBy(k => p.Assets[k].Box[1]).ToList();
    var done = new HashSet<int>();
    var code = new List<string>();  // program lines of the open code block
    void Flush() => output.AddRange(FlushParts());
    void CloseCode()
    {
      if (code.Count == 0) return;
      output.Add(new Block(BlockKind.Code, string.Join("\n", code)));
      code.Clear();
    }
    foreach (var i in p.Order)
    {
      var line = lines[i];
      if (done.Contains(i) || inAsset.Contains(i) || captionOf.ContainsKey(i) || Roles.OutOfFlow.Contains(line.Role)) continue;
      if (line.Role == Role.Footnote)
      {
        Note(line);
        continue;
      }
      // an asset goes in before the first line of running text below its top edge
      while (pending.Count > 0 && p.Assets[pending[0]].Box[1] < line.Box[1])
      {
        CloseCode();
        Flush();
        output.AddRange(AssetBlocks(p.Assets[pending[0]], lines));
        pending.RemoveAt(0);
      }
      if (line.Role == Role.Code)
      {
        Flush();
        code.Add(line.Text);
        continue;
      }
      CloseCode();
      if (line.Role == Role.Poetry && partner.TryGetValue(i, out var b))
      {
        Flush();
        done.Add(i);
        done.Add(b);
        output.Add(new Block(BlockKind.Couplet, parts: [lines[i].Text, lines[b].Text]));
      }
      else if (line.Role == Role.Heading)
      {
        Flush();
        var text = HeadingText(p, i, done);
        var anchor = $"h{Headings.Count}";
        Headings.Add(new Heading(text, Chunks.Count, anchor));
        output.Add(new Block(BlockKind.Heading, text, anchor: anchor));
      }
      else
      {
        if (line.Start || line.Role == Role.Caption) Flush();
        _para.Add(line.Text);
      }
    }
    CloseCode();
    if (pending.Count > 0)
    {
      Flush();
      foreach (var k in pending) output.AddRange(AssetBlocks(p.Assets[k], lines));
    }
    else if (_para.Count == 0)
    {
      output.AddRange(_notes);
      _notes.Clear();
    }
    return output;
  }

  /// <summary>A footnote line opens a new note when it starts with a number or marker, or is indented; otherwise it
  /// continues the last note. A line can also hold the start of the next note ('Term .2: ...').</summary>
  private void Note(Line line)
  {
    var parts = NoteInside.Split(line.Text).Where(s => !string.IsNullOrWhiteSpace(s)).ToList();
    for (var k = 0; k < parts.Count; k++)
    {
      var part = parts[k];
      if (k == 0 && _notes.Count > 0 && !line.Start && !NoteStart.IsMatch(part) && !TermNote.IsMatch(part))
        _notes[^1].Text += " " + part;
      else
        _notes.Add(new Block(BlockKind.Note, part.Trim()));
    }
  }

  /// <summary>A heading that wraps onto the next line is one heading.</summary>
  private static string HeadingText(Page p, int i, HashSet<int> done)
  {
    var line = p.Lines[i];
    var text = new StringBuilder(line.Text);
    foreach (var j in p.Order.Skip(p.Order.IndexOf(i) + 1))
    {
      var next = p.Lines[j];
      var h = line.Box[3] - line.Box[1];
      var gap = next.Box[1] - line.Box[3];
      if (next.Role != Role.Heading || done.Contains(j) || NumberStart.IsMatch(next.Text.Trim()) || !(-0.5 * h <= gap && gap < 0.8 * h)) break;
      text.Append(' ').Append(next.Text);
      done.Add(j);
      line = next;
    }
    return text.ToString();
  }

  private static List<Block> AssetBlocks(Asset a, List<Line> lines)
  {
    var caption = string.Join(" ", a.CaptionLines.Select(i => lines[i].Text));
    if (a.Label == "table" && a.Cells.Count > 0) return [new Block(BlockKind.Table, rows: a.Cells, spans: a.Spans, caption: caption)];
    if (a.Label == "ornament") return [new Block(BlockKind.Ornament, src: $"assets/{a.File}")];
    var figure = new Block(BlockKind.Figure, src: $"assets/{a.File}", caption: caption);
    return a.Text ? [figure, .. FigureText(a, lines).Select(t => new Block(BlockKind.Paragraph, t))] : [figure];
  }

  /// <summary>The labels of a text picture: columns right to left, each top to bottom, one paragraph per box.</summary>
  private static List<string> FigureText(Asset a, List<Line> lines)
  {
    var ids = Enumerable.Range(0, lines.Count)
      .Where(i => lines[i].Role == Role.FigureText && !a.CaptionLines.Contains(i) && ContainsCenter(a.Box.D(), lines[i].Box.D())).ToList();
    var boxes = lines.Select(l => l.Box.D()).ToList();
    var hm = LineHeight(ids.Select(i => boxes[i]).ToList());
    var output = new List<string>();
    foreach (var col in Rules.Columns(ids, boxes, hm))
    {
      double[]? prev = null;
      foreach (var i in col.OrderBy(i => boxes[i][1]))
      {
        var b = boxes[i];
        var joined = prev != null && b[1] - prev[3] < 0.6 * hm && Math.Min(b[2], prev[2]) > Math.Max(b[0], prev[0]);
        if (joined) output[^1] = output[^1] + " " + lines[i].Text;
        else output.Add(lines[i].Text);
        prev = b;
      }
    }
    return output.Where(t => Wordy.IsMatch(t)).ToList();  // not a lone letter or mark from the drawing
  }
}

/// <summary>One table-of-contents entry: the chunk file and anchor, its text, its level (1..3).</summary>
public sealed record TocEntry(string Href, string Text, int Level);

/// <summary>Table of contents from the headings, nested by chapter words or section numbers.</summary>
public static class Toc
{
  private static readonly Regex PersianLetter = Rx.Of("[ء-يپچژکگی]");
  private static readonly Regex BareNumber = Rx.Full(@"[0-9۰-۹٠-٩]{1,3}[.\-]?");
  private static readonly Regex SectionNumber = Rx.Of(@"^\s*((?:[0-9۰-۹٠-٩]{1,2}\s*[-–.]\s*){1,4})");
  private static readonly Regex ChapterWord = Rx.Of(@"^\s*(باب|فصل|بخش|دفتر|جلد|کتاب)\s");
  private static readonly Regex Number = Rx.Of("[0-9۰-۹٠-٩]{1,2}");
  private static readonly Regex LatinNumber = Rx.Full("[A-Za-z]?[0-9.,]+");
  private static readonly Regex LatinWord = Rx.Of("[A-Za-z]{3}");

  public static string ChunkFile(int k) => string.Create(CultureInfo.InvariantCulture, $"p{k:0000}.xhtml");

  /// <summary>Short headings only (a long 'heading' is usually a misread line); a list of pages when there are none.</summary>
  public static List<TocEntry> Of(List<Heading> headings, int nChunks)
  {
    var repeats = headings.GroupBy(h => h.Text.Trim()).ToDictionary(g => g.Key, g => g.Count());
    var keep = headings.Where(h => Worthy(h.Text.Trim(), repeats)).ToList();
    if (keep.Count == 0) return Enumerable.Range(0, nChunks).Select(k => new TocEntry(ChunkFile(k), (k + 1).ToString(CultureInfo.InvariantCulture), 1)).ToList();
    var byChapter = keep.Count(h => ChapterWord.IsMatch(h.Text.Trim())) >= 2;
    var output = new List<TocEntry>();
    var seenChapter = false;
    foreach (var h in keep)
    {
      var t = h.Text.Trim();
      var href = $"{ChunkFile(h.Chunk)}#{h.Anchor}";
      var minor = BareNumber.IsMatch(t) || (repeats.GetValueOrDefault(t) >= 2 && t.Length < 12);
      int level;
      if (byChapter)  // "Chapter ..." headings are level 1, the rest go under them
      {
        var isChapter = ChapterWord.IsMatch(t);
        level = isChapter || !seenChapter ? 1 : 2;
        seenChapter = seenChapter || isChapter;
      }
      else
      {
        var numbered = SectionNumber.Match(t);
        level = minor ? (seenChapter ? 2 : 1)
          : numbered.Success ? Math.Min(3, Number.Matches(numbered.Groups[1].Value).Count)  // "1-2-3-" gives the depth
          : 1;
        seenChapter = seenChapter || !minor;
      }
      output.Add(new TocEntry(href, t, level));
    }
    return output;
  }

  private static bool Worthy(string t, Dictionary<string, int> repeats)
  {
    if (t.Length == 0 || t.Length > 120) return false;
    if (repeats.GetValueOrDefault(t) >= 2 && t.Length < 40 && (t.EndsWith(':') || t.EndsWith('：'))) return false;  // labels
    if (LatinNumber.IsMatch(t)) return false;
    return PersianLetter.Matches(t).Count >= 2 || BareNumber.IsMatch(t) || LatinWord.IsMatch(t);
  }

  /// <summary>Nested &lt;ol&gt;; a level never goes more than one step deeper than the one before.</summary>
  public static string NavHtml(List<TocEntry> entries)
  {
    var s = new StringBuilder("<ol>");
    var depth = 1;
    for (var k = 0; k < entries.Count; k++)
    {
      var e = entries[k];
      var level = Math.Max(1, Math.Min(e.Level, k > 0 ? depth + 1 : 1));
      while (depth < level)
      {
        s.Length -= "</li>".Length;  // open a sub-list inside the previous item
        s.Append("<ol>");
        depth += 1;
      }
      while (depth > level)
      {
        s.Append("</ol></li>");
        depth -= 1;
      }
      s.Append($"<li><a href=\"{e.Href}\">{Block.Esc(e.Text)}</a></li>");
    }
    while (depth > 1)
    {
      s.Append("</ol></li>");
      depth -= 1;
    }
    return s.Append("</ol>").ToString();
  }
}
