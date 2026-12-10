// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/export.py and epub.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#; plain text added. See NOTICE in the repository root.
using System.Globalization;
using System.IO.Compression;
using System.Text;
using System.Text.RegularExpressions;

namespace Ketab.Core.Book;

/// <summary>The book's text, ready to write: chunks of blocks (one per page), the table of contents, the title.</summary>
public sealed class BookText(string title, List<List<Block>> chunks, List<TocEntry> toc)
{
  public string Title { get; } = title;
  public List<List<Block>> Chunks { get; } = chunks;
  public List<TocEntry> Toc { get; } = toc;

  public IEnumerable<Block> Blocks => Chunks.SelectMany(c => c);

  /// <summary>Heading anchor -> level (1..3) as in the table of contents; headings left out of it are level 3.</summary>
  public Dictionary<string, int> Levels()
  {
    var levels = new Dictionary<string, int>();
    foreach (var e in Toc.Where(e => e.Href.Contains('#'))) levels[e.Href[(e.Href.IndexOf('#') + 1)..]] = e.Level;
    return levels;
  }

  /// <summary>Book-level fixes, then the text (pages must be in book order).</summary>
  public static BookText Of(List<Page> pages, string title)
  {
    BookRules.FixBook(pages);
    var renderer = new BookRenderer();
    var chunks = renderer.Render(pages);
    return new BookText(title, chunks, Book.Toc.Of(renderer.Headings, chunks.Count));
  }
}

/// <summary>One position of a table's full grid.</summary>
public sealed record Slot(string Text, int Cell, bool Top, bool Left, int Rows);

public static class Grid
{
  /// <summary>Rows of cells with spans -> the full grid, right to left (an empty slot where no cell reaches).</summary>
  public static List<List<Slot>> Of(List<List<string>> rows, List<List<int[]>> spans)
  {
    var output = new Dictionary<(int, int), Slot>();
    var n = 0;
    for (var r = 0; r < rows.Count; r++)
    {
      var c = 0;
      for (var k = 0; k < rows[r].Count; k++)
      {
        while (output.ContainsKey((r, c))) c += 1;
        var s = r < spans.Count && k < spans[r].Count ? spans[r][k] : null;
        var rowspan = s?[0] ?? 1;
        var colspan = s?[1] ?? 1;
        for (var dr = 0; dr < rowspan; dr++)
        {
          for (var dc = 0; dc < colspan; dc++) output[(r + dr, c + dc)] = new Slot(rows[r][k], n, dr == 0, dc == 0, rowspan);
        }
        n += 1;
        c += colspan;
      }
    }
    if (output.Count == 0) return [];
    var height = output.Keys.Max(p => p.Item1) + 1;
    var width = output.Keys.Max(p => p.Item2) + 1;
    var blank = n;
    var grid = new List<List<Slot>>();
    for (var r = 0; r < height; r++)
    {
      var row = new List<Slot>();
      for (var c = 0; c < width; c++) row.Add(output.TryGetValue((r, c), out var slot) ? slot : new Slot("", blank++, true, true, 1));
      grid.Add(row);
    }
    return grid;
  }
}

// ---------------------------------------------------------------- Markdown and plain text

public static class Markdown
{
  private static readonly Regex Special = Rx.Of(@"([\\`*_\[\]<>|])");
  private static readonly Regex BlockStart = Rx.Of(@"^(\s*)([#>+\-=]|[0-9]+[.)])");  // Markdown counts ASCII digits only
  private static readonly Regex Space = Rx.Of(@"[\s  -     　]+");

  private static string Words(string text) => string.Join(" ", Space.Split(text).Where(w => w.Length > 0));

  public static string Md(string text)
  {
    var t = Special.Replace(Words(text), m => "\\" + m.Groups[1].Value);
    return BlockStart.Replace(t, m => m.Groups[1].Value + "\\" + m.Groups[2].Value);
  }

