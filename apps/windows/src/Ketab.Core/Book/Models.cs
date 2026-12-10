// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/layout_detector.py, couplets.py, english.py and tables.py
// (Apache-2.0, https://github.com/iw4p/ketab-ocr). The resize in PilResize follows Pillow's resampling (MIT-CMU
// licence). Modified: ported from Python to C#. See NOTICE in the repository root.
using System.Globalization;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.ML.OnnxRuntime;
using OpenCvSharp;
using static Ketab.Core.Book.Geo;

namespace Ketab.Core.Book;

/// <summary>A page region found by the layout detector. Compared by identity, like the Python objects.</summary>
public sealed class Region(string label, double[] box, double score)
{
  public string Label { get; } = label;
  public double[] Box { get; } = box;
  public double Score { get; } = score;
}

internal static class Onnx
{
  /// <summary><paramref name="model"/>: the .onnx file.</summary>
  public static InferenceSession Session(string model, int threads) => new(model, KetabOcr.Options(threads));

  /// <summary>Runs the model on float inputs; every output as (values, shape).</summary>
  public static List<(float[] Values, long[] Shape)> Run(
    this InferenceSession session, params (string Name, float[] Values, long[] Shape)[] inputs)
  {
    var values = inputs.Select(i => OrtValue.CreateTensorValueFromMemory(i.Values, i.Shape)).ToArray();
    try
    {
      using var options = new RunOptions();
      using var result = session.Run(options, inputs.Select(i => i.Name).ToArray(), values, session.OutputNames);
      return result.Select(r => (r.GetTensorDataAsSpan<float>().ToArray(), r.GetTensorTypeAndShape().Shape)).ToList();
    }
    finally
    {
      foreach (var v in values) v.Dispose();
    }
  }
}

/// <summary>
/// Layout detector: an RT-DETRv2 model (a fine-tune of Docling's Heron, Apache-2.0). It finds page regions (text,
/// heading, footnote, picture, table, formula, ...). Post-processing is RT-DETR's: sigmoid scores, the top
/// (query, class) pairs, boxes from relative centre/size to page pixels.
/// </summary>
public sealed class LayoutDetector : IDisposable
{
  private readonly InferenceSession _session;
  private readonly double _threshold;
  private readonly List<string> _labels;
  private readonly int _size;

  public LayoutDetector(string model, int threads = 0, double threshold = 0.3)
  {
    _session = Onnx.Session(model, threads);
    _threshold = threshold;
    var meta = _session.ModelMetadata.CustomMetadataMap;
    _labels = JsonSerializer.Deserialize<List<string>>(meta["labels"])!;
    _size = meta.TryGetValue("input_size", out var s) ? int.Parse(s) : 640;
  }

  public List<Region> Detect(Gray page)
  {
    var small = PilResize.Bilinear(page, _size, _size);
    var plane = small.Length;
    var x = new float[3 * plane];
    for (var c = 0; c < 3; c++) for (var i = 0; i < plane; i++) x[c * plane + i] = small[i] / 255f;
    var outputs = _session.Run(("image", x, [1, 3, _size, _size]));
    var (logits, logitsShape) = outputs[0];
    var boxes = outputs[1].Values;
    var nClasses = (int)logitsShape[2];
    var nQueries = (int)logitsShape[1];
    var scores = new float[nQueries * nClasses];
    for (var i = 0; i < scores.Length; i++) scores[i] = 1f / (1f + MathF.Exp(-logits[i]));
    var top = Enumerable.Range(0, scores.Length).OrderByDescending(i => scores[i]).Take(nQueries);  // stable
    double w = page.Width, h = page.Height;
    return top.Where(k => scores[k] > _threshold).Select(k =>
    {
      var q = k / nClasses;
      double cx = boxes[q * 4], cy = boxes[q * 4 + 1], bw = boxes[q * 4 + 2], bh = boxes[q * 4 + 3];
      return new Region(_labels[k % nClasses],
        Box((cx - bw / 2) * w, (cy - bh / 2) * h, (cx + bw / 2) * w, (cy + bh / 2) * h), scores[k]);
    }).ToList();
  }

  public void Dispose() => _session.Dispose();
}

