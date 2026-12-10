// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.
using OpenCvSharp;
using static Ketab.Core.Numerics;

namespace Ketab.Core;

/// <summary>
/// Image preparation for the line reader, step for step as in ketab-ocr's <c>ocr.py</c> (same constants, same OpenCV
/// calls, numpy's float32 arithmetic and truncating casts), so the model sees the same pixels as in Python.
/// </summary>
public static class Preprocess
{
  public const int MaxWidth = 1600;  // longer lines are squeezed to this width
  public const double Uneven = 40.0;  // paper brightness range that counts as uneven lighting
  public const double InkLevel = 0.5;  // ink is darker than this point between the darkest ink and the paper
  public const double GrowBy = 0.3;  // how far (in line heights) stroke edges may widen the box
  public const double Faint = 100.0;  // ink-to-paper range below which print counts as faint
  public const double FinderInk = 0.6;  // the finder's lines are used only when they hold this much of the ink
  public const int LargeKernel = 31;  // paper-estimate kernels above this size use EllipseMorph instead of OpenCV

  /// <summary>The paper without the text: a wide closing (strokes are thinner than a third of the image), a blur.</summary>
  private static Mat Paper(Mat gray)
  {
    var k = Math.Max(3, (Math.Min(gray.Rows, gray.Cols) / 3) | 1);
    Mat closed;
    if (k > LargeKernel)
    {
      closed = EllipseMorph.Close(gray, k);  // the same pixels as OpenCV's, many times faster for a whole page
    }
    else
    {
      using var kernel = Cv2.GetStructuringElement(MorphShapes.Ellipse, new Size(k, k));
      closed = new Mat();
      Cv2.MorphologyEx(gray, closed, MorphTypes.Close, kernel);
    }
    var output = new Mat();
    Cv2.Blur(closed, output, new Size(k, k));
    closed.Dispose();
    return output;
  }

  private static byte[] Stretch(byte[] pixels)
  {
    var hist = Histogram(pixels);
    var lo = Percentile(hist, pixels.Length, 1.0);
    var hi = Percentile(hist, pixels.Length, 99.0);
    if (hi - lo < 25) return pixels;
    var loF = (float)lo;
    var scale = (float)(255.0 / (hi - lo));
    var output = new byte[pixels.Length];
    for (var i = 0; i < pixels.Length; i++) output[i] = (byte)(int)Math.Clamp((pixels[i] - loF) * scale, 0f, 255f);
    return output;
  }

  private static bool IsDark(byte[] pixels)
  {
    var hist = Histogram(pixels);
    var lo = Percentile(hist, pixels.Length, 1.0);
    var hi = Percentile(hist, pixels.Length, 99.0);
    if (hi - lo < 25) return false;
    var mid = (lo + hi) / 2;
    return (double)pixels.Count(p => p > mid) / pixels.Length < 0.5;  // mostly dark: light text on dark
  }

  /// <summary>
  /// Dark text on light paper: light text on a dark background is inverted, uneven paper evened out, faint print
  /// stretched. <paramref name="gentle"/> (the image the model reads) evens out and stretches only when the paper is
  /// uneven or the print faint; otherwise (the image used to find the lines) always does both.
  /// </summary>
  public static Mat NormalizeContrast(Mat gray, bool gentle = false) =>
    Math.Min(gray.Rows, gray.Cols) < 4 ? gray.Clone() : FinishContrast(PrepareContrast(gray), gentle);

  /// <summary>The part of <see cref="NormalizeContrast"/> both variants share (the costly paper estimate).</summary>
  private sealed record Prepared(int H, int W, byte[] Px, byte[]? PaperPx);

  private static Prepared PrepareContrast(Mat gray)
  {
    var h = gray.Rows;
    var w = gray.Cols;
    var px = Images.Bytes(gray);
    if (IsDark(px)) px = px.Select(p => (byte)(255 - p)).ToArray();
    byte[]? paper = null;
    if (Math.Min(h, w) >= 8)
    {
      using var m = Images.FromBytes(px, h, w);
      using var p = Paper(m);
      paper = Images.Bytes(p);
    }
    return new Prepared(h, w, px, paper);
  }

