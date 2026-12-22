// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/layout/analyze.py, layout/assets.py, lines/detect.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.
using System.Globalization;
using System.Text.RegularExpressions;
using OpenCvSharp;
using static Ketab.Core.Book.Geo;

namespace Ketab.Core.Book;

/// <summary>The models book mode runs on every page.</summary>
public sealed class BookModels(
  KetabOcr reader, LayoutDetector layout, CoupletModel couplets, EnglishReader? english = null, TableModel? tables = null)
  : IDisposable
{
  public KetabOcr Reader { get; } = reader;  // with the line finder
  public LayoutDetector Layout { get; } = layout;
  public CoupletModel Couplets { get; } = couplets;
  public EnglishReader? English { get; } = english;
  public TableModel? Tables { get; } = tables;

  public void Dispose()
  {
    Reader.Dispose();
    Layout.Dispose();
    Couplets.Dispose();
    English?.Dispose();
    Tables?.Dispose();
  }
}

/// <summary>One analysed page and the boxes (page pixels, with margin) of its asset crops by file name.</summary>
public sealed record AnalyzedPage(Page Page, Dictionary<string, int[]> Crops);

/// <summary>
/// Page image in, structured page out:
/// 1. lines: the line finder boxes every text line;
/// 2. regions: the layout detector finds pictures, tables, formulas, ornaments and text regions;
/// 3. text: Ketab OCR reads every line; lines it reads as English go to the English reader too;
/// 4. layout: rules + the detector's regions give roles, reading order and paragraph starts; the footnote separator
///    rule and the watermark test adjust roles; the couplet model pairs the halves of verse lines;
/// 5. assets: picture/table crops, table cells, captions linked to their picture.
/// </summary>
public static class Analyze
{
  private static readonly HashSet<string> AssetLabels = ["picture", "table", "formula", "ornament"];
  private const double AssetMinScore = 0.5;
  private static readonly HashSet<string> FigureLabels = ["picture"];
  private const string CodeChars = @"[\x20-\x7e“”’‘]";
  private static readonly Regex CodeLine = Rx.Full($@"^{CodeChars}*[=()\[\]{{}}:;#""']{CodeChars}*$");
  private static readonly Regex Statement = Rx.Full(
    $@"^{CodeChars}*({W}\s*[-+*/%]?=\s*\S|^\s*(import|from|def|class|return|#include|public|private)\b|;\s*$){CodeChars}*$");
  private static readonly HashSet<Role> NeverVerse = [Role.Code, Role.Table, Role.FigureText, Role.PageNumber];
  private static readonly Dictionary<string, Role> RegionRole = new()
  {
    ["text"] = Role.Body, ["list_item"] = Role.Body, ["formula"] = Role.Body, ["code"] = Role.Code,
    ["section_header"] = Role.Heading, ["title"] = Role.Heading, ["page_header"] = Role.Header,
    ["page_footer"] = Role.PageNumber, ["footnote"] = Role.Footnote, ["caption"] = Role.Caption,
    ["table"] = Role.Table, ["picture"] = Role.FigureText,
  };
  private const int WatermarkLo = 205;  // faint grey print: no real line falls in this band
  private const int WatermarkHi = 235;
  private const int TextPictureLines = 8;
  private const double TextPictureShare = 0.6;
  private const int SnippetLines = 8;
  private const int FewLinesMax = 2;  // FEW_LINES
  private const double TextCover = 0.5;
  private const double TextInk = 0.85;
  private const double WholePage = 0.85;
  private static readonly Regex Word = Rx.Of("[ء-يٱ-ۓۺ-ۼ]{2,}");
  private static readonly Regex Letters = Rx.Of(@"[\p{L}\p{Nl}\p{No}]{2,}");
  private const string Digits = "[0-9۰-۹٠-٩]+";
  private static readonly Regex PageOf = Rx.Full(
    $@"^[\s\-–—]*(?:(?:صفحه|page)\s*{Digits}(?:\s*(?:از|of|/)\s*{Digits})?|{Digits}\s*(?:از|of)\s*{Digits})[\s\-–—]*$",
    RegexOptions.IgnoreCase);
  private static readonly Regex BareNumber = Rx.Full($@"^[\s\-–—]*{Digits}[\s\-–—]*$");