/// <summary>Pillow's <c>Image.resize(..., BILINEAR)</c> for one 8-bit channel: a triangle filter widened when
/// shrinking, in fixed point, horizontal pass first.</summary>
public static class PilResize
{
  private const int PrecisionBits = 32 - 8 - 2;

  private sealed record Coeffs(int[] Bounds, int[] K, int KSize);

  private static Coeffs Make(int inSize, int outSize)
  {
    var scale = (double)inSize / outSize;
    var filterScale = Math.Max(1.0, scale);
    var support = 1.0 * filterScale;
    var kSize = (int)Math.Ceiling(support) * 2 + 1;
    var k = new int[outSize * kSize];
    var bounds = new int[outSize * 2];
    var ss = 1.0 / filterScale;
    var weights = new double[kSize];
    for (var xx = 0; xx < outSize; xx++)
    {
      var center = (xx + 0.5) * scale;
      var xmin = Math.Max((int)(center - support + 0.5), 0);
      var xmax = Math.Min((int)(center + support + 0.5), inSize) - xmin;
      var ww = 0.0;
      for (var x = 0; x < xmax; x++)
      {
        var t = Math.Abs((x + xmin - center + 0.5) * ss);
        var w = t < 1.0 ? 1.0 - t : 0.0;
        weights[x] = w;
        ww += w;
      }
      for (var x = 0; x < xmax; x++)
      {
        var w = ww != 0.0 ? weights[x] / ww : 0.0;
        k[xx * kSize + x] = w < 0 ? (int)(-0.5 + w * (1 << PrecisionBits)) : (int)(0.5 + w * (1 << PrecisionBits));
      }
      bounds[xx * 2] = xmin;
      bounds[xx * 2 + 1] = xmax;
    }
    return new Coeffs(bounds, k, kSize);
  }

  private static byte Clip8(int v) => (byte)Math.Clamp(v >> PrecisionBits, 0, 255);

  public static byte[] Bilinear(Gray src, int outW, int outH)
  {
    var w = src.Width;
    var h = src.Height;
    var data = src.Data;
    if (outW != w)
    {
      var c = Make(w, outW);
      var output = new byte[outW * h];
      for (var y = 0; y < h; y++)
      {
        for (var xx = 0; xx < outW; xx++)
        {
          var xmin = c.Bounds[xx * 2];
          var xmax = c.Bounds[xx * 2 + 1];
          var ss = 1 << (PrecisionBits - 1);
          for (var x = 0; x < xmax; x++) ss += data[y * w + x + xmin] * c.K[xx * c.KSize + x];
          output[y * outW + xx] = Clip8(ss);
        }
      }
      data = output;
      w = outW;
    }
    if (outH != h)
    {
      var c = Make(h, outH);
      var output = new byte[w * outH];
      for (var yy = 0; yy < outH; yy++)
      {
        var ymin = c.Bounds[yy * 2];
        var ymax = c.Bounds[yy * 2 + 1];
        for (var x = 0; x < w; x++)
        {
          var ss = 1 << (PrecisionBits - 1);
          for (var y = 0; y < ymax; y++) ss += data[(y + ymin) * w + x] * c.K[yy * c.KSize + y];
          output[yy * w + x] = Clip8(ss);
        }
      }
      data = output;
    }
    return data;
  }
}

/// <summary>A second reader for lines Ketab OCR read as (mostly) Latin: PaddleOCR's English PP-OCRv5 mobile
/// recognizer.</summary>
public sealed class EnglishReader : IDisposable
{
  private const string PersianLetterClass = "[ء-يپچژکگی]";
  private static readonly Regex LatinLetter = Rx.Of("[A-Za-z]");
  private static readonly Regex PersianLetter = Rx.Of(PersianLetterClass);
  private static readonly Regex PersianWord = Rx.Of(PersianLetterClass + "{3}");
  public const int LineHeight = 48;
  public const int MinWidth = 320;
  public const int MaxWidth = 3200;

  private readonly InferenceSession _session;
  private readonly string _input;
  private readonly List<string> _characters;

