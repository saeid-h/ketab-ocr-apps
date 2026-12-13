// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/text_lines.py (Apache-2.0, https://github.com/iw4p/ketab-ocr),
// which follows PaddleX's DBNet pre/post-processing (Apache-2.0). The polygon offset follows Clipper's ClipperOffset
// (Boost Software License 1.0, as used through pyclipper).
// Modified: ported from Python to C#. See NOTICE in the repository root.
using Microsoft.ML.OnnxRuntime;
using Microsoft.ML.OnnxRuntime.Tensors;
using OpenCvSharp;
using static Ketab.Core.Numerics;

namespace Ketab.Core;

/// <summary>Text line finder: PaddleOCR's PP-OCRv5 mobile detector (DBNet, <c>book/lines.onnx</c>).</summary>
public sealed class LineFinder(InferenceSession session) : IDisposable
{
  private static readonly float[] Mean = [0.485f, 0.456f, 0.406f];
  private static readonly float[] Std = [0.229f, 0.224f, 0.225f];
  public const int Small = 160;  // images less tall than this are enlarged to this height before detection...
  public const double MaxZoom = 4.0;  // ...by at most this much
  public const int Margin = 8;  // pixels of edge added around a small image first, so lines at its edge are found
  public const int LongSide = 960;
  public const double Threshold = 0.3;  // pixel probability that counts as text
  public const double BoxThreshold = 0.6;  // mean probability inside a box to keep it
  public const double UnclipRatio = 1.5;  // how far to grow the shrunk text kernel back
  public const int MaxCandidates = 1000;
  public const int MinSize = 3;

  private readonly string _inputName = session.InputMetadata.Keys.First();

  /// <summary><paramref name="gray"/>: an 8-bit image. Line boxes in its pixels. Small images get a margin and are
  /// enlarged first.</summary>
  public List<Box> Detect(Mat gray)
  {
    var height = gray.Rows;
    var width = gray.Cols;
    if (height >= Small) return DetectRaw(gray);
    using var padded = new Mat();
    Cv2.CopyMakeBorder(gray, padded, Margin, Margin, Margin, Margin, BorderTypes.Replicate);
    var scale = Math.Min(MaxZoom, (double)Small / padded.Rows);
    using var big = new Mat();
    if (scale > 1) Cv2.Resize(padded, big, new Size(), scale, scale, InterpolationFlags.Cubic);
    else padded.CopyTo(big);
    var output = new List<Box>();
    foreach (var b in DetectRaw(big))
    {
      var x0 = Math.Max(0.0, b.X0 / scale - Margin);
      var y0 = Math.Max(0.0, b.Y0 / scale - Margin);
      var x1 = Math.Min(width, b.X1 / scale - Margin);
      var y1 = Math.Min(height, b.Y1 / scale - Margin);
      if (x1 - x0 >= 2 && y1 - y0 >= 2) output.Add(new Box(x0, y0, x1, y1));
    }
    return output;
  }

  private List<Box> DetectRaw(Mat gray)
  {
    var (input, shape) = Prepare(gray);
    using var tensor = OrtValue.CreateTensorValueFromMemory(input, shape);
    // kept in a variable until the run ends: a RunOptions made inline can be collected, and its native options freed,
    // while ONNX Runtime still reads them (an access violation in RunImpl, seen on Windows)
    using var options = new RunOptions();
    using var result = session.Run(options, [_inputName], [tensor], session.OutputNames);
    var outShape = result[0].GetTensorTypeAndShape().Shape;  // [1, 1, H, W]
    var ph = (int)outShape[2];
    var pw = (int)outShape[3];
    var prob = result[0].GetTensorDataAsSpan<float>().ToArray();
    return BoxesFromMap(prob, ph, pw, gray.Cols, gray.Rows).Select(AxisBox).ToList();
  }

