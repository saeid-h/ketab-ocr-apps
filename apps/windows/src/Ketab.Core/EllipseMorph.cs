using OpenCvSharp;

namespace Ketab.Core;

/// <summary>
/// Grayscale closing (dilate, then erode) with OpenCV's elliptic structuring element, byte for byte equal to
/// <c>Cv2.MorphologyEx(src, dst, MorphTypes.Close, GetStructuringElement(MorphShapes.Ellipse, (k, k)))</c> with its
/// default border, but fast for the very large kernels the paper estimate uses (a third of the image: OpenCV takes
/// seconds).
///
/// The ellipse is a stack of horizontal chords, kernel row dy spanning -c(dy)..c(dy). For each source row, the running
/// max over -c..c for every c comes from the one over -(c-1)..c-1 with one comparison per pixel; output row y takes,
/// for each dy, the chord's result from source row y + dy. Pixels outside the image are ignored, as OpenCV's default
/// morphology border does. Work stays in one row at a time (cache sized); blocks of output rows go to the CPU cores.
/// </summary>
public static class EllipseMorph
{
  /// <summary>Chord half-widths of OpenCV's k x k ellipse, from OpenCV itself: index r + dy, for dy in -r..r.</summary>
  private static int[] Chords(int k)
  {
    using var kernel = Cv2.GetStructuringElement(MorphShapes.Ellipse, new Size(k, k));
    var bytes = Images.Bytes(kernel);
    var chords = new int[k];
    for (var i = 0; i < k; i++)
    {
      var row = bytes.AsSpan(i * k, k);
      var first = row.IndexOfAnyExcept((byte)0);
      var last = row.LastIndexOfAnyExcept((byte)0);
      if (first < 0 || first + last != k - 1) throw new InvalidOperationException($"kernel row {i} is not a centred chord");
      chords[i] = (last - first) / 2;
    }
    return chords;
  }

  public static Mat Close(Mat src, int k)
  {
    if (src.Type() != MatType.CV_8UC1 || k % 2 != 1) throw new ArgumentException("an 8-bit image and an odd kernel");
    var h = src.Rows;
    var w = src.Cols;
    var pixels = Images.Bytes(src);
    var input = new int[pixels.Length];
    for (var i = 0; i < pixels.Length; i++) input[i] = pixels[i];
    var chord = Chords(k);
    var closed = Apply(Apply(input, h, w, chord, max: true), h, w, chord, max: false);
    var output = new byte[closed.Length];
    for (var i = 0; i < closed.Length; i++) output[i] = (byte)closed[i];
    return Images.FromBytes(output, h, w);
  }

  /// <summary>One dilation (max) or erosion (min) by the ellipse given as chord half-widths.</summary>
  private static int[] Apply(int[] src, int h, int w, int[] chord, bool max)
  {
    var r = chord.Length / 2;
    var widest = chord.Max();
    var output = new int[h * w];
    Array.Fill(output, max ? 0 : 255);
    var threads = Math.Max(1, Math.Min(Environment.ProcessorCount, h / 16));
    Parallel.For(0, threads, new ParallelOptions { MaxDegreeOfParallelism = threads }, t =>
    {
      var y0 = h * t / threads;
      var y1 = h * (t + 1) / threads;
      var cur = new int[w];
      var next = new int[w];
      for (var sy = Math.Max(0, y0 - r); sy < Math.Min(h, y1 + r); sy++)
      {
        // output rows y in [y0, y1) with |sy - y| <= r read this source row, with kernel row dy = sy - y
        var dyLo = sy - Math.Min(y1 - 1, sy + r);
        var dyHi = sy - Math.Max(y0, sy - r);
        var need = 0;
        for (var dy = dyLo; dy <= dyHi; dy++) need = Math.Max(need, chord[r + dy]);
        Array.Copy(src, sy * w, cur, 0, w);
        var c = 0;
        while (true)
        {
          for (var dy = dyLo; dy <= dyHi; dy++)
          {
            if (chord[r + dy] != c) continue;
            var o = (sy - dy) * w;
            for (var x = 0; x < w; x++)
            {
              var v = cur[x];
              if (max ? v > output[o + x] : v < output[o + x]) output[o + x] = v;
            }
          }
          if (c == need || c == widest) break;
          Grow(cur, w, max, next);
          (cur, next) = (next, cur);
          c++;
        }
      }
    });
    return output;
  }

  /// <summary>From the running extreme over -c..c to the one over -c-1..c+1, inside the row.</summary>
  private static void Grow(int[] src, int w, bool max, int[] dst)
  {
    if (w == 1)
    {
      dst[0] = src[0];
      return;
    }
    dst[0] = max ? Math.Max(src[0], src[1]) : Math.Min(src[0], src[1]);
    for (var x = 1; x < w - 1; x++)
    {
      var a = src[x - 1];
      var b = src[x];
      var d = src[x + 1];
      dst[x] = max ? Math.Max(a, Math.Max(b, d)) : Math.Min(a, Math.Min(b, d));
    }
    dst[w - 1] = max ? Math.Max(src[w - 2], src[w - 1]) : Math.Min(src[w - 2], src[w - 1]);
  }
}
