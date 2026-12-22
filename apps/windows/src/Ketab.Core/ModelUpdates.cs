using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace Ketab.Core;

/// <summary>One model file: its size and sha256.</summary>
public sealed record ModelFile(long Size, string Sha256);

/// <summary>A set of model files from one Hub commit: the one the app came with, or one a model update installed.</summary>
public sealed record ModelSet(string Tag, string Revision, string Reader, IReadOnlyDictionary<string, ModelFile> Files)
{
  public string ReaderFile => $"models/{Reader}.onnx";
  public IReadOnlyList<string> ReaderFiles => [ReaderFile, "book/lines.onnx"];
  public IReadOnlyList<string> BookFiles => Files.Keys.Where(n => n.StartsWith("book/") && n != "book/lines.onnx").ToList();

  /// <summary>The set models/models.lock.json describes.</summary>
  public static ModelSet FromLock(JsonNode lockJson)
  {
    var files = lockJson["files"]!.AsObject().ToDictionary(
      f => f.Key, f => new ModelFile(f.Value!["size"]!.GetValue<long>(), f.Value!["sha256"]!.GetValue<string>()));
    var reader = files.Keys.Single(n => n.StartsWith("models/"));
    return new ModelSet(lockJson["upstream_tag"]!.GetValue<string>(), lockJson["revision"]!.GetValue<string>(),
      Path.GetFileNameWithoutExtension(reader), files);
  }
}

/// <summary>The sample lines a new reader must read before the app switches to it.</summary>
public sealed record SelfTest(double MaxCer, IReadOnlyList<(string Image, string Text)> Lines);

/// <summary>A newer model set: what it is, which files would be downloaded and how many bytes that is.</summary>
public sealed record ModelOffer(ModelSet Models, IReadOnlyList<string> Download, long Size, SelfTest SelfTest);

/// <summary>
/// Model updates (docs/models.md, ADR 0011), the same steps in every app: the model list from the latest release (the
/// Hub's newest tagged config.json when GitHub can't be reached), only the changed files downloaded by commit and
/// sha256-checked into a staging folder, the self-test lines read with the new reader, then one atomic write switches
/// to it. The update folder holds only the files that differ from the ones the app came with; <see cref="Path"/>
/// resolves every model to one or the other.
/// </summary>
public sealed class ModelUpdates
{
  public const int ListSchema = 1;
  public static readonly IReadOnlySet<int> Contracts = new HashSet<int> { 1 };
  public const string ListUrl = "https://github.com/saeid-h/ketab-ocr-apps/releases/latest/download/";

  private readonly string _dir;
  private readonly Func<string, string> _builtInPath;
  private readonly string _platform;
  private readonly string _appVersion;
  private readonly string _hubRepo;
  private ModelSet? _active;

  /// <summary>Fetches a URL (the list, the self-test images, the Hub's answers). Replaced in tests.</summary>
  public Func<string, CancellationToken, Task<byte[]>> Get { get; set; } = DefaultGet;

  /// <summary>Downloads a URL into a file, reporting bytes done. Replaced in tests.</summary>
  public Func<string, string, Action<long>, CancellationToken, Task> Download { get; set; } = DefaultDownload;

  public ModelSet BuiltIn { get; }

  /// <summary>Why the app went back to its built-in models during this run, to show once ("" when it didn't).</summary>
  public string FellBack { get; private set; } = "";

  /// <param name="dir">The app's folder for updates (holds active.json, updates/, selftest/).</param>
  /// <param name="builtIn">The models the app came with.</param>
  /// <param name="builtInPath">Where a built-in model is: the reader inside the app, the book models in the pack.</param>
  /// <param name="platform">This app's key in the list's min_app ("windows", "android", "macos", "ios").</param>
  public ModelUpdates(string dir, ModelSet builtIn, Func<string, string> builtInPath, string platform, string appVersion,
    string hubRepo = "iw4p/ketab-ocr")
  {
    _dir = dir;
    BuiltIn = builtIn;
    _builtInPath = builtInPath;
    _platform = platform;
    _appVersion = appVersion;
    _hubRepo = hubRepo;
  }