  public EnglishReader(string model, int threads = 0)
  {
    _session = Onnx.Session(model, threads);
    _input = _session.InputMetadata.Keys.First();
    var chars = JsonSerializer.Deserialize<List<string>>(_session.ModelMetadata.CustomMetadataMap["characters"])!;
    _characters = ["", .. chars, " "];  // CTC blank first, space last
  }

  /// <summary>At least 3 Latin letters, Latin >= 70% of the letters, and no Persian word (3+ Persian letters in a
  /// row).</summary>
  public static bool LooksEnglish(string text)
  {
    var latin = LatinLetter.Matches(text).Count;
    var persian = PersianLetter.Matches(text).Count;
    return latin >= 3 && latin >= 0.7 * (latin + persian) && !PersianWord.IsMatch(text);
  }

  /// <summary>One line crop (8-bit) -> (text, confidence: mean probability of the kept characters).</summary>
  public (string Text, double Confidence) Read(Mat gray)
  {
    var h = gray.Rows;
    var w = gray.Cols;
    var width = Math.Max(MinWidth, Math.Min(MaxWidth, (int)(LineHeight * (double)w / h)));
    var resizedW = Math.Min(width, (int)Math.Ceiling(LineHeight * (double)w / h));
    using var resized = new Mat();
    Cv2.Resize(gray, resized, new Size(resizedW, LineHeight));
    var pixels = Images.Bytes(resized);
    var x = new float[3 * LineHeight * width];
    for (var c = 0; c < 3; c++)
    {
      for (var y = 0; y < LineHeight; y++)
      {
        for (var xx = 0; xx < resizedW; xx++) x[(c * LineHeight + y) * width + xx] = (pixels[y * resizedW + xx] / 255f - 0.5f) / 0.5f;
      }
    }
    var (probs, shape) = _session.Run((_input, x, [1, 3, LineHeight, width]))[0];
    var frames = (int)shape[1];
    var classes = (int)shape[2];
    var text = new StringBuilder();
    var sum = 0.0;
    var kept = 0;
    var prev = -1;
    for (var t = 0; t < frames; t++)
    {
      var best = 0;
      for (var c = 1; c < classes; c++) if (probs[t * classes + c] > probs[t * classes + best]) best = c;
      if (best != prev && best != 0)
      {
        text.Append(best < _characters.Count ? _characters[best] : "");
        sum += probs[t * classes + best];
        kept++;
      }
      prev = best;
    }
    return (text.ToString().Trim(), kept > 0 ? sum / kept : 0.0);
  }

  public void Dispose() => _session.Dispose();
}

/// <summary>
/// Couplet pairing: a small transformer over a page's lines that says which line is the other half of which. It sees
/// every line's geometry, a few text cues, the layout detector's region and the rules' own answer; two lines are a
/// couplet when each points to the other.
/// </summary>
public sealed class CoupletModel(string model, int threads = 0) : IDisposable
{
  private readonly InferenceSession _session = Onnx.Session(model, threads);

  private static readonly string[] RoleNames =
    ["body", "heading", "header", "pagenum", "footnote", "poetry", "caption", "table", "figure_text", "other"];
  private static readonly string[] RegionNames =
  [
    "text", "section_header", "page_header", "page_footer", "footnote", "caption", "picture", "table", "formula",
    "list_item", "ornament",
  ];
  private static readonly Dictionary<string, string> RegionAlias = new()
  {
    ["title"] = "section_header", ["code"] = "text", ["key_value_region"] = "text", ["form"] = "text",
    ["document_index"] = "text", ["checkbox_selected"] = "ornament", ["checkbox_unselected"] = "ornament",
  };
  private static readonly Regex FigureTag = Rx.Of("^(شکل|جدول|نمودار|تصویر|عکس|نقشه)");
  private static readonly Regex NumbersOnly = Rx.Full(@"[\s\-–—()\[\]۰-۹٠-٩0-9.:/]+");
  private static readonly Regex Numbered = Rx.Of(@"^[۰-۹0-9]+\s*[.\-)]");
  private static readonly int NBase = 33 + RegionNames.Length + 2;
  public static readonly int NFeatures = NBase + RoleNames.Length + 3;
  public const int NPairwise = 10;

