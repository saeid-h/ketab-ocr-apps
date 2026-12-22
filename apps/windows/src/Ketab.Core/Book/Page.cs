// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/page.py, roles.py and geometry.py (Apache-2.0,
// https://github.com/iw4p/ketab-ocr). Modified: ported from Python to C#. See NOTICE in the repository root.
using System.Text.Json.Nodes;

namespace Ketab.Core.Book;

/// <summary>What a line is on the page.</summary>
public enum Role { Body, Heading, Header, PageNumber, Footnote, Poetry, Caption, Table, FigureText, Code, Other }

public static class Roles
{
  private static readonly string[] Values =
    ["body", "heading", "header", "pagenum", "footnote", "poetry", "caption", "table", "figure_text", "code", "other"];

  public static string Value(this Role role) => Values[(int)role];

  public static Role Of(string value) => (Role)Array.IndexOf(Values, value);

  /// <summary>Lines that never go into the running text.</summary>
  public static readonly HashSet<Role> OutOfFlow = [Role.Header, Role.PageNumber, Role.FigureText, Role.Other, Role.Table];
}

/// <summary>A text line of a page; compared by identity, like the Python objects.</summary>
public sealed class Line(int[] box, string text, string visual, Role role = Role.Body, bool start = false, string reader = "ketab",
  double? confidence = null, bool @checked = false)
{
  /// <summary>Below this mean letter confidence a line is marked for checking, in every app.</summary>
  public const double LowConfidence = 0.85;

  public int[] Box { get; } = box;
  public string Text { get; private set; } = text;  // logical (reading) order
  public string Visual { get; private set; } = visual;  // left-to-right as printed, for the searchable PDF's text layer
  public Role Role { get; set; } = role;
  public bool Start { get; set; } = start;  // starts a paragraph (or a heading, footnote, couplet)
  public string Reader { get; } = reader;  // "english" when the English reader's text was kept
  public double? Confidence { get; } = confidence;  // how sure the reader was; null in pages saved before 0.3 (not in the reference)
  public bool Checked { get; private set; } = @checked;  // the user looked at the line, and corrected it or not

  /// <summary>The user should look at this line: the reader was unsure, and it goes into the running text.</summary>
  public bool Unsure => !Checked && Text.Length > 0 && Confidence < LowConfidence && !Roles.OutOfFlow.Contains(Role);

  /// <summary>The user looked at the line: <paramref name="correction"/> is its text, right as it was or corrected.</summary>
  public void Check(string correction)
  {
    Checked = true;
    if (correction == Text) return;
    Text = correction;
    Visual = Reader == "english" ? correction : Bidi.VisualLabel(correction);
  }
}

public sealed class Asset(string label, int[] box, string file, double score, bool text = false)
{
  public string Label { get; } = label;  // picture, table, formula, ornament
  public int[] Box { get; } = box;
  public string File { get; } = file;  // image file name inside the book's assets
  public double Score { get; } = score;
  public List<List<string>> Cells { get; set; } = [];  // tables: rows of cells, right to left
  public List<List<int[]>> Spans { get; set; } = [];  // tables: (rowspan, colspan) per cell (empty: all 1x1)
  public List<int> CaptionLines { get; set; } = [];
  public bool Text { get; } = text;  // a picture made mostly of text lines: its lines are output too
}

/// <summary>Where a page came from (PDF pages only).</summary>
public sealed record Source(string Pdf, int Index, double Scale, bool HasText, bool Scan);