  private string ActiveFile => System.IO.Path.Combine(_dir, "active.json");
  private string UpdatesDir => System.IO.Path.Combine(_dir, "updates");
  private string SelfTestDir => System.IO.Path.Combine(_dir, "selftest");
  private string Folder(ModelSet set) => System.IO.Path.Combine(UpdatesDir, set.Revision[..10]);

  /// <summary>The set the app reads with.</summary>
  public ModelSet Active => _active ??= LoadActive();

  public bool Updated => !ReferenceEquals(Active, BuiltIn);

  private bool Differs(ModelSet set, string name) =>
    !BuiltIn.Files.TryGetValue(name, out var builtIn) || builtIn.Sha256 != set.Files[name].Sha256;

  /// <summary>Where a model of the active set is: the update folder for a file the update changed, else built in.</summary>
  public string Path(string name) => Path(Active, name);

  private string Path(ModelSet set, string name) =>
    !ReferenceEquals(set, BuiltIn) && Differs(set, name) ? System.IO.Path.Combine(Folder(set), name) : _builtInPath(name);

  /// <summary>Files of the active set the update changed but that are not downloaded yet (book models installed after
  /// the update); <see cref="FetchMissing"/> gets them.</summary>
  public IReadOnlyList<string> Missing(IEnumerable<string> names) => Updated
    ? names.Where(n => Differs(Active, n) && !Present(System.IO.Path.Combine(Folder(Active), n), Active.Files[n])).ToList()
    : [];

  private static bool Present(string path, ModelFile file) => new FileInfo(path) is { Exists: true } info && info.Length == file.Size;

  private ModelSet LoadActive()
  {
    try
    {
      if (!File.Exists(ActiveFile)) return BuiltIn;
      var d = JsonNode.Parse(File.ReadAllText(ActiveFile))!;
      var files = d["files"]!.AsObject().ToDictionary(
        f => f.Key, f => new ModelFile(f.Value!["size"]!.GetValue<long>(), f.Value!["sha256"]!.GetValue<string>()));
      var set = new ModelSet(d["tag"]!.GetValue<string>(), d["revision"]!.GetValue<string>(), d["reader"]!.GetValue<string>(), files);
      return set.ReaderFiles.All(n => !Differs(set, n) || Present(System.IO.Path.Combine(Folder(set), n), set.Files[n])) ? set : BuiltIn;
    }
    catch (Exception e) when (e is IOException or JsonException or InvalidOperationException or NullReferenceException or KeyNotFoundException)
    {
      return BuiltIn;
    }
  }

  // ------------------------------------------------------------------ checking

  /// <summary>A newer set to offer, or why there is none: "current", "app" (this app is too old for it) or
  /// "untestable" (no self-test lines kept yet). Throws when neither list can be read.</summary>
  /// <param name="bookInstalled">The book models are installed: their changes are part of the update too.</param>
  public async Task<object> Check(bool bookInstalled, CancellationToken token = default)
  {
    JsonNode entry;
    try
    {
      entry = await ReleaseList(token);
    }
    catch (Exception first) when (first is not OperationCanceledException)
    {
      try
      {
        entry = await HubList(token);
      }
      catch (FileNotFoundException)
      {
        return "untestable";
      }
      catch (Exception) when (!token.IsCancellationRequested)
      {
        throw first;
      }
    }
    if (entry["schema"]?.GetValue<int>() != ListSchema || !Contracts.Contains(entry["contract"]?.GetValue<int>() ?? 0)) return "app";
    var minimum = entry["min_app"]?[_platform]?.GetValue<string>() ?? "0";
    if (Version(_appVersion).CompareTo(Version(minimum)) < 0) return "app";
    var files = entry["files"]!.AsObject().ToDictionary(
      f => f.Key, f => new ModelFile(f.Value!["size"]!.GetValue<long>(), f.Value!["sha256"]!.GetValue<string>()));
    var set = new ModelSet(entry["hub_tag"]!.GetValue<string>(), entry["revision"]!.GetValue<string>(), entry["reader"]!.GetValue<string>(), files);
    var needed = set.ReaderFiles.Concat(bookInstalled ? set.BookFiles : []).ToList();
    if (needed.Any(n => !files.ContainsKey(n))) return "app";
    var changed = needed.Where(n => !Active.Files.TryGetValue(n, out var f) || f.Sha256 != files[n].Sha256).ToList();
    if (changed.Count == 0) return "current";
    var download = needed.Where(n => Differs(set, n) && !SameAsActiveUpdate(set, n)).ToList();
    var selftest = entry["selftest"]!;
    var lines = selftest["lines"]!.AsArray().Select(l => (l!["image"]!.GetValue<string>(), l["text"]!.GetValue<string>())).ToList();
    return new ModelOffer(set, download, download.Sum(n => files[n].Size), new SelfTest(selftest["max_cer"]!.GetValue<double>(), lines));
  }