  /// <summary>What the models see on a page, before any layout decision.</summary>
  public sealed record Detections(
    List<double[]> Boxes,
    List<string> Texts,  // logical order
    List<string> Visuals,  // visual order, as the reader saw the line
    List<double> Confidences,  // how sure the reader was of each line
    HashSet<int> English,  // lines read by the English reader
    List<Region> Regions);

  /// <summary><paramref name="gray"/>: the page as an 8-bit Mat.</summary>
  public static AnalyzedPage AnalyzePage(BookModels models, string name, Mat gray, Source? source = null)
  {
    var g = ToGray(gray);
    return BuildPage(name, gray, g, Detect(models, gray, g), models.Couplets, source, models.Tables);
  }

  public static Gray ToGray(Mat mat) => new(mat.Cols, mat.Rows, Images.Bytes(mat));

  public static Detections Detect(BookModels models, Mat gray, Gray g)
  {
    var boxes = Boxes.PartOverlaps(models.Reader.DetectLines(gray).Select(b => Box(b.X0, b.Y0, b.X1, b.Y1)).ToList(), gray);
    var regions = models.Layout.Detect(g);
    var (texts, visuals, confidences, english) = Read(models, gray, boxes);
    var joined = Boxes.VerseRows(boxes, texts);
    if (!ReferenceEquals(joined, boxes))  // a page of couplets with half-lines in pieces: read the joined lines
    {
      boxes = joined;
      (texts, visuals, confidences, english) = Read(models, gray, boxes);
    }
    return new Detections(boxes, texts, visuals, confidences, english, regions);
  }

  private static (List<string>, List<string>, List<double>, HashSet<int>) Read(BookModels models, Mat gray, List<double[]> boxes)
  {
    var crops = boxes.Select(b => LineCrop(gray, b)).ToList();
    var reads = crops.Count == 0 ? [] : models.Reader.Recognize(crops, crop: true, split: false);
    var texts = reads.Select(r => r.Text).ToList();
    var visuals = reads.Select(r => r.Visual).ToList();
    var confidences = reads.Select(r => (double)r.Confidence).ToList();
    var english = new HashSet<int>();
    if (models.English is { } reader)
    {
      for (var i = 0; i < reads.Count; i++)
      {
        if (!EnglishReader.LooksEnglish(reads[i].Visual)) continue;
        var (text, confidence) = reader.Read(crops[i]);
        if (text.Length > 0 && confidence > reads[i].Confidence)
        {
          texts[i] = text;
          visuals[i] = text;
          confidences[i] = confidence;
          english.Add(i);
        }
      }
    }
    crops.ForEach(c => c.Dispose());
    return (texts, visuals, confidences, english);
  }

  /// <summary>The line with a margin: 0.3 line heights left and right, 0.1 above and below; past the image's edge the
  /// margin is paper, as the reader saw in training.</summary>
  public static Mat LineCrop(Mat gray, double[] b)
  {
    var height = gray.Rows;
    var width = gray.Cols;
    var h = Math.Max(4.0, b[3] - b[1]);
    int[] want = [PyRound(b[0] - 0.3 * h), PyRound(b[1] - 0.1 * h), PyRound(b[2] + 0.3 * h), PyRound(b[3] + 0.1 * h)];
    var x0 = Math.Max(0, want[0]);
    var y0 = Math.Max(0, want[1]);
    var x1 = Math.Min(width, want[2]);
    var y1 = Math.Min(height, want[3]);
    Mat crop;
    using (var view = new Mat(gray, new Rect(x0, y0, Math.Max(x0, x1) - x0, Math.Max(y0, y1) - y0))) crop = view.Clone();
    int[] pad = [y0 - want[1], want[3] - y1, x0 - want[0], want[2] - x1];  // top, bottom, left, right
    if (crop.Total() > 0 && pad.Any(p => p > 0))
    {
      var pixels = Images.Bytes(crop);
      var paper = (int)Numerics.Percentile(Numerics.Histogram(pixels), pixels.Length, 90.0);
      var output = new Mat();
      Cv2.CopyMakeBorder(crop, output, Math.Max(0, pad[0]), Math.Max(0, pad[1]), Math.Max(0, pad[2]), Math.Max(0, pad[3]),
        BorderTypes.Constant, new Scalar(paper));
      crop.Dispose();
      return output;
    }
    return crop;
  }