  /// <summary>-> [(right half, left half)]</summary>
  public List<(int, int)> Pairs(
    IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts, double width, double height, IReadOnlyList<Region> regions,
    Rules.Layout rules)
  {
    var n = boxes.Count;
    if (n < 2) return [];
    var (f, g) = Features(boxes, texts, width, height, regions, rules);
    var scores = _session.Run(("lines", f, [1, n, NFeatures]), ("pairwise", g, [1, n, n, NPairwise]))[0].Values;
    // [n, n + 1]; column n = no partner
    var partner = new int[n];
    for (var i = 0; i < n; i++)
    {
      var best = 0;
      for (var j = 1; j <= n; j++) if (scores[i * (n + 1) + j] > scores[i * (n + 1) + best]) best = j;
      partner[i] = best;
    }
    return Enumerable.Range(0, n).Where(i => partner[i] < n && partner[partner[i]] == i && i < partner[i])
      .Select(i =>
      {
        var pair = new[] { i, partner[i] }.OrderBy(k => -boxes[k][2]).ToArray();
        return (pair[0], pair[1]);
      }).ToList();
  }

  public static (float[] F, float[] G) Features(
    IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts, double width, double height, IReadOnlyList<Region> regions,
    Rules.Layout rules)
  {
    var n = boxes.Count;
    var hm = Math.Max(4.0, LineHeight(boxes));
    var x0 = boxes.Select(b => b[0]).ToArray();
    var y0 = boxes.Select(b => b[1]).ToArray();
    var x1 = boxes.Select(b => b[2]).ToArray();
    var y1 = boxes.Select(b => b[3]).ToArray();
    var cx = Enumerable.Range(0, n).Select(i => (x0[i] + x1[i]) / 2).ToArray();
    var cy = Enumerable.Range(0, n).Select(i => (y0[i] + y1[i]) / 2).ToArray();
    var w = Enumerable.Range(0, n).Select(i => x1[i] - x0[i]).ToArray();
    var h = Enumerable.Range(0, n).Select(i => y1[i] - y0[i]).ToArray();
    var tx0 = Percentile(x0, 10.0);
    var tx1 = Percentile(x1, 90.0);
    var ty0 = y0.Min();
    var ty1 = y1.Max();
    var th = Math.Max(1.0, ty1 - ty0);
    var medianW = Median(w);
    var nf = NFeatures;
    var f = new float[n * nf];
    void Set(int i, int k, double v) => f[i * nf + k] = (float)v;
    static double Clip(double v, double lo, double hi) => Math.Clamp(v, lo, hi);
    for (var i = 0; i < n; i++)
    {
      Set(i, 0, x0[i] / width); Set(i, 1, x1[i] / width); Set(i, 2, y0[i] / height); Set(i, 3, y1[i] / height);
      Set(i, 4, w[i] / width); Set(i, 5, Clip(h[i] / hm / 3, 0.0, 3.0)); Set(i, 6, cx[i] / width); Set(i, 7, cy[i] / height);
      Set(i, 8, Clip((tx1 - x1[i]) / hm / 10, -1.0, 3.0)); Set(i, 9, Clip((x0[i] - tx0) / hm / 10, -1.0, 3.0));
      Set(i, 10, (y0[i] - ty0) / th); Set(i, 11, (ty1 - y1[i]) / th);
      Set(i, 12, Clip(w[i] / Math.Max(1.0, medianW), 0.0, 3.0));
      var up = new List<int>();
      var down = new List<int>();
      for (var j = 0; j < n; j++)
      {
        if (j == i) continue;
        var overlap = Math.Min(x1[j], x1[i]) - Math.Max(x0[j], x0[i]) > 0.3 * Math.Min(w[j], w[i]);
        if (overlap && y1[j] <= cy[i]) up.Add(j);
        if (overlap && y0[j] >= cy[i]) down.Add(j);
      }
      Set(i, 13, up.Count > 0 ? Clip((y0[i] - up.Max(j => y1[j])) / hm / 5, 0.0, 3.0) : 3.0);
      Set(i, 14, down.Count > 0 ? Clip((down.Min(j => y0[j]) - y1[i]) / hm / 5, 0.0, 3.0) : 3.0);
      var row = Enumerable.Range(0, n).Where(j => Math.Abs(cy[j] - cy[i]) < 0.5 * hm).ToList();
      Set(i, 15, row.Count / 4.0);
      Set(i, 16, row.Count(j => x1[j] > x1[i]) / 4.0);
      Set(i, 17, Clip(Median(row.Select(j => h[j]).ToList()) / Math.Max(1.0, h[i]), 0.0, 3.0));
      if (up.Count > 0)
      {
        var j = up.MaxBy(k => y1[k]);  // first of the highest, like argmax
        Set(i, 18, Clip((x1[j] - x1[i]) / hm / 5, -3.0, 3.0));
        Set(i, 19, Clip((x0[i] - x0[j]) / hm / 5, -3.0, 3.0));
        Set(i, 20, Clip(h[j] / Math.Max(1.0, h[i]), 0.0, 3.0));
      }
      if (down.Count > 0)
      {
        var j = down.MinBy(k => y0[k]);
        Set(i, 21, Clip((x1[j] - x1[i]) / hm / 5, -3.0, 3.0));
        Set(i, 22, Clip(h[j] / Math.Max(1.0, h[i]), 0.0, 3.0));
      }
      var t = texts[i].Trim();
      var cps = Bidi.CodePoints(t);
      var length = cps.Length;
      Set(i, 23, t.Length > 0 ? 1.0 : 0.0);
      Set(i, 24, Math.Min(length, 200) / 100.0);
      Set(i, 25, t.Length > 0 && NumbersOnly.IsMatch(t) ? 1.0 : 0.0);
      Set(i, 26, t.Length > 0 && cps[0] is '-' or '–' or '—' or '•' or '▪' or '*' ? 1.0 : 0.0);
      Set(i, 27, Numbered.IsMatch(t) ? 1.0 : 0.0);
      Set(i, 28, FigureTag.IsMatch(t) ? 1.0 : 0.0);
      Set(i, 29, t.EndsWith(':') ? 1.0 : 0.0);
      Set(i, 30, (double)cps.Count(c => c < 128 && char.IsLetter((char)c)) / Math.Max(1, length));
      Set(i, 31, width / height);
      Set(i, 32, n / 100.0);
    }
    for (var i = 0; i < n; i++)
    {
      var region = regions.Where(r => ContainsCenter(r.Box, boxes[i])).MinBy(r => Area(r.Box));
      if (region == null)
      {
        Set(i, 33 + RegionNames.Length, 1.0);
        continue;
      }
      var label = RegionAlias.GetValueOrDefault(region.Label, region.Label);
      var k = Array.IndexOf(RegionNames, label);
      if (k >= 0) Set(i, 33 + k, 1.0);
      Set(i, 34 + RegionNames.Length, region.Score);
    }
    // the rules' answer as input: the model learned where to trust it
    var position = new Dictionary<int, int>();
    for (var k = 0; k < rules.Order.Count; k++) position[rules.Order[k]] = k;
    var partner = new Dictionary<int, int>();
    foreach (var (a, b) in rules.Pairs) partner[a] = b;
    foreach (var (a, b) in rules.Pairs) partner[b] = a;
    for (var i = 0; i < n; i++)
    {
      var role = rules.Roles.TryGetValue(i, out var r) ? r.Value() : "body";
      Set(i, NBase + Math.Max(0, Array.IndexOf(RoleNames, role)), 1.0);
      Set(i, NBase + RoleNames.Length, rules.Starts.Contains(i) ? 1.0 : 0.0);
      Set(i, NBase + RoleNames.Length + 1, partner.ContainsKey(i) ? 1.0 : 0.0);
      Set(i, NBase + RoleNames.Length + 2, (double)position.GetValueOrDefault(i, n) / Math.Max(1, n));
    }
    var np = NPairwise;
    var g = new float[n * n * np];
    int Gi(int i, int j, int k) => (i * n + j) * np + k;
    for (var k = 0; k + 1 < rules.Order.Count; k++) g[Gi(rules.Order[k], rules.Order[k + 1], 8)] = 1f;
    foreach (var (p, q) in partner) g[Gi(p, q, 9)] = 1f;
    for (var i = 0; i < n; i++)
    {
      for (var j = 0; j < n; j++)
      {
        g[Gi(i, j, 0)] = (float)((cx[j] - cx[i]) / width);
        g[Gi(i, j, 1)] = (float)((cy[j] - cy[i]) / height);
        g[Gi(i, j, 2)] = (float)Clip((y0[j] - y1[i]) / hm / 5, -3.0, 3.0);
        g[Gi(i, j, 3)] = (float)Clip((x1[j] - x0[i]) / hm / 10, -3.0, 3.0);
        var minW = Math.Max(1.0, Math.Min(w[i], w[j]));
        var minH = Math.Max(1.0, Math.Min(h[i], h[j]));
        g[Gi(i, j, 4)] = (float)Clip((Math.Min(x1[i], x1[j]) - Math.Max(x0[i], x0[j])) / minW, -2.0, 1.0);
        g[Gi(i, j, 5)] = (float)Clip((Math.Min(y1[i], y1[j]) - Math.Max(y0[i], y0[j])) / minH, -2.0, 1.0);
        g[Gi(i, j, 6)] = (float)Clip((x1[j] - x1[i]) / hm / 10, -3.0, 3.0);
        g[Gi(i, j, 7)] = (float)Clip((x0[j] - x0[i]) / hm / 10, -3.0, 3.0);
      }
    }
    return (f, g);
  }

