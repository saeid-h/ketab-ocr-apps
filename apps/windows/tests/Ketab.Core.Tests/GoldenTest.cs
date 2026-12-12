using System.Text.Json;
using OpenCvSharp;

namespace Ketab.Core.Tests;

/// <summary>Both readers, made once for all golden tests.</summary>
public sealed class Readers : IDisposable
{
  public KetabOcr WithFinder { get; } = new(Repo.Model("models/v10.onnx"), Repo.Model("book/lines.onnx"));
  public KetabOcr Plain { get; } = new(Repo.Model("models/v10.onnx"), null);

  public void Dispose()
  {
    WithFinder.Dispose();
    Plain.Dispose();
  }
}

/// <summary>
/// The C# port against the Python reference (samples/expected/reference.json and samples/golden/, written by
/// `uv run scripts/make_golden.py`): every step of every sample image, with the same OpenCV and ONNX Runtime versions.
/// All differences are collected and reported together.
/// </summary>
public class GoldenTest(Readers readers) : IClassFixture<Readers>
{
  private static readonly JsonElement Reference =
    JsonDocument.Parse(File.ReadAllText(Repo.Samples("expected/reference.json"))).RootElement.GetProperty("images");

  private static Mat Gray(string path) => Images.ReadGray(Repo.Samples(path), orient: false);

  private static List<string> Names()
  {
    var names = Reference.EnumerateObject().Select(p => p.Name).Order(StringComparer.Ordinal).ToList();
    Assert.True(names.Count >= 16, $"only {names.Count} samples in reference.json");
    return names;
  }

  private static string Stem(string name) => Path.GetFileNameWithoutExtension(name);

  private static void Check(List<string> failures) => Assert.True(failures.Count == 0, "\n" + string.Join("\n", failures));

  [Fact]
  public void ContrastMatchesPython()
  {
    var failures = new List<string>();
    foreach (var name in Names())
    {
      using var g = Gray(name);
      foreach (var (file, gentle) in new[] { ("contrast.png", false), ("contrast_gentle.png", true) })
      {
        using var expected = Gray($"golden/{Stem(name)}/{file}");
        using var actual = Preprocess.NormalizeContrast(g, gentle);
        var diff = Preprocess.MeanAbsDiff(actual, expected);
        if (diff > 0.5) failures.Add($"{name} {file}: mean difference {diff}");
      }
    }
    Check(failures);
  }

  [Fact]
  public void LineFinderBoxesMatchPython()
  {
    var failures = new List<string>();
    foreach (var name in Names())
    {
      var expected = Reference.GetProperty(name).GetProperty("finder_boxes").EnumerateArray()
        .Select(b => b.EnumerateArray().Select(v => v.GetDouble()).ToArray())
        .OrderBy(b => b[1]).ThenBy(b => b[0]).ToList();
      using var g = Gray(name);
      using var contrast = Preprocess.NormalizeContrast(g);
      var actual = readers.WithFinder.DetectLines(contrast).Select(b => new[] { b.X0, b.Y0, b.X1, b.Y1 })
        .OrderBy(b => b[1]).ThenBy(b => b[0]).ToList();
      if (expected.Count != actual.Count)
      {
        failures.Add($"{name}: {actual.Count} boxes, Python {expected.Count}");
        continue;
      }
      foreach (var (e, a) in expected.Zip(actual))
      {
        if (Enumerable.Range(0, 4).Any(i => Math.Abs(e[i] - a[i]) > 3))
          failures.Add($"{name}: box [{string.Join(", ", a)}] vs Python [{string.Join(", ", e)}]");
      }
    }
    Check(failures);
  }

  [Fact]
  public void LineCropsMatchPython()
  {
    var failures = new List<string>();
    foreach (var name in Names())
    {
      using var g = Gray(name);
      var crops = readers.WithFinder.Crops(g);
      var expected = Directory.GetFiles(Repo.Samples($"golden/{Stem(name)}"), "crop_*.png")
        .Select(Path.GetFileName).Order(StringComparer.Ordinal).ToList();
      if (crops.Count != expected.Count)
      {
        failures.Add($"{name}: {crops.Count} crops, Python {expected.Count}");
      }
      else
      {
        foreach (var (crop, file) in crops.Zip(expected))
        {
          using var e = Gray($"golden/{Stem(name)}/{file}");
          if (Math.Abs(crop.Rows - e.Rows) > 2 || Math.Abs(crop.Cols - e.Cols) > 2)
            failures.Add($"{name} {file}: {crop.Cols}x{crop.Rows} vs Python {e.Cols}x{e.Rows}");
        }
      }
      crops.ForEach(c => c.Dispose());
    }
    Check(failures);
  }

  [Fact]
  public void TextMatchesPython()
  {
    var failures = new List<string>();
    foreach (var name in Names())
    {
      using var g = Gray(name);
      foreach (var (mode, ocr) in new[] { ("finder", readers.WithFinder), ("plain", readers.Plain) })
      {
        var expected = Reference.GetProperty(name).GetProperty(mode).GetProperty("text").GetString();
        var actual = ocr.Recognize([g])[0].Text;
        if (actual != expected) failures.Add($"{name} ({mode}):\n  got      {actual}\n  expected {expected}");
      }
    }
    Check(failures);
  }
}