public sealed class Page(
  string name, int width, int height, List<Line> lines, List<int> order, List<(int, int)> pairs, List<Asset> assets,
  Source? source = null, List<(int, int)>? entries = null)
{
  public string Name { get; } = name;
  public int Width { get; } = width;
  public int Height { get; } = height;
  public List<Line> Lines { get; } = lines;
  public List<int> Order { get; } = order;
  public List<(int A, int B)> Pairs { get; set; } = pairs;  // couplets: (right half, left half)
  public List<Asset> Assets { get; } = assets;
  public Source? Source { get; } = source;
  public List<(int Title, int Number)> Entries { get; } = entries ?? [];  // contents rows: (title, page number)

  public IEnumerable<Line> InOrder() => Order.Select(i => Lines[i]);

  public JsonObject ToJson() => new()
  {
    ["name"] = Name,
    ["width"] = Width,
    ["height"] = Height,
    ["lines"] = new JsonArray(Lines.Select(l =>
    {
      var o = new JsonObject
      {
        ["box"] = Ints(l.Box), ["text"] = l.Text, ["visual"] = l.Visual, ["role"] = l.Role.Value(), ["start"] = l.Start,
        ["reader"] = l.Reader,
      };
      if (l.Confidence is { } c) o["confidence"] = c;
      if (l.Checked) o["checked"] = true;
      return (JsonNode)o;
    }).ToArray()),
    ["order"] = new JsonArray(Order.Select(i => (JsonNode)i).ToArray()),
    ["pairs"] = PairsJson(Pairs),
    ["assets"] = new JsonArray(Assets.Select(a => (JsonNode)new JsonObject
    {
      ["label"] = a.Label, ["box"] = Ints(a.Box), ["file"] = a.File, ["score"] = a.Score,
      ["cells"] = new JsonArray(a.Cells.Select(r => (JsonNode)new JsonArray(r.Select(c => (JsonNode)c).ToArray())).ToArray()),
      ["spans"] = new JsonArray(a.Spans.Select(r => (JsonNode)new JsonArray(r.Select(s => (JsonNode)Ints(s)).ToArray())).ToArray()),
      ["caption_lines"] = new JsonArray(a.CaptionLines.Select(i => (JsonNode)i).ToArray()),
      ["text"] = a.Text,
    }).ToArray()),
    ["source"] = Source == null ? null : new JsonObject
    {
      ["pdf"] = Source.Pdf, ["index"] = Source.Index, ["scale"] = Source.Scale, ["has_text"] = Source.HasText,
      ["scan"] = Source.Scan,
    },
    ["entries"] = PairsJson(Entries),
  };

  private static JsonArray Ints(int[] a) => new(a.Select(v => (JsonNode)v).ToArray());

  private static JsonArray PairsJson(List<(int, int)> pairs) =>
    new(pairs.Select(p => (JsonNode)new JsonArray(p.Item1, p.Item2)).ToArray());

  private static int[] IntArray(JsonNode? a) => a!.AsArray().Select(v => v!.GetValue<int>()).ToArray();

  private static List<(int, int)> ReadPairs(JsonNode? a) =>
    a == null ? [] : a.AsArray().Select(p => (p![0]!.GetValue<int>(), p[1]!.GetValue<int>())).ToList();

  public static Page FromJson(JsonNode d)
  {
    var source = d["source"];
    return new Page(
      d["name"]!.GetValue<string>(),
      d["width"]!.GetValue<int>(),
      d["height"]!.GetValue<int>(),
      d["lines"]!.AsArray().Select(x => new Line(
        IntArray(x!["box"]), x["text"]!.GetValue<string>(), x["visual"]!.GetValue<string>(),
        Roles.Of(x["role"]!.GetValue<string>()), x["start"]!.GetValue<bool>(),
        x["reader"]?.GetValue<string>() ?? "ketab", x["confidence"]?.GetValue<double>(), x["checked"]?.GetValue<bool>() ?? false)).ToList(),
      IntArray(d["order"]).ToList(),
      ReadPairs(d["pairs"]),
      d["assets"]!.AsArray().Select(x =>
      {
        var a = new Asset(x!["label"]!.GetValue<string>(), IntArray(x["box"]), x["file"]!.GetValue<string>(),
          x["score"]!.GetValue<double>(), x["text"]!.GetValue<bool>())
        {
          Cells = x["cells"]!.AsArray().Select(r => r!.AsArray().Select(c => c!.GetValue<string>()).ToList()).ToList(),
          Spans = x["spans"]!.AsArray().Select(r => r!.AsArray().Select(IntArray).ToList()).ToList(),
          CaptionLines = IntArray(x["caption_lines"]).ToList(),
        };
        return a;
      }).ToList(),
      source == null ? null : new Source(source["pdf"]!.GetValue<string>(), source["index"]!.GetValue<int>(),
        source["scale"]!.GetValue<double>(), source["has_text"]!.GetValue<bool>(), source["scan"]!.GetValue<bool>()),
      ReadPairs(d["entries"]));
  }
}