  public void Dispose() => _session.Dispose();
}

/// <summary>
/// Table -> rows of cells (right to left). The table model (SLANet+, PaddleOCR's table structure model in RapidAI's
/// ONNX export, Apache-2.0) gives the grid from the table's image; our reader's lines are put into the cell they
/// overlap most. Without a grid the rows and columns come from where the text sits (<see cref="CellsFromText"/>).
/// </summary>
public sealed class TableModel : IDisposable
{
  public const int Size = 488;
  private static readonly float[] Mean = [0.485f, 0.456f, 0.406f];
  private static readonly float[] Std = [0.229f, 0.224f, 0.225f];
  private static readonly HashSet<string> Td = ["<td>", "<td", "<td></td>"];
  public const int Pad = 8;

  private readonly InferenceSession _session;
  private readonly string _input;
  private readonly List<string> _tokens;

  public TableModel(string model, int threads = 0)
  {
    _session = Onnx.Session(model, threads);
    _input = _session.InputMetadata.Keys.First();
    var chars = _session.ModelMetadata.CustomMetadataMap["character"]
      .Split(["\r\n", "\n", "\r"], StringSplitOptions.None).ToList();  // Kotlin's lines()
    if (!chars.Contains("<td></td>")) chars.Add("<td></td>");
    chars.Remove("<td>");
    _tokens = ["sos", .. chars, "eos"];
  }

