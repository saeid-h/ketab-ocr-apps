namespace Ketab.Core.Tests;

/// <summary>Paths into the repository: the shared samples and the pinned models (`uv run scripts/fetch_models.py`).</summary>
internal static class Repo
{
  public static readonly string Root = FindRoot();

  public static string Samples(string path) => Path.Combine(Root, "samples", path);

  public static string Model(string path) => Path.Combine(Root, "models", ".cache", path);

  private static string FindRoot()
  {
    for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir != null; dir = dir.Parent)
    {
      if (File.Exists(Path.Combine(dir.FullName, "samples", "expected", "reference.json"))) return dir.FullName;
    }
    throw new DirectoryNotFoundException("the repository root (with samples/) is not above " + AppContext.BaseDirectory);
  }
}
