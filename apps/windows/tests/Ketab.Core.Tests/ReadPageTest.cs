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
}
