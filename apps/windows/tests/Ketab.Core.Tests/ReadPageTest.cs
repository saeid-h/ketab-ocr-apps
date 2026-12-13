namespace Ketab.Core.Tests;

/// <summary>The app's whole-page path (<see cref="KetabOcr.ReadPage"/>) finds and reads the lines of a full newspaper
/// page.</summary>
public class ReadPageTest
{
  [Theory]
  [InlineData("pages/kaveh_1921_no11_p2.jpg")]
  [InlineData("pages/kaveh_1921_no11_p3.jpg")]
  public void ReadsAWholePage(string name)
  {
    using var ocr = new KetabOcr(Repo.Model("models/v10.onnx"), Repo.Model("book/lines.onnx"));
    using var gray = Images.ReadGray(Repo.Samples(name), orient: false);
    var lines = ocr.ReadPage(gray);
    Assert.True(lines.Count > 50, $"{name}: {lines.Count} lines");
  }

  /// <summary>The line finder while the garbage collector runs all the time: nothing ONNX Runtime still uses may be
  /// collected mid-run (a RunOptions made inline was, and the app crashed in native code on Windows).</summary>
  [Fact]
  public void LineFinderSurvivesGarbageCollection()
  {
    using var ocr = new KetabOcr(Repo.Model("models/v10.onnx"), Repo.Model("book/lines.onnx"));
    using var gray = Images.ReadGray(Repo.Samples("lines/upstream_example_1.png"), orient: false);
    using var stop = new CancellationTokenSource();
    var collector = Task.Run(() =>
    {
      while (!stop.IsCancellationRequested)
      {
        GC.Collect();
        GC.WaitForPendingFinalizers();
      }
    });
    try
    {
      for (var i = 0; i < 200; i++) Assert.NotEmpty(ocr.DetectLines(gray));
    }
    finally
    {
      stop.Cancel();
      collector.Wait();
    }
  }
}