  public static AnalyzedPage BuildPage(
    string name, Mat mat, Gray gray, Detections det, CoupletModel couplets, Source? source, TableModel? tables)
  {
    var width = gray.Width;
    var height = gray.Height;
    var texty = TextPictures(det.Regions, det.Boxes, det.Texts, (double)width * height);
    var tabular = TablesSeenAsPictures(det.Regions, det.Boxes, det.Texts);
    tabular.UnionWith(CoveredByText(det.Regions, det.Boxes, det.Texts, mat, gray));
    var regions = det.Regions.Where(r => !(texty.Contains(r) && Area(r.Box) >= WholePage * width * height) && !tabular.Contains(r)).ToList();
    StructureResult layout;
    List<Role> roles;
    if (FewLines(det.Boxes, height))
    {
      regions = [];
      layout = Plain(det.Boxes);
      roles = layout.Roles;
    }
    else
    {
      layout = Structure(det.Boxes, det.Texts, regions, gray, couplets);
      roles = layout.Roles.Select((r, i) => PageOf.IsMatch(det.Texts[i]) ? Role.PageNumber : r).ToList();
    }
    var lines = Enumerable.Range(0, det.Boxes.Count).Select(i => new Line(
      det.Boxes[i].Select(PyRound).ToArray(), det.Texts[i], det.Visuals[i], roles[i], layout.Starts.Contains(i),
      det.English.Contains(i) ? "english" : "ketab", det.Confidences[i])).ToList();
    var (assets, crops) = Assets(name, mat, width, height, regions, det.Boxes, det.Texts, texty, tables);
    LinkCaptions(assets, lines, height);
    var page = new Page(name, width, height, lines, layout.Order, layout.Pairs, assets, source, layout.Entries);
    return new AnalyzedPage(page, crops);
  }

  public sealed record StructureResult(
    List<Role> Roles, List<int> Order, HashSet<int> Starts, List<(int, int)> Pairs, List<(int, int)> Entries);

  /// <summary>Roles, reading order, paragraph starts and couplets from the lines, their text and the detector's
  /// regions.</summary>
  public static StructureResult Structure(
    List<double[]> boxes, List<string> texts, List<Region> regions, Gray gray, CoupletModel couplets)
  {
    double width = gray.Width, height = gray.Height;
    var hints = Enumerable.Range(0, boxes.Count).ToDictionary(i => i, i => Hint(boxes[i], regions));
    var figures = regions.Where(r => FigureLabels.Contains(r.Label) && r.Score >= AssetMinScore).Select(r => r.Box).ToList();
    var @base = Rules.Run(boxes, texts, width, height, hints, figures);
    var roles = Enumerable.Range(0, boxes.Count).Select(i => @base.Roles.GetValueOrDefault(i, Role.Body)).ToList();
    if (boxes.Count > 0)
    {
      var assets = regions.Where(r => r.Label is "table" or "picture" && r.Score >= AssetMinScore).Select(r => r.Box).ToList();
      var rules = Footnotes.SeparatorRules(gray);
      var spread = Rules.SplitSpread(boxes, width, height);
      var parts = spread is { } s ? new[] { s.Right, s.Left } : [Enumerable.Range(0, boxes.Count).ToList()];
      foreach (var ids in parts)  // each page on its own
      {
        var found = Footnotes.ApplySeparatorRule(
          ids.Select((i, k) => (k, i)).ToDictionary(x => x.k, x => roles[x.i]), ids.Select(i => boxes[i]).ToList(), gray, rules,
          assets);
        for (var k = 0; k < ids.Count; k++) roles[ids[k]] = found[k];
      }
      DropWatermarks(roles, boxes, gray);
      ExtendCode(roles, boxes, texts);
    }
    var pairs = Couplets(couplets.Pairs(boxes, texts, width, height, regions, @base), roles, @base, texts);
    foreach (var (a, b) in pairs)
    {
      roles[a] = Role.Poetry;
      roles[b] = Role.Poetry;
    }
    var order = PairsInOrder(@base.Order, pairs.Where(p => Rtl(texts[p.Item1]) && Rtl(texts[p.Item2])).ToList());
    return new StructureResult(roles, order, @base.Starts, pairs, @base.Entries);
  }