  private static Mat FinishContrast(Prepared p, bool gentle)
  {
    var px = p.Px;
    if (p.PaperPx is { } paper)
    {
      var hist = Histogram(paper);
      var pLo = Percentile(hist, paper.Length, 5.0);
      var pHi = Percentile(hist, paper.Length, 95.0);
      if (!gentle || pHi - pLo > Uneven)
      {
        var src = px;
        px = new byte[src.Length];
        for (var i = 0; i < src.Length; i++)
        {
          var flat = src[i] / (float)Math.Max((int)paper[i], 1) * 255f;
          px[i] = (byte)(int)Math.Clamp(flat, 0f, 255f);
        }
      }
    }
    var h2 = Histogram(px);
    var lo = Percentile(h2, px.Length, 1.0);
    var hi = Percentile(h2, px.Length, 99.0);
    if (!gentle || hi - lo < Faint) px = Stretch(px);
    return Images.FromBytes(px, p.H, p.W);
  }

  /// <summary>The parts of <paramref name="mask"/> connected to a seed pixel; <paramref name="seeds"/> when that would
  /// flood the image.</summary>
  private static Mask Joined(Mask mask, Mask seeds)
  {
    using var m = Images.FromBytes(mask.Data.Select(v => v ? (byte)1 : (byte)0).ToArray(), mask.Height, mask.Width);
    using var labelsMat = new Mat();
    var n = Cv2.ConnectedComponents(m, labelsMat, PixelConnectivity.Connectivity8, MatType.CV_32S);
    if (n <= 1) return seeds;
    var labels = new int[mask.Data.Length];
    System.Runtime.InteropServices.Marshal.Copy(labelsMat.Data, labels, 0, labels.Length);
    var keep = new bool[n];
    for (var i = 0; i < labels.Length; i++) if (seeds.Data[i] && mask.Data[i]) keep[labels[i]] = true;
    keep[0] = false;
    var output = new Mask(mask.Height, mask.Width, labels.Select((l, i) => keep[l] || seeds.Data[i]).ToArray());
    var outCount = output.Count();
    if ((double)outCount / labels.Length > 0.3 && outCount > 3 * Math.Max(1, seeds.Count())) return seeds;
    return output;
  }

  /// <summary>
  /// Cut each text line out of an image the way the training lines were cut (margins of about a fifth of the line
  /// height), after <see cref="NormalizeContrast"/>. With <c>split = false</c> only the tallest line is kept.
  ///
  /// <paramref name="finder"/> (image -> line boxes): lines whose ink touches leave no blank row between them; when the
  /// finder sees more lines than the blank rows show (and its boxes hold most of the ink), its lines are used.
  /// </summary>
  public static List<Mat> LineCrops(Mat gray, bool split = true, Func<Mat, List<Box>>? finder = null) =>
    LineCropsWithBoxes(gray, split, finder).Select(c => c.Crop).ToList();