  public static string Of(BookText book)
  {
    var levels = book.Levels();
    var output = new List<string>();
    if (book.Title.Length > 0) output.Add($"# {Md(book.Title)}");
    foreach (var b in book.Blocks)
    {
      switch (b.Kind)
      {
        case BlockKind.Heading:
          output.Add(new string('#', 1 + levels.GetValueOrDefault(b.Anchor, 3)) + " " + Md(b.Text));
          break;
        case BlockKind.Paragraph:
          output.Add(Md(b.Text));
          break;
        case BlockKind.Couplet:
          output.Add(string.Join("  \n", b.Parts.Select(Md)));  // one hemistich per line
          break;
        case BlockKind.Note:
          output.Add("> " + Md(b.Text));
          break;
        case BlockKind.Code:
          var fence = b.Text.Contains("```") ? "````" : "```";
          output.Add($"{fence}\n{b.Text}\n{fence}");
          break;
        case BlockKind.Table when b.Rows.Count > 0:  // no merged cells in Markdown: a merged cell's text once
          var rows = Grid.Of(b.Rows, b.Spans).Select(r => r.Select(s => s.Top && s.Left ? Md(s.Text) : "").ToList()).ToList();
          var width = rows.Max(r => r.Count);
          var table = new List<string> { "| " + string.Join(" | ", rows[0]) + " |", "|" + string.Concat(Enumerable.Repeat(" --- |", width)) };
          table.AddRange(rows.Skip(1).Select(r => "| " + string.Join(" | ", r) + " |"));
          if (b.Caption.Length > 0) output.Add(Md(b.Caption));
          output.Add(string.Join("\n", table));
          break;
        case BlockKind.Figure:
          output.Add($"![{Md(b.Caption)}]({b.Src})" + (b.Caption.Length > 0 ? $"\n\n{Md(b.Caption)}" : ""));
          break;
        case BlockKind.Ornament:
          output.Add("* * *");
          break;
      }
    }
    return string.Join("\n\n", output.Where(s => !string.IsNullOrWhiteSpace(s))) + "\n";
  }

  /// <summary>Plain text: paragraphs and headings separated by blank lines, a couplet's halves on two lines, table
  /// rows with their cells separated by tabs; pictures are left out (their captions stay).</summary>
  public static string Text(BookText book)
  {
    var output = new List<string>();
    if (book.Title.Length > 0) output.Add(book.Title);
    foreach (var b in book.Blocks)
    {
      switch (b.Kind)
      {
        case BlockKind.Heading or BlockKind.Paragraph or BlockKind.Note or BlockKind.Code:
          output.Add(b.Text);
          break;
        case BlockKind.Couplet:
          output.Add(string.Join("\n", b.Parts));
          break;
        case BlockKind.Table:
          output.Add(string.Join("\n", new[] { b.Caption }.Where(c => c.Length > 0).Concat(b.Rows.Select(r => string.Join("\t", r)))));
          break;
        case BlockKind.Figure when b.Caption.Length > 0:
          output.Add(b.Caption);
          break;
      }
    }
    return string.Join("\n\n", output.Where(s => !string.IsNullOrWhiteSpace(s))) + "\n";
  }
}

// ---------------------------------------------------------------- zip helpers

/// <summary>A zip file; <c>stored</c> entries are not compressed (an EPUB's mimetype must be). Write it to a seekable
/// stream: then no entry has a data descriptor.</summary>
internal sealed class Zip(Stream output) : IDisposable
{
  private readonly ZipArchive _zip = new(output, ZipArchiveMode.Create, leaveOpen: true);

  public void Put(string name, byte[] data, bool stored = false)
  {
    var entry = _zip.CreateEntry(name, stored ? CompressionLevel.NoCompression : CompressionLevel.Optimal);
    using var s = entry.Open();
    s.Write(data);
  }

  public void Put(string name, string text, bool stored = false) => Put(name, Encoding.UTF8.GetBytes(text), stored);

  public void Dispose() => _zip.Dispose();

  public static string UtcNow() => DateTime.UtcNow.ToString("yyyy-MM-dd'T'HH:mm:ss'Z'", CultureInfo.InvariantCulture);
}

// ---------------------------------------------------------------- EPUB