  /// <summary>An image of at most FewLinesMax lines stacked one above the other (a screenshot crop, a button, a lone
  /// number), no taller than SnippetLines line heights. Book rules (page numbers, list marks, blocks, pictures) misread
  /// such crops. Two lines side by side (a couplet) are not.</summary>
  private static bool FewLines(List<double[]> boxes, int height)
  {
    if (boxes.Count == 0 || boxes.Count > FewLinesMax || height > SnippetLines * LineHeight(boxes)) return false;
    if (boxes.Count == 2)
    {
      var sorted = boxes.OrderBy(b => b[1]).ToList();
      var (a, b) = (sorted[0], sorted[1]);
      if (b[1] < a[3] - 0.3 * (a[3] - a[1])) return false;
    }
    return true;
  }

  /// <summary>Lines top to bottom, all body text, one paragraph.</summary>
  private static StructureResult Plain(List<double[]> boxes)
  {
    var order = Enumerable.Range(0, boxes.Count).OrderBy(i => boxes[i][1]).ToList();
    return new StructureResult(boxes.Select(_ => Role.Body).ToList(), order, [order[0]], [], []);
  }

  /// <summary>More Persian or Arabic letters than Latin ones: a line read right to left.</summary>
  private static bool Rtl(string? text)
  {
    var t = text ?? "";
    return t.Count(c => c >= '\u0600' && c <= '\u06FF') > t.Count(c => c is >= 'A' and <= 'Z' or >= 'a' and <= 'z');
  }

  /// <summary>The reading order with each couplet as right half then left half, where the first of the two stood. The
  /// rules may have missed a couplet the model found, ordering its halves as two separate lines. Only right-to-left
  /// pairs are passed in: Latin side-by-side lines (answer options) keep the rules' order.</summary>
  private static List<int> PairsInOrder(List<int> order, List<(int, int)> pairs)
  {
    var output = new List<int>(order);
    foreach (var (right, left) in pairs)
    {
      if (!output.Contains(right) || !output.Contains(left)) continue;
      var at = Math.Min(output.IndexOf(right), output.IndexOf(left));
      output = output.Where(i => i != right && i != left).ToList();
      output.InsertRange(at, [right, left]);
    }
    return output;
  }

  /// <summary>Code the detector missed: stacked statements are a code block, and program-like lines next to code are
  /// code.</summary>
  private static void ExtendCode(List<Role> roles, List<double[]> boxes, List<string> texts)
  {
    var h = LineHeight(boxes);
    bool Stacked(int i, int j)
    {
      var b = boxes[i];
      var c = boxes[j];
      return Math.Min(b[2], c[2]) - Math.Max(b[0], c[0]) > 0 && Math.Max(b[1] - c[3], c[1] - b[3]) < 0.8 * h;
    }
    var statements = Enumerable.Range(0, roles.Count)
      .Where(i => roles[i] is Role.Body or Role.Footnote or Role.Caption && Statement.IsMatch(texts[i])).ToList();
    var toCode = statements.Where(i => statements.Any(j => j != i && Stacked(i, j))).ToList();
    foreach (var i in toCode) roles[i] = Role.Code;
    var grew = true;
    while (grew)
    {
      grew = false;
      var code = Enumerable.Range(0, roles.Count).Where(i => roles[i] == Role.Code).ToList();
      for (var i = 0; i < roles.Count; i++)
      {
        if (roles[i] is Role.Code or Role.Heading or Role.PageNumber or Role.Header || !CodeLine.IsMatch(texts[i])) continue;
        if (code.Any(j => Stacked(i, j)))
        {
          roles[i] = Role.Code;
          grew = true;
        }
      }
    }
  }

