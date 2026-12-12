using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text.Json.Nodes;

namespace Ketab.App;

/// <summary>
/// The book model pack (docs/decisions/0006), as in the Android app: downloaded once, on the user's request, from the
/// GitHub Release (the same pack every app downloads: it depends only on the model revision), or file by file
/// from Hugging Face at the pinned revision if that fails. Every model is checked against the sha256 in
/// models/models.lock.json, built into the app. Nothing is sent: the download is a plain GET.
/// </summary>
public sealed class ModelPack
{
  public enum Status { Missing, Downloading, Ready, Failed }

  /// <summary>The release the pack is attached to: every combined release carries it. Release builds get their tag
  /// (<c>-p:ReleaseTag=release-…</c>, kept as assembly metadata); other builds use the latest release. The pack's name
  /// carries the model revision, so a release with another revision misses it and Hugging Face is used.</summary>
  private static readonly string ReleasePath = Assembly.GetExecutingAssembly().GetCustomAttributes<AssemblyMetadataAttribute>()
    .FirstOrDefault(a => a.Key == "ReleaseTag" && !string.IsNullOrEmpty(a.Value)) is { } tag ? $"download/{tag.Value}" : "latest/download";

  private readonly Dictionary<string, (long Size, string Sha256)> _files;
  private readonly string _url;
  private readonly string _mirror;
  private readonly string _root = Path.Combine(Storage.Data, "book-models");
  private CancellationTokenSource? _cancel;

  public static ModelPack Instance { get; } = new();

  public Status State { get; private set; }
  public long Done { get; private set; }
  public long Total { get; private set; }
  public string Error { get; private set; } = "";

  /// <summary>Raised (on a worker thread) when <see cref="State"/> or the progress changes.</summary>
  public event Action? Changed;

  public string Revision { get; }
  public string UpstreamTag { get; }
  public long Size => _files.Values.Sum(f => f.Size);

  private ModelPack()
  {
    using var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("models.lock.json")!;
    var lockJson = JsonNode.Parse(stream)!;
    Revision = lockJson["revision"]!.GetValue<string>();
    UpstreamTag = lockJson["upstream_tag"]!.GetValue<string>();
    _files = lockJson["files"]!.AsObject()
      .Where(f => f.Value!["pack"]?.GetValue<string>() == "book")
      .ToDictionary(f => f.Key, f => (f.Value!["size"]!.GetValue<long>(), f.Value!["sha256"]!.GetValue<string>()));
    _url = $"https://github.com/saeid-h/ketab-ocr-apps/releases/{ReleasePath}/ketab-book-models-{Revision[..10]}.zip";
    _mirror = $"https://huggingface.co/{lockJson["hf_repo"]!.GetValue<string>()}/resolve/{Revision}/";
    State = Installed() ? Status.Ready : Status.Missing;
  }

  /// <summary>A model of the pack, e.g. "book/layout.onnx" (only there when <see cref="State"/> is Ready).</summary>
  public string File(string name) => Path.Combine(_root, name);

  private string Marker => Path.Combine(_root, "verified");

  private string Fingerprint() =>
    string.Join("\n", _files.OrderBy(f => f.Key, StringComparer.Ordinal).Select(f => $"{f.Key} {f.Value.Sha256}"));

  private bool Installed() =>
    System.IO.File.Exists(Marker) && System.IO.File.ReadAllText(Marker) == Fingerprint() &&
    _files.All(f => new FileInfo(File(f.Key)) is { Exists: true } info && info.Length == f.Value.Size);

  private void Set(Status state, long done = 0, long total = 0, string error = "")
  {
    State = state;
    Done = done;
    Total = total;
    Error = error;
    Changed?.Invoke();
  }

  public void Download() => Install(async (dir, token) =>
  {
    using var http = new HttpClient { Timeout = Timeout.InfiniteTimeSpan };
    try
    {
      using var response = await http.GetAsync(_url, HttpCompletionOption.ResponseHeadersRead, token);
      response.EnsureSuccessStatusCode();
      var total = response.Content.Headers.ContentLength ?? Size;
      var zip = dir + ".zip";
      try
      {
        await using (var input = await response.Content.ReadAsStreamAsync(token))
          await CopyChecked(input, zip, "pack", null, n => Set(Status.Downloading, n, total), token);
        await using var file = System.IO.File.OpenRead(zip);
        await Unpack(file, dir, token);
      }
      finally
      {
        System.IO.File.Delete(zip);
      }
    }
    catch (HttpRequestException)
    {
      // the release can't be reached: the same models one by one from Hugging Face
      Directory.Delete(dir, true);
      Directory.CreateDirectory(dir);
      long done = 0;
      foreach (var (name, expected) in _files)
      {
        using var response = await http.GetAsync(_mirror + name, HttpCompletionOption.ResponseHeadersRead, token);
        response.EnsureSuccessStatusCode();
        await using var input = await response.Content.ReadAsStreamAsync(token);
        var start = done;
        await CopyChecked(input, Path.Combine(dir, name), name, expected, n => Set(Status.Downloading, start + n, Size), token);
        done += expected.Size;
      }
    }
  });