  /// <summary>Resize (long side at most 960, both sides multiples of 32), 3 channels, ImageNet normalisation; NCHW.</summary>
  private static (float[] Input, long[] Shape) Prepare(Mat gray)
  {
    var h = gray.Rows;
    var w = gray.Cols;
    var ratio = Math.Max(h, w) > LongSide ? (double)LongSide / Math.Max(h, w) : 1.0;
    var rh = Math.Max(PyRound((int)(h * ratio) / 32.0) * 32, 32);
    var rw = Math.Max(PyRound((int)(w * ratio) / 32.0) * 32, 32);
    // the three BGR channels of a gray image are equal, so resizing the gray image gives each of them
    byte[] px;
    if (rh != h || rw != w)
    {
      using var img = new Mat();
      Cv2.Resize(gray, img, new Size(rw, rh));
      px = Images.Bytes(img);
    }
    else
    {
      px = Images.Bytes(gray);
    }
    var plane = rh * rw;
    var output = new float[3 * plane];
    for (var c = 0; c < 3; c++)
    {
      for (var i = 0; i < plane; i++) output[c * plane + i] = (px[i] / 255f - Mean[c]) / Std[c];
    }
    return (output, [1, 3, rh, rw]);
  }

  /// <summary>DBNet post-processing: text-probability map -> quadrilaterals in image pixels.</summary>
  private static List<double[][]> BoxesFromMap(float[] prob, int ph, int pw, int width, int height)
  {
    using var mask = Images.FromBytes(prob.Select(p => p > Threshold ? (byte)255 : (byte)0).ToArray(), ph, pw);
    using var probMat = new Mat(ph, pw, MatType.CV_32FC1);
    System.Runtime.InteropServices.Marshal.Copy(prob, 0, probMat.Data, prob.Length);
    Cv2.FindContours(mask, out var contours, out _, RetrievalModes.List, ContourApproximationModes.ApproxSimple);
    var sx = (double)width / pw;
    var sy = (double)height / ph;
    var output = new List<double[][]>();
    foreach (var contour in contours.Take(MaxCandidates))
    {
      var (points, shortSide) = MiniBox(contour.Select(p => new Point2f(p.X, p.Y)).ToArray());
      if (shortSide < MinSize || MeanScore(probMat, points) < BoxThreshold) continue;
      var (grown, grownShort) = MiniBox(Unclip(points, UnclipRatio));
      if (grownShort < MinSize + 2) continue;
      foreach (var p in grown)
      {
        p[0] = (int)Math.Clamp(Math.Round(p[0] * sx, MidpointRounding.ToEven), 0.0, width);
        p[1] = (int)Math.Clamp(Math.Round(p[1] * sy, MidpointRounding.ToEven), 0.0, height);
      }
      output.Add(grown);
    }
    return output;
  }

  private static Box AxisBox(double[][] quad) =>
    new(quad.Min(p => p[0]), quad.Min(p => p[1]), quad.Max(p => p[0]), quad.Max(p => p[1]));

  /// <summary>Minimum-area rectangle, corners ordered top-left, top-right, bottom-right, bottom-left (float32 like
  /// cv2).</summary>
  private static (double[][] Corners, double ShortSide) MiniBox(Point2f[] points)
  {
    var rect = Cv2.MinAreaRect(points);
    var p = Cv2.BoxPoints(rect).Select(c => new[] { (double)c.X, (double)c.Y }).OrderBy(c => c[0]).ToArray();
    var (lt, lb) = p[1][1] > p[0][1] ? (p[0], p[1]) : (p[1], p[0]);
    var (rt, rb) = p[3][1] > p[2][1] ? (p[2], p[3]) : (p[3], p[2]);
    return ([lt, rt, rb, lb], Math.Min(rect.Size.Width, rect.Size.Height));
  }

  private static double MeanScore(Mat prob, double[][] box)
  {
    var h = prob.Rows;
    var w = prob.Cols;
    var x0 = Math.Max(0, Math.Min((int)Math.Floor(box.Min(p => p[0])), w - 1));
    var x1 = Math.Max(0, Math.Min((int)Math.Ceiling(box.Max(p => p[0])), w - 1));
    var y0 = Math.Max(0, Math.Min((int)Math.Floor(box.Min(p => p[1])), h - 1));
    var y1 = Math.Max(0, Math.Min((int)Math.Ceiling(box.Max(p => p[1])), h - 1));
    using var mask = Mat.Zeros(y1 - y0 + 1, x1 - x0 + 1, MatType.CV_8UC1).ToMat();
    var poly = box.Select(p => new Point((int)(p[0] - x0), (int)(p[1] - y0))).ToArray();
    Cv2.FillPoly(mask, [poly], new Scalar(1));
    using var view = new Mat(prob, new Rect(x0, y0, x1 - x0 + 1, y1 - y0 + 1));
    return Cv2.Mean(view, mask).Val0;
  }