  /// <summary>The model's couplets, minus lines that can't be verse, and none when the paired rows don't rhyme.</summary>
  private static List<(int, int)> Couplets(List<(int, int)> found, List<Role> roles, Rules.Layout @base, List<string> texts)
  {
    var inEntry = @base.Entries.SelectMany(e => new[] { e.Title, e.Number }).ToHashSet();
    var pairs = found.Where(p => !new[] { p.Item1, p.Item2 }.Any(i => NeverVerse.Contains(roles[i]) || inEntry.Contains(i))).ToList();
    return Rules.IsVerse(pairs, texts) == false ? [] : pairs;
  }

  private static Role Hint(double[] box, List<Region> regions)
  {
    var hits = regions.Where(r => ContainsCenter(r.Box, box)).ToList();
    if (hits.Count == 0) return Role.Body;
    return RegionRole.GetValueOrDefault(hits.MinBy(r => Area(r.Box))!.Label, Role.Other);
  }

  /// <summary>Faint repeated watermark text (light grey) on a page that also has dark text is not part of the book.</summary>
  private static void DropWatermarks(List<Role> roles, List<double[]> boxes, Gray gray)
  {
    var ink = boxes.Select(b =>
    {
      var x0 = Math.Max(0, (int)b[0]);
      var y0 = Math.Max(0, (int)b[1]);
      var x1 = Math.Min(gray.Width, (int)b[2]);
      var y1 = Math.Min(gray.Height, (int)b[3]);
      if (!(b[3] > b[1] && b[2] > b[0] && x1 > x0 && y1 > y0)) return 255.0;
      var hist = new int[256];
      for (var y = y0; y < y1; y++) for (var x = x0; x < x1; x++) hist[gray[x, y]]++;
      return Numerics.Percentile(hist, (x1 - x0) * (y1 - y0), 3.0);
    }).ToList();
    if (ink.Min() >= 150) return;
    for (var i = 0; i < roles.Count; i++) if (WatermarkLo < ink[i] && ink[i] < WatermarkHi) roles[i] = Role.Other;
  }

  private static (int Wordy, int Inside) WordyLines(Region r, List<double[]> boxes, List<string> texts)
  {
    var inside = Enumerable.Range(0, boxes.Count).Where(i => ContainsCenter(r.Box, boxes[i])).ToList();
    return (inside.Count(i => Word.Matches(texts[i]).Count >= 2), inside.Count);
  }

  /// <summary>The picture regions that are made of text lines (an org chart, scanned text). A picture covering the
  /// whole image (WholePage of pageArea: a screenshot crop the detector took for a picture) needs only one line with a
  /// Persian/Arabic word, as long as such lines are most of its lines.</summary>
  private static HashSet<Region> TextPictures(List<Region> regions, List<double[]> boxes, List<string> texts, double pageArea = 0) =>
    regions.Where(r =>
    {
      if (r.Label != "picture" || r.Score < AssetMinScore) return false;
      var (wordy, inside) = WordyLines(r, boxes, texts);
      if (wordy >= TextPictureLines && wordy >= TextPictureShare * inside) return true;
      if (pageArea == 0 || Area(r.Box) < WholePage * pageArea) return false;
      var worded = Enumerable.Range(0, boxes.Count).Count(i => ContainsCenter(r.Box, boxes[i]) && Word.IsMatch(texts[i]));
      return worded > 0 && worded >= TextPictureShare * inside;
    }).ToHashSet();

  /// <summary>Picture regions also found as a table that hold enough lines of words: the table is kept.</summary>
  private static HashSet<Region> TablesSeenAsPictures(List<Region> regions, List<double[]> boxes, List<string> texts)
  {
    var tables = regions.Where(r => r.Label == "table" && r.Score >= AssetMinScore).ToList();
    return regions.Where(r => r.Label == "picture" && tables.Any(t => Iou(r.Box, t.Box) > 0.6) &&
                              WordyLines(r, boxes, texts).Wordy >= TextPictureLines).ToHashSet();
  }

