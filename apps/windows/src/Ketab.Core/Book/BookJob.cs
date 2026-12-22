// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/convert.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#; pages are saved one by one so a conversion can stop and go on later.
// See NOTICE in the repository root.
using System.Globalization;
using System.Text.Json;
using System.Text.Json.Nodes;
using OpenCvSharp;

namespace Ketab.Core.Book;

/// <summary>The outputs book mode can write.</summary>
public enum BookFormat { Docx, Epub, Pdf, Markdown, Text }

public static class BookFormats
{
  public static string File(this BookFormat f) => f switch
  {
    BookFormat.Docx => "book.docx",
    BookFormat.Epub => "book.epub",
    BookFormat.Pdf => "searchable.pdf",
    BookFormat.Markdown => "book.md",
    _ => "book.txt",
  };
}

/// <summary>
/// One book conversion in a folder: <c>pages/&lt;name&gt;.json</c> for every analysed page and
/// <c>assets/&lt;file&gt;.png</c> for its pictures. A page already in <c>pages/</c> is not analysed again, so a
/// stopped conversion goes on where it stopped.
/// </summary>
public sealed class BookJob(string dir, string stem = "book")
{
  public string Dir { get; } = dir;
  private string PagesDir => Path.Combine(Dir, "pages");
  private string AssetsDir => Path.Combine(Dir, "assets");

  /// <summary>The page's name: <c>&lt;stem&gt;_p0003</c> for PDF page 3 (1-based).</summary>
  public string Name(int index) => string.Create(CultureInfo.InvariantCulture, $"{stem}_p{index + 1:0000}");

  private string FileOf(int index) => Path.Combine(PagesDir, $"{Name(index)}.json");

  public bool IsDone(int index) => System.IO.File.Exists(FileOf(index));

  /// <summary>Renders PDF page <paramref name="index"/> (0-based), analyses it and saves it with its pictures.</summary>
  public Page Analyze(BookModels models, PdfDocument pdf, int index, string pdfName)
  {
    var (image, scale) = pdf.Render(index);
    using (image)
    {
      using var gray = Images.ToGray(image);
      var result = Book.Analyze.AnalyzePage(models, Name(index), gray, new Source(pdfName, index, scale, HasText: false, Scan: true));
      Directory.CreateDirectory(AssetsDir);
      foreach (var (file, b) in result.Crops)
      {
        using var crop = new Mat(image, new Rect(b[0], b[1], b[2] - b[0], b[3] - b[1]));
        Cv2.ImWrite(Path.Combine(AssetsDir, file), crop);
      }
      Save(index, result.Page);
      return result.Page;
    }
  }

  private void Save(int index, Page page)
  {
    Directory.CreateDirectory(PagesDir);
    var tmp = Path.Combine(PagesDir, $"{Name(index)}.part");
    System.IO.File.WriteAllText(tmp, page.ToJson().ToJsonString(new JsonSerializerOptions { WriteIndented = false }));
    System.IO.File.Move(tmp, FileOf(index), overwrite: true);  // only a whole page counts as done
  }

  /// <summary>The lines of analysed page <paramref name="index"/> the user should look at (indices into its lines), in
  /// reading order.</summary>
  public List<int> Unsure(int index)
  {
    var page = Load(index);
    return page.Order.Where(i => page.Lines[i].Unsure).ToList();
  }

  /// <summary>The user looked at line <paramref name="line"/> of page <paramref name="index"/>: its text, corrected or
  /// not, goes into every file written from now.</summary>
  public void Check(int index, int line, string text)
  {
    var page = Load(index);
    page.Lines[line].Check(text);
    Save(index, page);
  }

  public Page Load(int index) => Page.FromJson(JsonNode.Parse(System.IO.File.ReadAllText(FileOf(index)))!);

  private byte[]? Asset(string src)
  {
    var path = Path.Combine(Dir, src);
    return System.IO.File.Exists(path) ? System.IO.File.ReadAllBytes(path) : null;
  }

  /// <summary>The book from the analysed pages (0-based, in order) into <paramref name="output"/>: one file per
  /// format. The searchable PDF draws each page again from <paramref name="pdf"/>.</summary>
  public Dictionary<BookFormat, string> Write(
    IReadOnlyList<int> indices, string title, IReadOnlySet<BookFormat> formats, PdfDocument pdf, string output,
    Action<int>? onPdfPage = null)
  {
    var pages = indices.Select(Load).ToList();
    Directory.CreateDirectory(output);
    var written = new Dictionary<BookFormat, string>();
    if (formats.Contains(BookFormat.Pdf))
    {
      // before the book-level fixes: the text layer needs only lines, order and boxes
      var file = Path.Combine(output, BookFormat.Pdf.File());
      using (var searchable = new SearchablePdf(new BufferedStream(System.IO.File.Create(file))))
      {
        for (var k = 0; k < pages.Count; k++)
        {
          var (image, scale) = pdf.Render(pages[k].Source!.Index);
          using (image)
          {
            Cv2.ImEncode(".jpg", image, out var jpeg, [new ImageEncodingParam(ImwriteFlags.JpegQuality, 80)]);
            searchable.AddPage(jpeg, image.Cols, image.Rows, gray: false, scale, pages[k]);
          }
          onPdfPage?.Invoke(k);
        }
      }
      written[BookFormat.Pdf] = file;
    }
    var book = BookText.Of(pages, title);
    foreach (var format in Enum.GetValues<BookFormat>().Where(formats.Contains))
    {
      if (format == BookFormat.Pdf) continue;
      var file = Path.Combine(output, format.File());
      switch (format)
      {
        case BookFormat.Docx:
          using (var s = System.IO.File.Create(file)) Docx.Write(s, book, Asset);
          break;
        case BookFormat.Epub:
          var used = pages.SelectMany(p => p.Assets.Select(a => a.File)).Distinct().Order(StringComparer.Ordinal);
          var assets = used.Select(name => (name, data: Asset($"assets/{name}"))).Where(x => x.data != null)
            .ToDictionary(x => x.name, x => x.data!);
          using (var s = System.IO.File.Create(file)) Epub.Write(s, book, assets);
          break;
        case BookFormat.Markdown:
          System.IO.File.WriteAllText(file, Markdown.Of(book));
          break;
        case BookFormat.Text:
          System.IO.File.WriteAllText(file, Markdown.Text(book));
          break;
      }
      written[format] = file;
    }
    return written;
  }
}
