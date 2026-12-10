// SPDX-License-Identifier: Apache-2.0
// The text layer follows iw4p/ketab-ocr src/ketab_ocr/book/searchable_pdf.py (Apache-2.0,
// https://github.com/iw4p/ketab-ocr): the same glyphless font, runs and placement. Modified: ported from Python to C#
// with a small PDF writer of our own in place of pikepdf (every page is its rendered image plus the text layer).
// See NOTICE in the repository root.
using System.Globalization;
using System.IO.Compression;
using System.Text;

namespace Ketab.Core.Book;

/// <summary>
/// Searchable PDF: each page's image with an invisible text layer in reading order. What you copy or search is our
/// reading, drawn over the printed line: one run per line in visual (left-to-right) order, in a glyphless font (every
/// character has an empty glyph and a ToUnicode entry to itself) in render mode 3 (invisible), stretched to the line.
///
/// Pages are written as they come (<see cref="AddPage"/>); <see cref="Dispose"/> writes the page tree and the
/// cross-reference table.
/// </summary>
public sealed class SearchablePdf : IDisposable
{
  private const string FontKey = "FGL";

  /// <summary>fontTools' build of the glyphless TrueType font, as in searchable_pdf._glyphless_ttf.</summary>
  private const string GlyphlessTtf =
    "AAEAAAAKAIAAAwAgT1MvMkD2QTgAAAEoAAAAYGNtYXAADABGAAABkAAAACxnbHlmAAAAAAAAAcQAAAABaGVhZC2XOOIAAACsAAAANmhoZWEDIgEuAAAA5AAAACRobXR4AfQAAAAAAYgAAAAGbG9jYQAAAAAAAAG8AAAABm1heHAAAwACAAABCAAAACBuYW1lqWij/wAAAcgAAABmcG9zdABOAAAAAAIwAAAAJgABAAAAAQAAasZeHl8PPPUAAwPoAAAAAOdAfAEAAAAA50B8AQAAAAAAAAAAAAAAAwACAAAAAAAAAAEAAAMg/zgAAAH0AAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAEAAAACAAAAAAAAAAAAAgAAAAAAAAAAAAAAAAAAAAAAAwH0AZAABQAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAPz8/PwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAAB9AAAAAAAAAAAAAIAAAADAAAAFAADAAEAAAAUAAQAGAAAAAIAAgAAAAD//wAA//8AAQAAAAAAAAAAAAAAAAAAAAAABAA2AAEAAAAAAAEACQAAAAEAAAAAAAIABwAJAAMAAQQJAAEAEgAQAAMAAQQJAAIADgAiR2x5cGhMZXNzUmVndWxhcgBHAGwAeQBwAGgATABlAHMAcwBSAGUAZwB1AGwAYQByAAAAAgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACAAAASgAA";

  private static readonly Encoding Latin1 = Encoding.Latin1;
  private readonly Stream _out;
  private long _count;
  private readonly Dictionary<int, long> _offsets = [];
  private int _next = 9;  // 1 catalog, 2 page tree, 3-8 the font
  private readonly List<int> _kids = [];

  private static string F(double v) => v.ToString("F2", CultureInfo.InvariantCulture);

  /// <summary>Identity ToUnicode CMap: every 2-byte code maps to the same code point (bfrange blocks of at most 100).</summary>
  private static string ToUnicode()
  {
    var ranges = string.Concat(new[] { (0, 100), (100, 200), (200, 256) }.Select(r =>
      $"{r.Item2 - r.Item1} beginbfrange\n" +
      string.Join("\n", Enumerable.Range(r.Item1, r.Item2 - r.Item1).Select(h => $"<{h:X2}00> <{h:X2}FF> <{h:X2}00>")) +
      "\nendbfrange\n"));
    return "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n" +
           "/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n" +
           "/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n" +
           "1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n" + ranges +
           "endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n";
  }

  private static byte[] Deflate(byte[] data)
  {
    using var b = new MemoryStream();
    using (var z = new ZLibStream(b, CompressionLevel.SmallestSize)) z.Write(data);
    return b.ToArray();
  }

  /// <summary>(box in PDF points from the top, visual text) for every line, reading order first.</summary>
  public static List<(double[] Box, string Text)> Runs(Page page, double scale)
  {
    var inOrder = page.Order.ToHashSet();
    var order = page.Order.Concat(Enumerable.Range(0, page.Lines.Count).Where(i => !inOrder.Contains(i)));
    var heights = page.Lines.Select(l => (double)(l.Box[3] - l.Box[1])).Order().ToList();
    if (heights.Count == 0) heights = [10.0];
    var band = 0.5 * heights[heights.Count / 2];
    return order.Select(i => page.Lines[i]).Where(l => l.Visual.Length > 0).Select(line =>
    {
      // a band of one height round the line's middle: every run gets the page's typical size
      var middle = (line.Box[1] + line.Box[3]) / 2.0;
      double[] box = [line.Box[0] / scale, (middle - band / 2) / scale, line.Box[2] / scale, (middle + band / 2) / scale];
      // an ASCII hyphen at the right end makes pdfium join the line to the one before
      var text = line.Visual.EndsWith('-') ? line.Visual[..^1] + "‐" : line.Visual;
      return (box, text);
    }).ToList();
  }

