using System.Text.Json;

namespace Ketab.Core.Tests;

public class BidiTest
{
  // the cases of upstream/ketab-ocr/tests/test_bidi.py
  [Theory]
  [InlineData("کتاب خواندن بهترین راه برای یادگیری است.")]
  [InlineData("این کتاب در سال ۱۴۰۲ چاپ شد.")]
  [InlineData("قیمت: 250,000 تومان")]
  [InlineData("نسخهٔ Python 3.12 (جدید) آمد.")]
  [InlineData("می‌خواهم «کتاب» را بخوانم")]
  public void RoundTrip(string text) => Assert.Equal(text, Bidi.LogicalFromVisual(Bidi.VisualLabel(text)));

  [Fact]
  public void LeftToRightTextIsUnchanged() => Assert.Equal("Hello 123", Bidi.LogicalFromVisual("Hello 123"));

  [Fact]
  public void ClassesMatchPython()
  {
    Assert.Equal("AL", Bidi.BidiClass('ک'));
    Assert.Equal("BN", Bidi.BidiClass(0x200C));  // ZWNJ
    Assert.Equal("AN", Bidi.BidiClass('٤'));
    Assert.Equal("EN", Bidi.BidiClass('۴'));
    Assert.Equal("NSM", Bidi.BidiClass(0x064E));  // fatha
    Assert.Equal("ON", Bidi.BidiClass(0x10FFFF));
  }

  /// <summary>Every visual string the Python reference decoded on samples/ turns into the reference's logical text.</summary>
  [Fact]
  public void MatchesPythonReference()
  {
    var reference = JsonDocument.Parse(File.ReadAllText(Repo.Samples("expected/reference.json"))).RootElement
      .GetProperty("images");
    var checkedCount = 0;
    foreach (var image in reference.EnumerateObject())
    {
      foreach (var mode in new[] { "plain", "finder" })
      {
        var r = image.Value.GetProperty(mode);
        var text = string.Join("\n", r.GetProperty("visual").GetString()!.Split('\n').Select(l => Bidi.LogicalFromVisual(l).Trim()));
        Assert.True(r.GetProperty("text").GetString() == text, $"{image.Name} ({mode})");
        checkedCount++;
      }
    }
    Assert.True(checkedCount >= 30, $"only {checkedCount} reference strings found");
  }
}