  public sealed record Cell(double[] Box, int Row, int Col, int Rowspan = 1, int Colspan = 1);

  /// <summary>Rows of cell text, right to left; <paramref name="Spans"/>: each cell's (rowspan, colspan) when there
  /// are merged cells.</summary>
  public sealed record Table(List<List<string>> Rows, List<List<int[]>> Spans);

  private static int SpanValue(string attr)
  {
    var digits = new string(attr.Where(char.IsDigit).ToArray());
    return digits.Length == 0 ? 1 : Math.Max(1, int.Parse(digits, CultureInfo.InvariantCulture));
  }

  public static List<Cell> Decode(
    List<string> tokens, float[] probs, int nTokens, int steps, float[] boxes, int boxSize, double side, double x0, double y0)
  {
    var seq = new List<(string Token, int K)>();
    for (var k = 0; k < steps; k++)
    {
      var best = 0;
      for (var c = 1; c < nTokens; c++) if (probs[k * nTokens + c] > probs[k * nTokens + best]) best = c;
      var token = tokens[best];
      if (token == "eos" && k > 0) break;
      if (token != "sos" && token != "eos") seq.Add((token, k));
    }
    var cells = new List<Cell>();
    var taken = new HashSet<(int, int)>();
    int row = 0, col = 0, i = 0;
    while (i < seq.Count)
    {
      var (token, k) = seq[i];
      if (token == "<tr>")
      {
        col = 0;
      }
      else if (token == "</tr>")
      {
        row += 1;
      }
      else if (Td.Contains(token))
      {
        var rowspan = 1;
        var colspan = 1;
        if (token == "<td")  // attributes until '>'
        {
          while (i + 1 < seq.Count && !seq[i + 1].Token.StartsWith('>'))
          {
            i += 1;
            var attr = seq[i].Token;
            if (attr.Contains("colspan=")) colspan = SpanValue(attr);
            else if (attr.Contains("rowspan=")) rowspan = SpanValue(attr);
          }
        }
        while (taken.Contains((row, col))) col += 1;
        var q = Enumerable.Range(0, boxSize).Select(j => boxes[k * boxSize + j] * side).ToArray();  // fractions of the square
        if (q.Any(v => v != 0.0))
        {
          var xs = q.Where((_, j) => j % 2 == 0).ToList();
          var ys = q.Where((_, j) => j % 2 == 1).ToList();
          cells.Add(new Cell(Box(xs.Min() + x0, ys.Min() + y0, xs.Max() + x0, ys.Max() + y0), row, col, rowspan, colspan));
        }
        for (var r = row; r < row + rowspan; r++) for (var c = col; c < col + colspan; c++) taken.Add((r, c));
        col += colspan;
      }
      i += 1;
    }
    return cells;
  }