  /// <summary>One invisible run filling the box (PDF points, y from the top) with the text.</summary>
  private static string Run(double[] box, string text, double top)
  {
    var (x0, y0, x1, y1) = (box[0], box[1], box[2], box[3]);
    var size = Math.Max(1.0, (y1 - y0) * 0.85);
    var stretch = 100.0 * Math.Max(1.0, x1 - x0) / (text.Length * 0.5 * size);
    var baseline = top - y1 + 0.15 * (y1 - y0);
    var hex = Convert.ToHexString(Encoding.BigEndianUnicode.GetBytes(text));
    return $"BT 3 Tr /{FontKey} {F(size)} Tf {F(stretch)} Tz 1 0 0 1 {F(x0)} {F(baseline)} Tm <{hex}> Tj ET\n";
  }

  public SearchablePdf(Stream output)
  {
    _out = output;
    Write(Latin1.GetBytes("%PDF-1.7\n%âãÏÓ\n"));
    Obj(1, "<< /Type /Catalog /Pages 2 0 R >>");
    Obj(3, "<< /Type /Font /Subtype /Type0 /BaseFont /GlyphLess /Encoding /Identity-H /DescendantFonts [4 0 R] /ToUnicode 7 0 R >>");
    Obj(4, "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /GlyphLess " +
           "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /FontDescriptor 5 0 R /DW 500 /CIDToGIDMap 6 0 R >>");
    Obj(5, "<< /Type /FontDescriptor /FontName /GlyphLess /Flags 5 /FontBBox [0 -200 500 800] /ItalicAngle 0 /Ascent 800 " +
           "/Descent -200 /CapHeight 800 /StemV 80 /FontFile2 8 0 R >>");
    var map = new byte[2 * 65536];
    for (var i = 1; i < map.Length; i += 2) map[i] = 1;
    Stream(6, map, compress: true);
    Stream(7, Latin1.GetBytes(ToUnicode()), compress: true);
    var ttf = Convert.FromBase64String(GlyphlessTtf);
    Stream(8, ttf, extra: $"/Length1 {ttf.Length}");
  }

  private void Write(byte[] data)
  {
    _out.Write(data);
    _count += data.Length;
  }

  private void Obj(int n, string body)
  {
    _offsets[n] = _count;
    Write(Latin1.GetBytes($"{n} 0 obj\n{body}\nendobj\n"));
  }

  private void Stream(int n, byte[] data, bool compress = false, string extra = "")
  {
    var bytes = compress ? Deflate(data) : data;
    _offsets[n] = _count;
    var filter = compress ? " /Filter /FlateDecode" : "";
    Write(Latin1.GetBytes($"{n} 0 obj\n<< /Length {bytes.Length}{filter}{(extra.Length > 0 ? " " + extra : "")} >>\nstream\n"));
    Write(bytes);
    Write(Latin1.GetBytes("\nendstream\nendobj\n"));
  }

  /// <summary>One page: its JPEG image (width x height pixels, gray or RGB) at <paramref name="scale"/> pixels per
  /// point, and the text.</summary>
  public void AddPage(byte[] jpeg, int width, int height, bool gray, double scale, Page page)
  {
    var w = width / scale;
    var h = height / scale;
    var image = _next++;
    var content = _next++;
    var pageObj = _next++;
    _offsets[image] = _count;
    Write(Latin1.GetBytes(
      $"{image} 0 obj\n<< /Type /XObject /Subtype /Image /Width {width} /Height {height} " +
      $"/ColorSpace /{(gray ? "DeviceGray" : "DeviceRGB")} /BitsPerComponent 8 /Filter /DCTDecode /Length {jpeg.Length} >>\nstream\n"));
    Write(jpeg);
    Write(Latin1.GetBytes("\nendstream\nendobj\n"));
    var text = new StringBuilder($"q {F(w)} 0 0 {F(h)} 0 0 cm /Im0 Do Q\n");
    foreach (var (box, t) in Runs(page, scale)) text.Append(Run(box, t, h));
    Stream(content, Latin1.GetBytes(text.ToString()), compress: true);
    Obj(pageObj, $"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {F(w)} {F(h)}] " +
                 $"/Resources << /XObject << /Im0 {image} 0 R >> /Font << /{FontKey} 3 0 R >> >> /Contents {content} 0 R >>");
    _kids.Add(pageObj);
  }

  public int Pages => _kids.Count;

  public void Dispose()
  {
    Obj(2, $"<< /Type /Pages /Kids [{string.Join(" ", _kids.Select(k => $"{k} 0 R"))}] /Count {_kids.Count} >>");
    var xref = _count;
    var size = _next;
    var table = new StringBuilder($"xref\n0 {size}\n0000000000 65535 f \n");
    for (var n = 1; n < size; n++) table.Append(CultureInfo.InvariantCulture, $"{_offsets[n]:0000000000} 00000 n \n");
    table.Append($"trailer\n<< /Size {size} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n");
    Write(Latin1.GetBytes(table.ToString()));
    _out.Dispose();
  }
}
