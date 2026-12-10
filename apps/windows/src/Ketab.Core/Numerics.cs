// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to C#. See NOTICE in the repository root.
namespace Ketab.Core;

/// <summary>A row-major boolean image: <c>true</c> = ink.</summary>
public sealed class Mask(int height, int width, bool[]? data = null)
{
  public int Height { get; } = height;
  public int Width { get; } = width;
  public bool[] Data { get; } = data ?? new bool[height * width];

  public bool this[int y, int x]
  {
    get => Data[y * Width + x];
    set => Data[y * Width + x] = value;
  }

  public int RowCount(int y, int x0 = 0, int x1 = int.MaxValue)
  {
    var n = 0;
    for (var x = Math.Max(0, x0); x < Math.Min(Width, x1); x++) if (Data[y * Width + x]) n++;
    return n;
  }

  public bool ColumnAny(int x, int y0, int y1)
  {
    for (var y = Math.Max(0, y0); y < Math.Min(Height, y1); y++) if (Data[y * Width + x]) return true;
    return false;
  }

  public int Count() => Data.Count(v => v);
}

/// <summary>A line box (x0, y0, x1, y1) in image pixels.</summary>
public readonly record struct Box(double X0, double Y0, double X1, double Y1);

public static class Numerics
{
  /// <summary>Python's <c>round()</c> (half to even) as an int.</summary>
  public static int PyRound(double v) => (int)Math.Round(v, MidpointRounding.ToEven);

  /// <summary>Python's <c>a // b</c> for ints.</summary>
  public static int FloorDiv(int a, int b) => (int)Math.Floor((double)a / b);

  /// <summary>numpy's default (linear) percentile of 8-bit values, from their histogram.</summary>
  public static double Percentile(int[] hist, int total, double q)
  {
    var index = q / 100.0 * (total - 1);
    var lo = (int)Math.Floor(index);
    var hi = (int)Math.Ceiling(index);
    var a = ValueAtRank(hist, lo);
    var b = ValueAtRank(hist, hi);
    return a + (b - a) * (index - lo);
  }

  private static double ValueAtRank(int[] hist, int rank)
  {
    var seen = 0;
    for (var v = 0; v < hist.Length; v++)
    {
      seen += hist[v];
      if (seen > rank) return v;
    }
    return hist.Length - 1;
  }

  public static int[] Histogram(byte[] pixels)
  {
    var hist = new int[256];
    foreach (var p in pixels) hist[p]++;
    return hist;
  }

  /// <summary>(start, end) of each maximal stretch of items passing <paramref name="test"/>.</summary>
  public static List<(int Start, int End)> Runs<T>(IReadOnlyList<T> items, Func<T, bool> test)
  {
    var output = new List<(int, int)>();
    var start = -1;
    for (var k = 0; k < items.Count; k++)
    {
      if (test(items[k]))
      {
        if (start < 0) start = k;
      }
      else if (start >= 0)
      {
        output.Add((start, k));
        start = -1;
      }
    }
    if (start >= 0) output.Add((start, items.Count));
    return output;
  }
}