/// <summary>EPUB 3: one XHTML file per page chunk, a nested table of contents, right-to-left page progression.</summary>
public static class Epub
{
  private const string Xhtml =
    "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"fa\" dir=\"rtl\">" +
    "<head><title>{0}</title><link rel=\"stylesheet\" href=\"style.css\"/></head><body>{1}</body></html>";

  /// <summary><paramref name="assets"/>: image file name -> PNG bytes (referenced as assets/&lt;name&gt; in the chunks).</summary>
  public static void Write(Stream output, BookText book, IReadOnlyDictionary<string, byte[]> assets)
  {
    var items = new StringBuilder();
    var spine = new StringBuilder();
    using var z = new Zip(output);
    z.Put("mimetype", "application/epub+zip", stored: true);  // must be first, uncompressed
    z.Put("META-INF/container.xml",
      "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>" +
      "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
    for (var k = 0; k < book.Chunks.Count; k++)
    {
      var file = Book.Toc.ChunkFile(k);
      z.Put($"OEBPS/{file}", string.Format(CultureInfo.InvariantCulture, Xhtml, k + 1, string.Join("\n", book.Chunks[k].Select(b => b.Html()))));
      items.Append($"<item id=\"p{k}\" href=\"{file}\" media-type=\"application/xhtml+xml\"/>");
      spine.Append($"<itemref idref=\"p{k}\"/>");
    }
    var sorted = assets.OrderBy(a => a.Key, StringComparer.Ordinal).ToList();
    for (var k = 0; k < sorted.Count; k++)
    {
      z.Put($"OEBPS/assets/{sorted[k].Key}", sorted[k].Value);
      items.Append($"<item id=\"a{k}\" href=\"assets/{Block.Esc(sorted[k].Key)}\" media-type=\"image/png\"/>");
    }
    z.Put("OEBPS/style.css", BookRenderer.Css);
    z.Put("OEBPS/nav.xhtml",
      "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">" +
      $"<head><title>{Block.Esc(book.Title)}</title></head><body><nav epub:type=\"toc\">{Book.Toc.NavHtml(book.Toc)}</nav></body></html>");
    z.Put("OEBPS/content.opf",
      "<?xml version=\"1.0\" encoding=\"utf-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">" +
      $"<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:uuid:{Guid.NewGuid()}</dc:identifier>" +
      $"<dc:title>{Block.Esc(book.Title)}</dc:title><dc:language>fa</dc:language>" +
      $"<meta property=\"dcterms:modified\">{Zip.UtcNow()}</meta></metadata>" +
      "<manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>" +
      $"<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>{items}</manifest>" +
      $"<spine page-progression-direction=\"rtl\">{spine}</spine></package>");
  }
}

// ---------------------------------------------------------------- Word

/// <summary>The book as a Word document: plain WordprocessingML, right-to-left paragraphs and tables, Latin runs left
/// to right, headings that nest like the table of contents, couplets as a two-column table without borders.</summary>
public static class Docx
{
  private const string WNs = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
    "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
    "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
    "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
    "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"";
  private const string Font = "Times New Roman";  // has Persian letters on Windows and macOS
  private static readonly Regex Latin = Rx.Of(@"[A-Za-z](?:[A-Za-z0-9 .,:;'""()\-/&%+=?!]*[A-Za-z0-9)%.])?");
  private static readonly Regex BadXml = Rx.Of(@"[\x00-\x08\x0b\x0c\x0e-\x1f￾￿]");
  private const double EmuPerPixel = 914400.0 / 200;  // crops are rendered at about 200 dpi
  private const int TextWidthEmu = (int)(6.2 * 914400);  // A4 with 1-inch margins

  private static string X(string text) =>
    BadXml.Replace(text, "").Replace("&", "&amp;").Replace("<", "&lt;").Replace(">", "&gt;").Replace("\"", "&quot;");