  private bool SameAsActiveUpdate(ModelSet set, string name) =>
    Updated && Active.Files.TryGetValue(name, out var f) && f.Sha256 == set.Files[name].Sha256 && Differs(Active, name);

  internal static Version Version(string v) =>
    System.Version.TryParse(string.Join('.', v.Split('.').Select(p => new string(p.TakeWhile(char.IsDigit).ToArray())).Where(p => p.Length > 0).DefaultIfEmpty("0")), out var parsed)
      ? parsed : new Version(0, 0);

  /// <summary>models.json of the latest release; its self-test images are kept (sha256-checked) for later checks.</summary>
  private async Task<JsonNode> ReleaseList(CancellationToken token)
  {
    var entry = JsonNode.Parse(await Get(ListUrl + "models.json", token))!;
    Directory.CreateDirectory(SelfTestDir);
    var lines = new JsonArray();
    foreach (var line in entry["selftest"]!["lines"]!.AsArray())
    {
      var image = line!["image"]!.GetValue<string>();
      var sha = line["sha256"]!.GetValue<string>();
      var path = System.IO.Path.Combine(SelfTestDir, System.IO.Path.GetFileName(image));
      if (!File.Exists(path) || Sha256(await File.ReadAllBytesAsync(path, token)) != sha)
      {
        var data = await Get(ListUrl + image, token);
        if (Sha256(data) != sha) throw new InvalidDataException($"{image} does not match its sha256");
        await File.WriteAllBytesAsync(path, data, token);
      }
      lines.Add(new JsonObject { ["image"] = path, ["text"] = line["text"]!.GetValue<string>() });
    }
    var selftest = new JsonObject { ["max_cer"] = entry["selftest"]!["max_cer"]!.GetValue<double>(), ["lines"] = lines };
    await File.WriteAllTextAsync(System.IO.Path.Combine(SelfTestDir, "selftest.json"), selftest.ToJsonString(), token);
    entry["selftest"] = selftest;
    return entry;
  }

  /// <summary>The newest tagged config.json on the Hub, when it lists the reader contract and every file's sha256
  /// (iw4p/ketab-ocr MODELS.md); the self-test lines kept from the last release list (FileNotFoundException without).</summary>
  private async Task<JsonNode> HubList(CancellationToken token)
  {
    var api = $"https://huggingface.co/api/models/{_hubRepo}";
    var tags = JsonNode.Parse(await Get(api + "/refs", token))!["tags"]!.AsArray()
      .Select(t => (Name: t!["name"]!.GetValue<string>(), Commit: t["targetCommit"]!.GetValue<string>()))
      .Where(t => Version(t.Name.TrimStart('v')) > new Version(0, 0)).ToList();
    var tag = tags.MaxBy(t => Version(t.Name.TrimStart('v')));
    var config = JsonNode.Parse(await Get($"https://huggingface.co/{_hubRepo}/resolve/{tag.Commit}/config.json", token))!;
    if (config["contract"] == null || config["files"] is not JsonObject hashes)
      throw new InvalidDataException("the Hub's config.json does not list its files yet");
    var sizes = JsonNode.Parse(await Get($"{api}/tree/{tag.Commit}?recursive=true", token))!.AsArray()
      .Where(t => t!["type"]?.GetValue<string>() == "file")
      .ToDictionary(t => t!["path"]!.GetValue<string>(), t => t!["size"]!.GetValue<long>());
    var kept = System.IO.Path.Combine(SelfTestDir, "selftest.json");
    if (!File.Exists(kept)) throw new FileNotFoundException("no self-test lines kept yet", kept);
    var selftest = JsonNode.Parse(await File.ReadAllTextAsync(kept, token))!;
    var files = new JsonObject();
    foreach (var (name, sha) in hashes)
      if (sizes.TryGetValue(name, out var size)) files[name] = new JsonObject { ["size"] = size, ["sha256"] = sha!.GetValue<string>() };
    return new JsonObject
    {
      ["schema"] = ListSchema, ["contract"] = config["contract"]!.GetValue<int>(), ["hub_tag"] = tag.Name,
      ["revision"] = tag.Commit, ["reader"] = config["default_version"]!.GetValue<string>(), ["files"] = files,
      ["min_app"] = new JsonObject(), ["selftest"] = selftest,
    };
  }