/// <summary>Geometry (geometry.py) and numpy helpers. A box is (x0, y0, x1, y1) in page pixels, y downwards.</summary>
public static class Geo
{
  public static double[] Box(double x0, double y0, double x1, double y1) => [x0, y0, x1, y1];

  public static double[] D(this int[] b) => [b[0], b[1], b[2], b[3]];

  public static bool ContainsCenter(double[] outer, double[] inner)
  {
    var cx = (inner[0] + inner[2]) / 2;
    var cy = (inner[1] + inner[3]) / 2;
    return outer[0] <= cx && cx <= outer[2] && outer[1] <= cy && cy <= outer[3];
  }

  public static double Area(double[] b) => Math.Max(0.0, b[2] - b[0]) * Math.Max(0.0, b[3] - b[1]);

  public static double Iou(double[] a, double[] b)
  {
    var w = Math.Max(0.0, Math.Min(a[2], b[2]) - Math.Max(a[0], b[0]));
    var h = Math.Max(0.0, Math.Min(a[3], b[3]) - Math.Max(a[1], b[1]));
    var inter = w * h;
    var union = Area(a) + Area(b) - inter;
    return union > 0 ? inter / union : 0.0;
  }

  /// <summary>Typical text height: the median height of line-shaped boxes (at least 3x wider than tall), else of all.</summary>
  public static double LineHeight(IReadOnlyList<double[]> boxes)
  {
    if (boxes.Count == 0) return 0.0;
    var tall = boxes.Where(b => b[2] - b[0] > 3 * (b[3] - b[1])).Select(b => b[3] - b[1]).ToList();
    return Median(tall.Count > 0 ? tall : boxes.Select(b => b[3] - b[1]).ToList());
  }

  /// <summary>numpy's median.</summary>
  public static double Median(IReadOnlyList<double> values) => Percentile(values, 50.0);

  /// <summary>numpy's percentile (linear interpolation).</summary>
  public static double Percentile(IReadOnlyList<double> values, double q)
  {
    if (values.Count == 0) throw new ArgumentException("no values");
    var a = values.Order().ToArray();
    var index = q / 100.0 * (a.Length - 1);
    var lo = (int)Math.Floor(index);
    var hi = (int)Math.Ceiling(index);
    return a[lo] + (a[hi] - a[lo]) * (index - lo);
  }

  /// <summary>Python's round (half to even) to an int.</summary>
  public static int PyRound(double v) => Numerics.PyRound(v);

  // Python's \w, \W for str patterns (.NET's \w also counts marks and connector punctuation)
  public const string W = @"[\p{L}\p{N}_]";
  public const string NW = @"[^\p{L}\p{N}_]";

  /// <summary>Persian and Arabic-Indic digits as ASCII.</summary>
  public static string ToAscii(string s)
  {
    var chars = s.ToCharArray();
    for (var i = 0; i < chars.Length; i++)
    {
      var c = chars[i];
      if (c is >= '۰' and <= '۹') chars[i] = (char)('0' + (c - '۰'));
      else if (c is >= '٠' and <= '٩') chars[i] = (char)('0' + (c - '٠'));
    }
    return new string(chars);
  }
}