  /// <summary>Grow the shrunk text kernel back to the full line (DBNet's 'unclip'), as pyclipper's round offset does.</summary>
  private static Point2f[] Unclip(double[][] box, double ratio)
  {
    var contour = box.Select(p => new Point2f((float)p[0], (float)p[1])).ToArray();
    var distance = Cv2.ContourArea(contour) * ratio / Cv2.ArcLength(contour, true);
    return Clipper.OffsetRound(box.Select(p => new[] { (long)p[0], (long)p[1] }).ToList(), distance)
      .Select(p => new Point2f(p[0], p[1])).ToArray();
  }

  public void Dispose() => session.Dispose();
}

/// <summary>The part of Clipper 6 (ClipperOffset, round joins, one closed polygon) that DBNet's unclip uses.</summary>
internal static class Clipper
{
  private const double ArcTolerance = 0.25;

  private static long Round(double v) => v < 0 ? (long)(v - 0.5) : (long)(v + 0.5);

  private static double Area(List<long[]> poly)
  {
    var a = 0.0;
    var j = poly.Count - 1;
    for (var i = 0; i < poly.Count; i++)
    {
      a += ((double)poly[j][0] + poly[i][0]) * ((double)poly[j][1] - poly[i][1]);
      j = i;
    }
    return -a * 0.5;
  }

  public static List<long[]> OffsetRound(List<long[]> points, double delta)
  {
    // clean up: drop repeated points (and a closing point equal to the first), orient positively
    var src = points.Where((p, i) => i == 0 || !p.AsSpan().SequenceEqual(points[i - 1])).ToList();
    if (src.Count > 1 && src[0].AsSpan().SequenceEqual(src[^1])) src.RemoveAt(src.Count - 1);
    if (src.Count < 3 || delta <= 0) return src;
    if (Area(src) < 0) src.Reverse();

    var steps = Math.PI / Math.Acos(1 - ArcTolerance / Math.Abs(delta));
    if (steps > Math.Abs(delta) * Math.PI) steps = Math.Abs(delta) * Math.PI;  // ie excessive precision check
    var sinStep = Math.Sin(2 * Math.PI / steps);
    var cosStep = Math.Cos(2 * Math.PI / steps);
    var stepsPerRad = steps / (2 * Math.PI);

    var n = src.Count;
    var normals = new double[n][];
    for (var j = 0; j < n; j++)
    {
      var a = src[j];
      var b = src[(j + 1) % n];
      double dx = b[0] - a[0], dy = b[1] - a[1];
      if (dx == 0.0 && dy == 0.0)
      {
        normals[j] = [0.0, 0.0];
      }
      else
      {
        var f = 1.0 / Math.Sqrt(dx * dx + dy * dy);
        normals[j] = [dy * f, -dx * f];
      }
    }
    var output = new List<long[]>();
    void Add(double x, double y) => output.Add([Round(x), Round(y)]);
    var k = n - 1;
    for (var j = 0; j < n; j++)
    {
      var p = src[j];
      var nk = normals[k];
      var nj = normals[j];
      var sinA = nk[0] * nj[1] - nj[0] * nk[1];
      if (Math.Abs(sinA * delta) < 1.0)
      {
        var cosA = nk[0] * nj[0] + nj[1] * nk[1];
        if (cosA > 0)  // angle close to 0 degrees
        {
          Add(p[0] + nk[0] * delta, p[1] + nk[1] * delta);
          k = j;
          continue;
        }
      }
      else if (sinA > 1.0) sinA = 1.0;
      else if (sinA < -1.0) sinA = -1.0;
      if (sinA * delta < 0)  // concave corner
      {
        Add(p[0] + nk[0] * delta, p[1] + nk[1] * delta);
        output.Add([p[0], p[1]]);
        Add(p[0] + nj[0] * delta, p[1] + nj[1] * delta);
      }
      else  // round join
      {
        var a = Math.Atan2(sinA, nk[0] * nj[0] + nk[1] * nj[1]);
        var count = Math.Max((long)Math.Round(stepsPerRad * Math.Abs(a), MidpointRounding.AwayFromZero), 1L);
        var x = nk[0];
        var y = nk[1];
        for (var i = 0L; i < count; i++)
        {
          Add(p[0] + x * delta, p[1] + y * delta);
          var x2 = x;
          x = x * cosStep - sinStep * y;
          y = x2 * sinStep + y * cosStep;
        }
        Add(p[0] + nj[0] * delta, p[1] + nj[1] * delta);
      }
      k = j;
    }
    return output;
  }
}