  /// <summary>Runs of the text: Latin stretches left to right, the rest right to left.</summary>
  private static string Runs(string text, bool rtl = true)
  {
    static string Run(string t, bool rightToLeft) =>
      $"<w:r>{(rightToLeft ? "<w:rPr><w:rtl/></w:rPr>" : "")}<w:t xml:space=\"preserve\">{X(t)}</w:t></w:r>";
    if (!rtl) return Run(text, false);
    var output = new StringBuilder();
    var pos = 0;
    foreach (Match m in Latin.Matches(text))
    {
      if (m.Index > pos) output.Append(Run(text[pos..m.Index], true));
      output.Append(Run(m.Value, false));
      pos = m.Index + m.Length;
    }
    if (pos < text.Length) output.Append(Run(text[pos..], true));
    return output.ToString();
  }

  private static string Para(string text, string? style = null, bool rtl = true, string extra = "")
  {
    var ppr = (style != null ? $"<w:pStyle w:val=\"{style}\"/>" : "") + extra;
    return $"<w:p>{(ppr.Length > 0 ? $"<w:pPr>{ppr}</w:pPr>" : "")}{Runs(text, rtl)}</w:p>";
  }

  private static string Cell(string content, int width, string merge = "") =>
    $"<w:tc><w:tcPr><w:tcW w:w=\"{width}\" w:type=\"dxa\"/>{merge}</w:tcPr>{content}</w:tc>";