  /// <summary>The model's cells filled with our lines (each to the cell it overlaps most); null without a real
  /// grid.</summary>
  public static Table? GridTable(List<Cell> cells, IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts)
  {
    if (cells.Count < 2) return null;
    var got = new Dictionary<int, List<int>>();
    for (var i = 0; i < boxes.Count; i++)
    {
      var best = 0;
      for (var k = 1; k < cells.Count; k++) if (Better(Fit(boxes[i], cells[k].Box), Fit(boxes[i], cells[best].Box))) best = k;
      if (!got.TryGetValue(best, out var list)) got[best] = list = [];
      list.Add(i);
    }
    var rows = new List<List<string>>();
    var spans = new List<List<int[]>>();
    foreach (var r in cells.Select(c => c.Row).Distinct().Order())
    {
      var ks = Enumerable.Range(0, cells.Count).Where(k => cells[k].Row == r).OrderBy(k => -cells[k].Col).ToList();  // RTL
      rows.Add(ks.Select(k => Join(got.GetValueOrDefault(k) ?? [], boxes, texts)).ToList());
      spans.Add(ks.Select(k => new[] { cells[k].Rowspan, cells[k].Colspan }).ToList());
    }
    var plain = spans.All(row => row.All(s => s[0] == 1 && s[1] == 1));
    return new Table(rows, plain ? [] : spans);
  }

  private static (double Overlap, double Distance) Fit(double[] line, double[] cell)
  {
    var overlap = Math.Max(0.0, Math.Min(line[2], cell[2]) - Math.Max(line[0], cell[0])) *
                  Math.Max(0.0, Math.Min(line[3], cell[3]) - Math.Max(line[1], cell[1]));
    var distance = Math.Abs(line[0] + line[2] - cell[0] - cell[2]) + Math.Abs(line[1] + line[3] - cell[1] - cell[3]);
    return (overlap, -distance);
  }

  private static bool Better((double, double) a, (double, double) b) => a.Item1 > b.Item1 || (a.Item1 == b.Item1 && a.Item2 > b.Item2);

  /// <summary>A cell's lines in reading order: top to bottom, right to left within a line's height.</summary>
  private static string Join(List<int> ids, IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts)
  {
    if (ids.Count == 0) return "";
    var h = Median(ids.Select(i => boxes[i][3] - boxes[i][1]).ToList());
    if (h == 0.0) h = 1.0;
    var order = ids.OrderBy(i => PyRound(boxes[i][1] / (0.7 * h))).ThenBy(i => -boxes[i][2]);
    return string.Join(" ", order.Select(i => texts[i]).Where(t => t.Length > 0)).Trim();
  }