  /// <summary><see cref="LineCrops"/> with where each crop lies in <paramref name="gray"/>.</summary>
  public static List<(Mat Crop, Rect Place)> LineCropsWithBoxes(
    Mat gray, bool split = true, Func<Mat, List<Box>>? finder = null)
  {
    var whole = new Rect(0, 0, gray.Cols, gray.Rows);
    var prepared = Math.Min(gray.Rows, gray.Cols) < 4 ? null : PrepareContrast(gray);
    using var g = prepared != null ? FinishContrast(prepared, gentle: false) : gray.Clone();
    var read = prepared != null ? FinishContrast(prepared, gentle: true) : gray.Clone();
    var height = g.Rows;
    var width = g.Cols;
    var gPx = Images.Bytes(g);
    if (Math.Min(height, width) < 4 || gPx.Max() - gPx.Min() < 25) return [(read, whole)];
    using var blurred = new Mat();
    Cv2.MedianBlur(g, blurred, 3);
    double otsu;
    using (var ignored = new Mat()) otsu = Cv2.Threshold(blurred, ignored, 0, 255, ThresholdTypes.Binary | ThresholdTypes.Otsu);
    var bPx = Images.Bytes(blurred);
    double lo = bPx.Min();  // the darkest ink, even when it is a tiny part
    var hi = Percentile(Histogram(bPx), bPx.Length, 99.0);
    var strict = Math.Min(otsu, lo + InkLevel * (hi - lo));
    var loose = Math.Min(otsu, lo + 0.8 * (hi - lo));
    var ink = new Mask(height, width, bPx.Select(p => p <= strict).ToArray());  // the core of the strokes
    // the blur also removes strokes one pixel wide: take back those joined to a stroke it kept
    ink = Joined(new Mask(height, width, gPx.Select(p => p <= strict).ToArray()), ink);
    var soft = Joined(new Mask(height, width, gPx.Select(p => p <= loose).ToArray()), ink);  // edges, light marks
    var bands = Lines.TextBands(ink);
    if (finder != null && split)
    {
      var boxes = finder(g);
      var rows = Lines.FinderRows(boxes, ink);
      if (rows.Count > bands.Count && Lines.InkIn(boxes, ink) >= FinderInk) bands = rows;
    }
    if (bands.Count == 0) return [(read, whole)];
    if (!split || bands.Count == 1) bands = [bands.MaxBy(b => b[1] - b[0])!];
    var crops = new List<(Mat, Rect)>();
    for (var i = 0; i < bands.Count; i++)
    {
      var (top, bottom) = (bands[i][0], bands[i][1]);
      var cols = Enumerable.Range(0, width).Where(x => ink.ColumnAny(x, top, bottom)).ToList();
      if (cols.Count == 0) continue;
      var th = bottom - top;
      var up = i > 0 ? FloorDiv(bands[i - 1][1] + top, 2) : 0;
      var down = i + 1 < bands.Count ? FloorDiv(bottom + bands[i + 1][0], 2) : height;
      var grow = Math.Max(1, PyRound(GrowBy * th));
      var left = cols[0];
      var right = cols[^1] + 1;
      var need = Math.Max(1.0, 0.003 * (right - left));
      var t = top;
      var b = bottom;
      while (t > Math.Max(up, top - grow) && soft.RowCount(t - 1, left, right) >= need) t--;
      while (b < Math.Min(down, bottom + grow) && soft.RowCount(b, left, right) >= need) b++;
      while (left > Math.Max(0, cols[0] - grow) && soft.ColumnAny(left - 1, t, b)) left--;
      while (right < Math.Min(width, cols[^1] + 1 + grow) && soft.ColumnAny(right, t, b)) right++;
      th = b - t;
      var pv = Math.Max(2, PyRound(0.2 * th));
      var ph = Math.Max(2, PyRound(0.4 * th));
      var y0 = Math.Max(up, t - pv);
      var y1 = Math.Min(down, b + pv);
      var x0 = Math.Max(0, left - ph);
      var x1 = Math.Min(width, right + ph);
      var r = new Rect(x0, y0, x1 - x0, y1 - y0);
      using var view = new Mat(read, r);
      crops.Add((view.Clone(), r));
    }
    if (crops.Count == 0) return [(read, whole)];
    read.Dispose();
    return crops;
  }

  /// <summary>Scale a crop to the model's line height: ink is 1, paper is 0. The pixels row-major, and the width.</summary>
  public static (float[] Pixels, int Width) ScaleToHeight(Mat gray, int lineHeight)
  {
    var h = gray.Rows;
    var w = gray.Cols;
    var newWidth = Math.Max(8, Math.Min(MaxWidth, PyRound((double)w * lineHeight / h)));
    using var resized = new Mat();
    Cv2.Resize(gray, resized, new Size(newWidth, lineHeight), 0, 0, InterpolationFlags.Area);
    var px = Images.Bytes(resized);
    var output = new float[px.Length];
    for (var i = 0; i < px.Length; i++) output[i] = 1f - px[i] / 255f;
    return (output, newWidth);
  }

  /// <summary>The mean absolute difference between two 8-bit images of equal size (used by the golden tests).</summary>
  public static double MeanAbsDiff(Mat a, Mat b)
  {
    using var d = new Mat();
    Cv2.Absdiff(a, b, d);
    return Cv2.Mean(d).Val0;
  }
}