  // ------------------------------------------------------------------ installing

  /// <summary>Downloads the offer into a staging folder (sha256-checked), reads the self-test lines with the new reader,
  /// then switches to it in one step and deletes the update it replaces. On any failure nothing changes.</summary>
  /// <param name="progress">("download", bytes done, bytes in all), then ("test", 0, 0).</param>
  public async Task Install(ModelOffer offer, Action<string, long, long> progress, CancellationToken token = default)
  {
    var set = offer.Models;
    var staging = System.IO.Path.Combine(_dir, "staging");
    if (Directory.Exists(staging)) Directory.Delete(staging, true);
    try
    {
      Directory.CreateDirectory(staging);
      // files the update set holds: those that differ from the built-in ones (and are needed now)
      foreach (var name in set.Files.Keys.Where(n => Differs(set, n) && !offer.Download.Contains(n) && SameAsActiveUpdate(set, n)))
        if (Present(Path(name), set.Files[name])) Copy(Path(name), System.IO.Path.Combine(staging, name));
      long done = 0;
      foreach (var name in offer.Download)
      {
        var start = done;
        await Fetch(set, name, System.IO.Path.Combine(staging, name), n => progress("download", start + n, offer.Size), token);
        done += set.Files[name].Size;
      }
      progress("test", 0, 0);
      string Staged(string name) => !Differs(set, name) ? _builtInPath(name) : System.IO.Path.Combine(staging, name);
      var cer = SelfTestCer(Staged(set.ReaderFile), Staged("book/lines.onnx"), offer.SelfTest);
      if (cer > offer.SelfTest.MaxCer) throw new SelfTestFailedException(cer);
      var target = Folder(set);
      if (Directory.Exists(target)) Directory.Delete(target, true);
      Directory.CreateDirectory(UpdatesDir);
      Directory.Move(staging, target);
    }
    catch
    {
      if (Directory.Exists(staging)) Directory.Delete(staging, true);
      throw;
    }
    var old = Updated ? Folder(Active) : null;
    var record = new JsonObject
    {
      ["tag"] = set.Tag, ["revision"] = set.Revision, ["reader"] = set.Reader,
      ["files"] = new JsonObject(set.Files.Select(f => KeyValuePair.Create<string, JsonNode?>(
        f.Key, new JsonObject { ["size"] = f.Value.Size, ["sha256"] = f.Value.Sha256 }))),
    };
    var part = ActiveFile + ".part";
    await File.WriteAllTextAsync(part, record.ToJsonString(new JsonSerializerOptions { WriteIndented = true }), token);
    File.Move(part, ActiveFile, overwrite: true);  // the switch
    if (old != null && old != Folder(set) && Directory.Exists(old)) Directory.Delete(old, true);
    _active = null;
  }

  /// <summary>Downloads the files <see cref="Missing"/> names into the active update's folder.</summary>
  public async Task FetchMissing(IEnumerable<string> names, Action<long, long> progress, CancellationToken token = default)
  {
    var missing = Missing(names);
    var total = missing.Sum(n => Active.Files[n].Size);
    long done = 0;
    foreach (var name in missing)
    {
      var start = done;
      await Fetch(Active, name, System.IO.Path.Combine(Folder(Active), name), n => progress(start + n, total), token);
      done += Active.Files[name].Size;
    }
  }