  /// <summary>Lines inside a table -> rows (by height) x columns (by empty vertical bands), right to left.</summary>
  public static List<List<string>> CellsFromText(IReadOnlyList<double[]> boxes, IReadOnlyList<string> texts)
  {
    if (boxes.Count == 0) return [];
    var hm = Median(boxes.Select(b => b[3] - b[1]).ToList());
    var edges = ColumnEdges(boxes, hm);
    var nCols = edges.Count - 1;
    var rows = new List<(double Cy, List<int> Ids)>();
    foreach (var i in Enumerable.Range(0, boxes.Count).OrderBy(i => (boxes[i][1] + boxes[i][3]) / 2))
    {
      var cy = (boxes[i][1] + boxes[i][3]) / 2;
      var col = Column(boxes[i], edges);
      if (rows.Count > 0 && cy - rows[^1].Cy < 0.7 * hm && rows[^1].Ids.All(j => Column(boxes[j], edges) != col)) rows[^1].Ids.Add(i);
      else rows.Add((cy, [i]));
    }
    return rows.Select(row =>
    {
      var cells = Enumerable.Repeat("", nCols).ToList();
      foreach (var i in row.Ids.OrderBy(i => boxes[i][1]))
      {
        var c = Column(boxes[i], edges);
        cells[c] = $"{cells[c]} {texts[i]}".Trim();
      }
      cells.Reverse();
      return cells;
    }).ToList();
  }

  private static List<double> ColumnEdges(IReadOnlyList<double[]> boxes, double hm)
  {
    var x0 = boxes.Min(b => b[0]);
    var x1 = boxes.Max(b => b[2]);
    var cover = new int[(int)(x1 - x0) + 2];
    foreach (var b in boxes) for (var x = (int)(b[0] - x0); x <= Math.Min((int)(b[2] - x0), cover.Length - 1); x++) cover[x] += 1;
    var cuts = new List<double>();
    var run = 0;
    for (var x = 0; x < cover.Length; x++)
    {
      if (cover[x] == 0)
      {
        run += 1;
        continue;
      }
      if (run > 0.6 * hm) cuts.Add(x0 + x - run / 2.0);
      run = 0;
    }
    return [x0 - 1, .. cuts, x1 + 1];
  }

  private static int Column(double[] box, List<double> edges)
  {
    var cx = (box[0] + box[2]) / 2;
    var k = Enumerable.Range(0, edges.Count - 1).FirstOrDefault(i => edges[i] <= cx && cx <= edges[i + 1], 0);
    return Math.Clamp(k, 0, edges.Count - 2);
  }

  /// <summary>The grid of the table at <paramref name="box"/> on the page.</summary>
  public List<Cell> Cells(Mat gray, int[] box)
  {
    var height = gray.Rows;
    var width = gray.Cols;
    var x0 = Math.Max(0, box[0] - Pad);
    var y0 = Math.Max(0, box[1] - Pad);
    var x1 = Math.Min(width, box[2] + Pad);
    var y1 = Math.Min(height, box[3] + Pad);
    if (x1 <= x0 || y1 <= y0) return [];
    using var crop = new Mat(gray, new Rect(x0, y0, x1 - x0, y1 - y0));
    var h = y1 - y0;
    var w = x1 - x0;
    var ratio = (double)Size / Math.Max(h, w);
    var sw = Math.Max(1, (int)(w * ratio));
    var sh = Math.Max(1, (int)(h * ratio));
    using var small = new Mat();
    Cv2.Resize(crop, small, new OpenCvSharp.Size(sw, sh));
    var pixels = Images.Bytes(small);
    var x = new float[3 * Size * Size];
    for (var c = 0; c < 3; c++)
    {
      for (var yy = 0; yy < sh; yy++)
      {
        for (var xx = 0; xx < sw; xx++) x[(c * Size + yy) * Size + xx] = (pixels[yy * sw + xx] / 255f - Mean[c]) / Std[c];
      }
    }
    var outputs = _session.Run((_input, x, [1, 3, Size, Size]));
    var probs = outputs.First(o => (int)o.Shape[^1] == _tokens.Count);
    var boxes = outputs.First(o => !ReferenceEquals(o.Values, probs.Values));
    return Decode(_tokens, probs.Values, _tokens.Count, (int)probs.Shape[1], boxes.Values, (int)boxes.Shape[^1],
      Math.Max(h, w), x0, y0);
  }

  public void Dispose() => _session.Dispose();
}