  /// <summary>In an image of a few lines (a cut-out paragraph): the picture and ornament regions that are really
  /// text, and pictures too unsure to be kept as an image (their lines must not vanish either).</summary>
  private static HashSet<Region> CoveredByText(List<Region> regions, List<double[]> boxes, List<string> texts, Mat mat, Gray gray)
  {
    var height = gray.Height;
    var width = gray.Width;
    var pictures = regions.Where(r => r.Label is "picture" or "ornament").ToList();
    if (boxes.Count == 0 || pictures.Count == 0 || height > SnippetLines * LineHeight(boxes)) return [];
    double threshold;
    using (var ignored = new Mat()) threshold = Cv2.Threshold(mat, ignored, 0, 255, ThresholdTypes.Binary | ThresholdTypes.Otsu);
    var ink = gray.Data.Select(p => p <= threshold).ToArray();
    var inLines = new bool[width * height];
    foreach (var b in boxes)
    {
      for (var y = (int)Math.Max(0.0, b[1]); y < Math.Min(height, (int)Math.Ceiling(b[3])); y++)
      {
        for (var x = (int)Math.Max(0.0, b[0]); x < Math.Min(width, (int)Math.Ceiling(b[2])); x++) inLines[y * width + x] = true;
      }
    }
    int[] Bounds(Region r) =>
    [
      (int)Math.Max(0.0, r.Box[0]), (int)Math.Max(0.0, r.Box[1]), Math.Min(width, (int)Math.Ceiling(r.Box[2])),
      Math.Min(height, (int)Math.Ceiling(r.Box[3])),
    ];
    double Share(Region r)
    {
      var bb = Bounds(r);
      int total = 0, inside = 0;
      for (var y = bb[1]; y < bb[3]; y++)
      {
        for (var x = bb[0]; x < bb[2]; x++)
        {
          if (!ink[y * width + x]) continue;
          total++;
          if (inLines[y * width + x]) inside++;
        }
      }
      return total > 0 ? (double)inside / total : 0.0;
    }
    double Cover(Region r)
    {
      var bb = Bounds(r);
      if (bb[3] <= bb[1] || bb[2] <= bb[0]) return 0.0;
      var n = 0;
      for (var y = bb[1]; y < bb[3]; y++) for (var x = bb[0]; x < bb[2]; x++) if (inLines[y * width + x]) n++;
      return (double)n / ((bb[3] - bb[1]) * (bb[2] - bb[0]));
    }
    bool Wordy(Region r)
    {
      var inside = Enumerable.Range(0, boxes.Count).Where(i => ContainsCenter(r.Box, boxes[i])).ToList();
      var n = inside.Count(i => Letters.IsMatch(texts[i]));
      return inside.Count > 0 && n >= TextPictureShare * inside.Count;
    }
    var weak = pictures.Where(r => r.Score < AssetMinScore).ToHashSet();
    var text = pictures.Where(r => (Share(r) >= TextInk || Cover(r) >= TextCover) && Wordy(r)).ToList();
    if (text.Count == 0) return weak;
    weak.UnionWith(pictures.Where(r => text.Contains(r) || (Share(r) >= TextInk && text.Any(t => Inside(r, t)))));
    return weak;
  }

  private static bool Inside(Region a, Region b) =>
    a.Box[0] >= b.Box[0] - 2 && a.Box[1] >= b.Box[1] - 2 && a.Box[2] <= b.Box[2] + 2 && a.Box[3] <= b.Box[3] + 2;

