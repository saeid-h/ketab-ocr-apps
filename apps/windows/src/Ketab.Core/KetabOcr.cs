// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.
using System.Text.Json;
using Microsoft.ML.OnnxRuntime;
using OpenCvSharp;

namespace Ketab.Core;

/// <summary>One image's result: text in logical (reading) order, as printed left to right, and the mean letter
/// confidence.</summary>
public sealed record Recognition(string Text, string Visual, float Confidence)
{
  public static readonly Recognition Empty = new("", "", 0f);
}

/// <summary>One line read from an image, and where it is in that image (pixels).</summary>
public sealed record ReadLine(Recognition Recognition, int Left, int Top, int Right, int Bottom);

/// <summary>
/// Persian OCR for printed text lines: the C# counterpart of ketab-ocr's <c>KetabOCR</c> with its line finder.
///
/// An image holding several lines one above the other is read line by line (lines joined with "\n");
/// <c>split = false</c> reads it as one line; <c>crop = false</c> uses the image exactly as given.
/// </summary>
public sealed partial class KetabOcr : IDisposable
{
  public const int DefaultLineHeight = 48;  // used when a model does not say which line height it reads
  public const int BatchPixels = 64 * 1024;
  public const int PadRight = 16;  // blank columns after each line, as the model saw in training

  // The apps send nothing: ONNX Runtime's Windows builds collect usage telemetry unless it is turned off. Every
  // session (the book models' too) is made with Options() below, so this runs before the first one.
  static KetabOcr() => OrtEnv.Instance().DisableTelemetryEvents();

  private readonly InferenceSession _session;
  private readonly LineFinder? _finder;
  public IReadOnlyList<string> Alphabet { get; }
  public int LineHeight { get; }

  /// <param name="reader">The reader model (<c>models/v10.onnx</c>): a file path.</param>
  /// <param name="lines">The line finder (<c>book/lines.onnx</c>), or null to read without it.</param>
  public KetabOcr(string reader, string? lines, int threads = 0)
  {
    _session = new InferenceSession(reader, Options(threads));
    _finder = lines == null ? null : new LineFinder(new InferenceSession(lines, Options(threads)));
    var meta = _session.ModelMetadata.CustomMetadataMap;
    Alphabet = JsonSerializer.Deserialize<List<string>>(meta["alphabet"])!;
    LineHeight = meta.TryGetValue("line_height", out var h) ? int.Parse(h) : DefaultLineHeight;
  }

  internal static SessionOptions Options(int threads)
  {
    var o = new SessionOptions { LogSeverityLevel = OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR };
    if (threads > 0) o.IntraOpNumThreads = threads;
    return o;
  }

  public Recognition Read(Mat gray, bool crop = true, bool split = true) => Recognize([gray], crop, split)[0];

  /// <summary>The image's lines one by one, with their places, top to bottom; lines with no text are left out.</summary>
  public List<ReadLine> ReadLines(Mat gray)
  {
    var crops = Preprocess.LineCropsWithBoxes(gray, true, _finder == null ? null : _finder.Detect);
    var lines = RecognizeLines(crops.Select(c => Preprocess.ScaleToHeight(c.Crop, LineHeight)).ToList());
    var output = new List<ReadLine>();
    for (var i = 0; i < crops.Count; i++)
    {
      var r = crops[i].Place;
      if (lines[i].Text.Length > 0) output.Add(new ReadLine(lines[i], r.X, r.Y, r.X + r.Width, r.Y + r.Height));
      crops[i].Crop.Dispose();
    }
    return output;
  }

  /// <summary>
  /// A whole page, as book mode reads it: every line the line finder sees, read on its own, in reading order (columns
  /// right to left, footnotes last; the book rules without the layout model). The reader's own line split
  /// (<see cref="ReadLines"/>) is made for a paragraph and finds nothing on a page with columns, pictures and a dark
  /// border. Falls back to <see cref="ReadLines"/> when the line finder finds no line.
  /// </summary>
  public List<ReadLine> ReadPage(Mat gray)
  {
    var found = DetectLines(gray);
    if (found.Count == 0) return ReadLines(gray);
    var boxes = found.Select(b => Book.Geo.Box(b.X0, b.Y0, b.X1, b.Y1)).ToList();
    var crops = boxes.Select(b => Book.Analyze.LineCrop(gray, b)).ToList();
    var reads = Recognize(crops, crop: true, split: false);
    crops.ForEach(c => c.Dispose());
    var texts = reads.Select(r => r.Text).ToList();
    var order = Book.Rules.Run(boxes, texts, gray.Cols, gray.Rows, new Dictionary<int, Book.Role>(), []).Order;
    var ids = order.Concat(Enumerable.Range(0, boxes.Count).Where(i => !order.Contains(i)));
    return ids.Where(i => texts[i].Length > 0)
      .Select(i => new ReadLine(reads[i], (int)boxes[i][0], (int)boxes[i][1], (int)boxes[i][2], (int)boxes[i][3])).ToList();
  }

