namespace Ketab.Core.Tests;

public class LinesTest
{
  /// <summary>A page of <paramref name="lines"/> text rows, each <paramref name="height"/> rows tall with
  /// <paramref name="gap"/> blank rows between them.</summary>
  private static Mask Page(int lines, int height = 20, int gap = 10, int width = 200)
  {
    var mask = new Mask(lines * (height + gap) + gap, width);
    for (var l = 0; l < lines; l++)
    {
      var top = gap + l * (height + gap);
      for (var y = top; y < top + height; y++) for (var x = 20; x < 180; x++) mask[y, x] = true;
    }
    return mask;
  }

  [Fact]
  public void BandsFindEachLine()
  {
    var bands = Lines.TextBands(Page(3));
    Assert.Equal(3, bands.Count);
    Assert.Equal([10, 30], bands[0]);
    Assert.Equal([70, 90], bands[2]);
  }

  [Fact]
  public void DotsJoinTheirLine()
  {
    var mask = Page(1);
    for (var x = 50; x <= 60; x++) mask[5, x] = true;  // a dot five rows above the line
    Assert.Equal([5, 30], Assert.Single(Lines.TextBands(mask)));
  }

  [Fact]
  public void FinderRowsSplitTouchingLines()
  {
    var mask = new Mask(40, 200);
    for (var y = 0; y < 40; y++) for (var x = 20; x < 180; x++) mask[y, x] = true;  // two lines whose ink touches
    var rows = Lines.FinderRows([new Box(20, 0, 180, 21), new Box(20, 19, 180, 40)], mask);
    Assert.Equal(2, rows.Count);
    Assert.Equal(rows[0][1], rows[1][0]);
  }

  [Fact]
  public void NumpyPercentileAndPythonRound()
  {
    var hist = Numerics.Histogram([0, 10, 20, 30, 40]);
    Assert.Equal(0.4, Numerics.Percentile(hist, 5, 1.0), 1e-9);
    Assert.Equal(39.6, Numerics.Percentile(hist, 5, 99.0), 1e-9);
    Assert.Equal(2, Numerics.PyRound(2.5));
    Assert.Equal(4, Numerics.PyRound(3.5));
    Assert.Equal(-3, Numerics.FloorDiv(-5, 2));
  }

  [Fact]
  public void CtcCollapsesRepeatsAndBlanks()
  {
    int[] frames = [1, 1, 0, 1, 2];  // a a blank a b -> "aab"
    var logprobs = Enumerable.Repeat(MathF.Log(0.05f), frames.Length * 3).ToArray();
    for (var t = 0; t < frames.Length; t++) logprobs[t * 3 + frames[t]] = MathF.Log(0.9f);
    Assert.Equal("aab", Ctc.Decode(logprobs, 0, frames.Length, 3, ["a", "b"]).Text);
  }

  [Fact]
  public void ClipperGrowsARectangleByTheDistance()
  {
    var output = Clipper.OffsetRound([[0, 0], [10, 0], [10, 4], [0, 4]], 2.0);
    Assert.Equal(-2L, output.Min(p => p[0]));
    Assert.Equal(12L, output.Max(p => p[0]));
    Assert.Equal(-2L, output.Min(p => p[1]));
    Assert.Equal(6L, output.Max(p => p[1]));
  }
}