  /// <summary>The same pack from a file (downloaded with a browser, or copied from another computer).</summary>
  public void InstallFile(string path) => Install(async (dir, token) =>
  {
    await using var input = System.IO.File.OpenRead(path);
    await Unpack(input, dir, token);
  });

  private void Install(Func<string, CancellationToken, Task> fetch)
  {
    if (State is Status.Downloading or Status.Ready) return;
    _cancel = new CancellationTokenSource();
    var token = _cancel.Token;
    Set(Status.Downloading, 0, Size);
    Task.Run(async () =>
    {
      var tmp = _root + ".part";
      try
      {
        if (Directory.Exists(tmp)) Directory.Delete(tmp, true);
        Directory.CreateDirectory(tmp);
        await fetch(tmp, token);
        if (Directory.Exists(_root)) Directory.Delete(_root, true);
        Directory.Move(tmp, _root);
        System.IO.File.WriteAllText(Marker, Fingerprint());
        // a model update in use may have changed some book models: those too
        var u = Models.Updates;
        await u.FetchMissing(u.Active.BookFiles, (done, total) => Set(Status.Downloading, done, total), token);
        Set(Status.Ready);
      }
      catch (OperationCanceledException) when (token.IsCancellationRequested)
      {
        TryDelete(tmp);
        Set(Status.Missing);
      }
      catch (Exception e)
      {
        TryDelete(tmp);
        Set(Status.Failed, error: e is BadPack or InvalidDataException ? "book_models_bad" : "book_models_network");
      }
    }, token);
  }

  private static void TryDelete(string dir)
  {
    try
    {
      if (Directory.Exists(dir)) Directory.Delete(dir, true);
    }
    catch (IOException)
    {
    }
  }

  public void Cancel() => _cancel?.Cancel();

  public void Delete()
  {
    _cancel?.Cancel();
    TryDelete(_root);
    Set(Status.Missing);
  }

  private sealed class BadPack(string message) : IOException(message);

  /// <summary>Unzips the pack into <paramref name="dir"/>, checking each model's size and sha256.</summary>
  private async Task Unpack(Stream input, string dir, CancellationToken token)
  {
    var seen = new HashSet<string>();
    using var zip = new ZipArchive(input, ZipArchiveMode.Read);
    long done = 0;
    foreach (var entry in zip.Entries)
    {
      if (entry.FullName.EndsWith('/')) continue;
      var name = entry.FullName;
      var known = _files.TryGetValue(name, out var expected);
      if (!known && name is not ("LICENSE" or "NOTICE" or "pack.json")) continue;
      var output = Path.GetFullPath(Path.Combine(dir, name));
      if (!output.StartsWith(Path.GetFullPath(dir) + Path.DirectorySeparatorChar, StringComparison.Ordinal)) throw new BadPack($"bad path {name}");
      await using var data = entry.Open();
      await CopyChecked(data, output, name, known ? expected : null, null, token);
      if (known) seen.Add(name);
      done += entry.CompressedLength;
      Set(Status.Downloading, Math.Min(done, input.Length), input.Length);
    }
    if (!seen.SetEquals(_files.Keys)) throw new BadPack("models missing from the pack");
  }

  private static async Task CopyChecked(
    Stream input, string path, string name, (long Size, string Sha256)? expected, Action<long>? progress, CancellationToken token)
  {
    Directory.CreateDirectory(Path.GetDirectoryName(path)!);
    using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
    var buffer = new byte[1 << 16];
    long written = 0, reported = 0;
    await using (var output = System.IO.File.Create(path))
    {
      int n;
      while ((n = await input.ReadAsync(buffer, token)) > 0)
      {
        await output.WriteAsync(buffer.AsMemory(0, n), token);
        sha.AppendData(buffer, 0, n);
        written += n;
        if (progress != null && written - reported >= 1 << 18)
        {
          reported = written;
          progress(written);
        }
      }
    }
    if (expected is { } e && (written != e.Size || Convert.ToHexStringLower(sha.GetHashAndReset()) != e.Sha256))
      throw new BadPack($"{name} does not match");
  }
}