  /// <summary>The line crops an image is cut into (what <see cref="Recognize"/> reads), for display and tests.</summary>
  public List<Mat> Crops(Mat gray, bool split = true) =>
    Preprocess.LineCrops(gray, split, _finder != null && split ? _finder.Detect : null);

  public List<Box> DetectLines(Mat gray) => _finder?.Detect(gray) ?? [];

  public List<Recognition> Recognize(IReadOnlyList<Mat> grays, bool crop = true, bool split = true)
  {
    var groups = new List<(int Start, int Count)>();
    var inputs = new List<(float[] Pixels, int Width)>();
    foreach (var gray in grays)
    {
      var crops = crop ? Crops(gray, split) : [gray];
      groups.Add((inputs.Count, crops.Count));
      foreach (var c in crops)
      {
        inputs.Add(Preprocess.ScaleToHeight(c, LineHeight));
        if (crop) c.Dispose();
      }
    }
    var lines = RecognizeLines(inputs);
    return groups.Select(g =>
    {
      if (g.Count == 1) return lines[g.Start];
      var parts = lines.GetRange(g.Start, g.Count).Where(l => l.Text.Length > 0).ToList();
      if (parts.Count == 0) return Recognition.Empty;
      return new Recognition(
        string.Join("\n", parts.Select(p => p.Text)),
        string.Join("\n", parts.Select(p => p.Visual)),
        (float)parts.Average(p => p.Confidence));
    }).ToList();
  }

  private List<Recognition> RecognizeLines(List<(float[] Pixels, int Width)> inputs)
  {
    var results = Enumerable.Repeat(Recognition.Empty, inputs.Count).ToList();
    foreach (var batch in Batches(inputs.Select(i => i.Width).ToList()))
    {
      var width = RoundUp(batch.Max(i => inputs[i].Width) + PadRight, 4);
      var x = new float[batch.Count * LineHeight * width];
      for (var row = 0; row < batch.Count; row++)
      {
        var (pixels, w) = inputs[batch[row]];
        for (var y = 0; y < LineHeight; y++) Array.Copy(pixels, y * w, x, (row * LineHeight + y) * width, w);
      }
      var widths = batch.Select(i => (long)inputs[i].Width).ToArray();
      using var image = OrtValue.CreateTensorValueFromMemory(x, [batch.Count, 1, LineHeight, width]);
      using var widthsTensor = OrtValue.CreateTensorValueFromMemory(widths, [batch.Count]);
      using var runOptions = new RunOptions();
      using var result = _session.Run(runOptions, ["image", "widths"], [image, widthsTensor], _session.OutputNames);
      var shape = result[0].GetTensorTypeAndShape().Shape;
      var frames = (int)shape[1];
      var classes = (int)shape[2];
      var values = result[0].GetTensorDataAsSpan<float>();
      var lengths = result[1].GetTensorDataAsSpan<long>();
      for (var row = 0; row < batch.Count; row++)
      {
        var (raw, confidences) = Ctc.Decode(values, row * frames * classes, (int)lengths[row], classes, Alphabet);
        var visual = raw.Trim();
        var confidence = confidences.Count == 0 ? 0f : (float)confidences.Average();
        results[batch[row]] = new Recognition(Bidi.LogicalFromVisual(visual).Trim(), visual, confidence);
      }
    }
    return results;
  }

  /// <summary>Indices grouped by similar width, each group at most <see cref="BatchPixels"/> wide in total.</summary>
  private static List<List<int>> Batches(List<int> widths)
  {
    var order = Enumerable.Range(0, widths.Count).OrderBy(i => widths[i]).ToList();
    var output = new List<List<int>>();
    var start = 0;
    while (start < order.Count)
    {
      var end = start + 1;
      while (end < order.Count && (end - start + 1) * widths[order[end]] <= BatchPixels) end++;
      output.Add(order.GetRange(start, end - start));
      start = end;
    }
    return output;
  }

  private static int RoundUp(int n, int multiple) => (n + multiple - 1) / multiple * multiple;

  public void Dispose()
  {
    _finder?.Dispose();
    _session.Dispose();
  }
}