  private static string Table(List<List<string>> rows, bool borders, string? cellStyle, List<List<int[]>>? spans = null)
  {
    var full = Grid.Of(rows, spans ?? []);
    var width = full.Max(r => r.Count);
    const int total = 9000;  // twentieths of a point: the A4 text width
    var col = total / width;
    var tblBorders = borders
      ? string.Concat(new[] { "top", "left", "bottom", "right", "insideH", "insideV" }
        .Select(s => $"<w:{s} w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"888888\"/>"))
      : "";
    var output = new StringBuilder(
      $"<w:tbl><w:tblPr><w:bidiVisual/><w:tblW w:w=\"{total}\" w:type=\"dxa\"/><w:jc w:val=\"center\"/>" +
      $"<w:tblBorders>{tblBorders}</w:tblBorders><w:tblLayout w:type=\"fixed\"/></w:tblPr>" +
      $"<w:tblGrid>{string.Concat(Enumerable.Repeat($"<w:gridCol w:w=\"{col}\"/>", width))}</w:tblGrid>");
    foreach (var r in full)
    {
      output.Append("<w:tr>");
      var c = 0;
      while (c < r.Count)
      {
        var slot = r[c];
        var n = 1;
        while (c + n < r.Count && r[c + n].Cell == slot.Cell) n += 1;
        var merge = (n > 1 ? $"<w:gridSpan w:val=\"{n}\"/>" : "") +
                    (slot.Rows == 1 ? "" : slot.Top ? "<w:vMerge w:val=\"restart\"/>" : "<w:vMerge/>");
        output.Append(Cell(Para(slot.Top ? slot.Text : "", cellStyle), col * n, merge));
        c += n;
      }
      output.Append("</w:tr>");
    }
    return output.Append("</w:tbl>").ToString();
  }

  private static string Picture(string rel, int k, (int W, int H) size, double maxHeight, string alt)
  {
    var cx = size.W * EmuPerPixel;
    var cy = size.H * EmuPerPixel;
    var shrink = Math.Min(1.0, Math.Min(TextWidthEmu / cx, maxHeight * 914400 / cy));
    var w = (int)(cx * shrink);
    var h = (int)(cy * shrink);
    return "<w:p><w:pPr><w:pStyle w:val=\"Figure\"/></w:pPr><w:r><w:drawing>" +
           $"<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"{w}\" cy=\"{h}\"/>" +
           $"<wp:docPr id=\"{k}\" name=\"Picture {k}\" descr=\"{X(alt)}\"/>" +
           "<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>" +
           "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>" +
           $"<pic:nvPicPr><pic:cNvPr id=\"{k}\" name=\"Picture {k}\"/><pic:cNvPicPr/></pic:nvPicPr>" +
           $"<pic:blipFill><a:blip r:embed=\"{rel}\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
           $"<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"{w}\" cy=\"{h}\"/></a:xfrm>" +
           "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>" +
           "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>";
  }

  private static string Style(string sid, string name, string ppr = "", string rpr = "", string based = "Normal", string extra = "")
  {
    var @base = based.Length > 0 ? $"<w:basedOn w:val=\"{based}\"/>" : "";
    return $"<w:style w:type=\"paragraph\" w:styleId=\"{sid}\"><w:name w:val=\"{name}\"/>{@base}{extra}<w:qFormat/>" +
           $"<w:pPr>{ppr}</w:pPr><w:rPr>{rpr}</w:rPr></w:style>";
  }

  private static string HeadingStyle(int level, int size) => Style(
    $"Heading{level}", $"heading {level}",
    $"<w:keepNext/><w:spacing w:before=\"360\" w:after=\"120\"/><w:outlineLvl w:val=\"{level - 1}\"/>",
    $"<w:b/><w:bCs/><w:sz w:val=\"{size}\"/><w:szCs w:val=\"{size}\"/>",
    extra: "<w:next w:val=\"Normal\"/>");

  private static readonly string Styles =
    $"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles {WNs}>" +
    "<w:docDefaults><w:rPrDefault><w:rPr>" +
    $"<w:rFonts w:ascii=\"{Font}\" w:hAnsi=\"{Font}\" w:cs=\"{Font}\" w:eastAsia=\"{Font}\"/>" +
    "<w:sz w:val=\"24\"/><w:szCs w:val=\"28\"/><w:lang w:val=\"en-US\" w:bidi=\"fa-IR\"/>" +
    "</w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>" +
    "<w:bidi/><w:spacing w:after=\"120\" w:line=\"360\" w:lineRule=\"auto\"/><w:jc w:val=\"both\"/>" +
    "</w:pPr></w:pPrDefault></w:docDefaults>" +
    ReplaceFirst(Style("Normal", "Normal", based: ""), "<w:style w:type=\"paragraph\"", "<w:style w:type=\"paragraph\" w:default=\"1\"") +
    Style("Title", "Title", "<w:spacing w:after=\"480\"/><w:jc w:val=\"center\"/>", "<w:b/><w:bCs/><w:szCs w:val=\"48\"/>") +
    HeadingStyle(1, 40) + HeadingStyle(2, 34) + HeadingStyle(3, 30) +
    Style("Verse", "Verse", "<w:spacing w:after=\"0\"/><w:jc w:val=\"center\"/>") +
    Style("Note", "Footnote", "<w:pBdr><w:top w:val=\"single\" w:sz=\"4\" w:space=\"4\" w:color=\"999999\"/></w:pBdr>",
      "<w:sz w:val=\"20\"/><w:szCs w:val=\"22\"/>") +
    Style("Code", "Code",
      "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F4F4F4\"/><w:bidi w:val=\"0\"/>" +
      "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/><w:jc w:val=\"left\"/>",
      "<w:rFonts w:ascii=\"Courier New\" w:hAnsi=\"Courier New\" w:cs=\"Courier New\"/><w:sz w:val=\"20\"/>") +
    Style("TableText", "Table text", "<w:spacing w:after=\"0\"/><w:jc w:val=\"center\"/>") +
    Style("Figure", "Figure", "<w:keepNext/><w:jc w:val=\"center\"/>") +
    Style("Caption", "caption", "<w:jc w:val=\"center\"/>", "<w:i/><w:iCs/><w:sz w:val=\"20\"/><w:szCs w:val=\"22\"/>") +
    "</w:styles>";

  private static string ReplaceFirst(string s, string a, string b)
  {
    var i = s.IndexOf(a, StringComparison.Ordinal);
    return i < 0 ? s : s[..i] + b + s[(i + a.Length)..];
  }

  /// <summary>Width and height of a PNG, from its header.</summary>
  private static (int, int) PngSize(byte[] data)
  {
    int Int(int at) => (data[at] << 24) | (data[at + 1] << 16) | (data[at + 2] << 8) | data[at + 3];
    return (Int(16), Int(20));
  }

  /// <summary><paramref name="image"/>: the PNG bytes of an asset by its src (assets/&lt;file&gt;), or null when it
  /// is missing.</summary>
  public static void Write(Stream output, BookText book, Func<string, byte[]?> image)
  {
    var levels = book.Levels();
    var body = new List<string>();
    if (book.Title.Length > 0) body.Add(Para(book.Title, "Title"));
    var media = new List<(string Src, string Rel, byte[] Png)>();  // in order of first use
    var verses = new List<List<string>>();
    void CloseVerses()
    {
      if (verses.Count == 0) return;
      body.Add(Table(verses.ToList(), borders: false, cellStyle: "Verse"));
      body.Add(Para("", extra: "<w:spacing w:after=\"0\"/>"));  // Word needs a paragraph between tables
      verses.Clear();
    }
    (string Rel, byte[] Png)? Rel(string src)
    {
      var found = media.FindIndex(m => m.Src == src);
      if (found >= 0) return (media[found].Rel, media[found].Png);
      var png = image(src);
      if (png == null) return null;
      media.Add((src, $"rIdImg{media.Count + 1}", png));
      return (media[^1].Rel, png);
    }
    foreach (var b in book.Blocks)
    {
      if (b.Kind != BlockKind.Couplet) CloseVerses();
      switch (b.Kind)
      {
        case BlockKind.Heading:
          body.Add(Para(b.Text, $"Heading{levels.GetValueOrDefault(b.Anchor, 3)}"));
          break;
        case BlockKind.Paragraph:
          body.Add(Para(b.Text));
          break;
        case BlockKind.Couplet:
          verses.Add(b.Parts);
          break;
        case BlockKind.Note:
          body.Add(Para(b.Text, "Note"));
          break;
        case BlockKind.Code:
          foreach (var line in b.Text.Split('\n')) body.Add(Para(line, "Code", rtl: false));
          break;
        case BlockKind.Table when b.Rows.Count > 0:
          if (b.Caption.Length > 0) body.Add(Para(b.Caption, "Caption"));
          body.Add(Table(b.Rows, borders: true, cellStyle: "TableText", spans: b.Spans));
          body.Add(Para("", extra: "<w:spacing w:after=\"0\"/>"));
          break;
        case BlockKind.Figure or BlockKind.Ornament:
          if (Rel(b.Src) is not { } rel) break;
          var maxHeight = b.Kind == BlockKind.Figure ? 8.0 : 0.5;
          body.Add(Picture(rel.Rel, body.Count + 1, PngSize(rel.Png), maxHeight, b.Caption));
          if (b.Caption.Length > 0) body.Add(Para(b.Caption, "Caption"));
          break;
      }
    }
    CloseVerses();
    const string section = "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
      "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>" +
      "<w:bidi/></w:sectPr>";
    var document = $"<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document {WNs}><w:body>" +
                   string.Concat(body) + section + "</w:body></w:document>";
    var rels = string.Concat(media.Select((m, k) =>
      $"<Relationship Id=\"{m.Rel}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image{k + 1}.png\"/>"));
    using var z = new Zip(output);
    z.Put("[Content_Types].xml",
      "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
      "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
      "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/>" +
      "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
      "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
      "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/></Types>");
    z.Put("_rels/.rels",
      "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
      "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
      "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/></Relationships>");
    z.Put("docProps/core.xml",
      "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
      "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" " +
      "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">" +
      $"<dc:title>{X(book.Title)}</dc:title><dc:language>fa-IR</dc:language><dc:creator>Ketab OCR</dc:creator>" +
      $"<dcterms:modified xsi:type=\"dcterms:W3CDTF\">{Zip.UtcNow()}</dcterms:modified></cp:coreProperties>");
    z.Put("word/_rels/document.xml.rels",
      "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
      $"<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>{rels}</Relationships>");
    z.Put("word/document.xml", document);
    z.Put("word/styles.xml", Styles);
    for (var k = 0; k < media.Count; k++) z.Put($"word/media/image{k + 1}.png", media[k].Png, stored: true);
  }
}