  /// <summary>Pictures, tables, formulas and ornaments (a region found twice is kept once, under its surer label).</summary>
  private static (List<Asset>, Dictionary<string, int[]>) Assets(
    string name, Mat mat, int width, int height, List<Region> regions, List<double[]> boxes, List<string> texts,
    HashSet<Region> texty, TableModel? tableModel)
  {
    var kept = new List<Region>();
    foreach (var r in regions.Where(r => AssetLabels.Contains(r.Label) && r.Score >= AssetMinScore).OrderBy(r => -r.Score))
    {
      if (!kept.Any(k => Iou(k.Box, r.Box) > 0.6)) kept.Add(r);
    }
    var assets = new List<Asset>();
    var crops = new Dictionary<string, int[]>();
    foreach (var r in kept.OrderBy(r => r.Box[1]))
    {
      var b = r.Box.Select(v => (int)v).ToArray();
      var file = string.Create(CultureInfo.InvariantCulture, $"{name}_{assets.Count:00}_{r.Label}.png");
      crops[file] = AssetCropBox(b, width, height);
      var asset = new Asset(r.Label, b, file, Math.Floor(r.Score * 1000 + 0.5) / 1000.0, text: texty.Contains(r));
      if (r.Label == "table")
      {
        var inside = Enumerable.Range(0, boxes.Count).Where(i => ContainsCenter(b.D(), boxes[i])).ToList();
        var found = tableModel == null
          ? null
          : TableModel.GridTable(tableModel.Cells(mat, b), inside.Select(i => boxes[i]).ToList(), inside.Select(i => texts[i]).ToList());
        if (found != null)
        {
          asset.Cells = found.Rows;
          asset.Spans = found.Spans;
        }
        else
        {
          asset.Cells = TableModel.CellsFromText(inside.Select(i => boxes[i]).ToList(), inside.Select(i => texts[i]).ToList());
        }
      }
      assets.Add(asset);
    }
    return (assets, crops);
  }

  /// <summary>An asset's box with a 4-pixel margin, inside the page.</summary>
  public static int[] AssetCropBox(int[] b, int width, int height) =>
    [Math.Max(0, b[0] - 4), Math.Max(0, b[1] - 4), Math.Min(width, b[2] + 4), Math.Min(height, b[3] + 4)];

  /// <summary>Each caption line goes to an asset just above or below it that overlaps it horizontally; with two or
  /// more assets of a kind, the side that gives more captions an asset wins.</summary>
  private static void LinkCaptions(List<Asset> assets, List<Line> lines, int height)
  {
    var captions = Enumerable.Range(0, lines.Count).Where(i => lines[i].Role == Role.Caption && !BareNumber.IsMatch(lines[i].Text)).ToList();
    foreach (var label in assets.Select(a => a.Label).Distinct().Order(StringComparer.Ordinal).Where(l => l != "ornament"))
    {
      var targets = Enumerable.Range(0, assets.Count).Where(k => assets[k].Label == label).ToList();
      var links = CaptionLinks(captions, targets, assets, lines, height, "near");
      if (targets.Count >= 2)
      {
        var below = CaptionLinks(captions, targets, assets, lines, height, "below");
        var above = CaptionLinks(captions, targets, assets, lines, height, "above");
        if (below.Count != above.Count) links = above.Count > below.Count ? above : below;
      }
      foreach (var (i, k) in links) assets[k].CaptionLines.Add(i);
      captions = captions.Where(i => !links.Any(l => l.Line == i)).ToList();
    }
    foreach (var a in assets) a.CaptionLines = a.CaptionLines.OrderBy(i => lines[i].Box[1]).ToList();
  }

  private static List<(int Line, int Asset)> CaptionLinks(
    List<int> captions, List<int> targets, List<Asset> assets, List<Line> lines, int height, string side)
  {
    var output = new List<(int, int)>();
    var slack = 0.01 * height;  // a caption box may touch the asset's edge
    foreach (var i in captions)
    {
      var b = lines[i].Box;
      (int Gap, int K)? best = null;
      foreach (var k in targets)
      {
        var a = assets[k].Box;
        var under = b[1] - a[3];
        var over = a[1] - b[3];
        var gap = side switch
        {
          "below" => under,
          "above" => over,
          _ => Math.Min(Math.Abs(under), Math.Abs(over)),
        };
        var overlap = Math.Min(b[2], a[2]) - Math.Max(b[0], a[0]);
        if (overlap > 0 && -slack < gap && gap < 0.12 * height && (best == null || gap < best.Value.Gap)) best = (gap, k);
      }
      if (best != null) output.Add((i, best.Value.K));
    }
    return output;
  }
}