  private async Task Fetch(ModelSet set, string name, string target, Action<long> progress, CancellationToken token)
  {
    Directory.CreateDirectory(System.IO.Path.GetDirectoryName(target)!);
    await Download($"https://huggingface.co/{_hubRepo}/resolve/{set.Revision}/{name}", target, progress, token);
    await using var stream = File.OpenRead(target);
    var sha = Convert.ToHexStringLower(await SHA256.HashDataAsync(stream, token));
    stream.Close();
    if (sha != set.Files[name].Sha256)
    {
      File.Delete(target);
      throw new InvalidDataException($"{name} does not match its sha256");
    }
  }

  private static void Copy(string from, string to)
  {
    Directory.CreateDirectory(System.IO.Path.GetDirectoryName(to)!);
    File.Copy(from, to, true);
  }

  /// <summary>The mean character error rate of a reader on the self-test lines.</summary>
  public static double SelfTestCer(string reader, string lines, SelfTest test)
  {
    using var ocr = new KetabOcr(reader, lines);
    return test.Lines.Average(l =>
    {
      using var gray = Images.ReadGray(l.Image, orient: false);
      return Cer(ocr.Read(gray).Text, l.Text);
    });
  }

  public static double Cer(string text, string truth)
  {
    var previous = Enumerable.Range(0, truth.Length + 1).ToArray();
    for (var i = 1; i <= text.Length; i++)
    {
      var row = new int[truth.Length + 1];
      row[0] = i;
      for (var j = 1; j <= truth.Length; j++)
        row[j] = Math.Min(Math.Min(previous[j] + 1, row[j - 1] + 1), previous[j - 1] + (text[i - 1] == truth[j - 1] ? 0 : 1));
      previous = row;
    }
    return (double)previous[^1] / Math.Max(1, truth.Length);
  }

  // ------------------------------------------------------------------ the way back

  /// <summary>Back to the built-in models; the update is deleted. With a reason, it is shown once in Help.</summary>
  public void UseBuiltIn(string reason = "")
  {
    if (File.Exists(ActiveFile)) File.Delete(ActiveFile);
    if (Directory.Exists(UpdatesDir)) Directory.Delete(UpdatesDir, true);
    if (reason != "") FellBack = reason;
    _active = null;
  }

  /// <summary>At start: an update in use when the app closed unexpectedly twice in a row is given up.</summary>
  public void CheckCrashes(bool lastRunCrashed)
  {
    var counter = System.IO.Path.Combine(_dir, "update-crashes.txt");
    if (!File.Exists(ActiveFile) || !lastRunCrashed)
    {
      if (File.Exists(counter)) File.Delete(counter);
      return;
    }
    var count = (File.Exists(counter) && int.TryParse(File.ReadAllText(counter), out var n) ? n : 0) + 1;
    if (count >= 2)
    {
      File.Delete(counter);
      UseBuiltIn("the app closed unexpectedly twice in a row with the updated models");
    }
    else
    {
      Directory.CreateDirectory(_dir);
      File.WriteAllText(counter, count.ToString());
    }
  }

  private static string Sha256(byte[] data) => Convert.ToHexStringLower(SHA256.HashData(data));

  internal static async Task<byte[]> DefaultGet(string url, CancellationToken token)
  {
    using var http = new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
    return await http.GetByteArrayAsync(url, token);
  }

  private static async Task DefaultDownload(string url, string target, Action<long> progress, CancellationToken token)
  {
    using var http = new HttpClient { Timeout = Timeout.InfiniteTimeSpan };
    using var response = await http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, token);
    response.EnsureSuccessStatusCode();
    await using var input = await response.Content.ReadAsStreamAsync(token);
    await using var output = File.Create(target);
    var buffer = new byte[1 << 16];
    long done = 0;
    int n;
    while ((n = await input.ReadAsync(buffer, token)) > 0)
    {
      await output.WriteAsync(buffer.AsMemory(0, n), token);
      done += n;
      progress(done);
    }
  }
}

/// <summary>The new reader misread the self-test lines.</summary>
public sealed class SelfTestFailedException(double cer) : Exception($"the new model misread the sample lines ({100 * cer:F1}% of the letters)")
{
  public double Cer { get; } = cer;
}
