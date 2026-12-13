using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;

namespace Ketab.Core.Tests;

/// <summary>
/// Model updates (docs/models.md) against a fake release and Hub in a scratch folder, as the Python app's tests: the
/// reader is the real one (models/.cache), so the self-test reads for real.
/// </summary>
public sealed class ModelUpdatesTest : IDisposable
{
  private const string NewRevision = "1111111111111111111111111111111111111111";
  private static readonly string[] SelfTestLines = ["synth_digits.png", "synth_zwnj.png", "upstream_example_3.png"];

  private readonly string _dir = Path.Combine(Path.GetTempPath(), "ketab-updates-" + Guid.NewGuid().ToString("N"));
  private readonly JsonNode _lock = JsonNode.Parse(File.ReadAllText(Path.Combine(Repo.Root, "models", "models.lock.json")))!;
  private JsonObject _list;
  private bool _github = true;
  private (JsonNode Refs, JsonNode Config, JsonNode Tree)? _hub;
  private bool _corrupt;
  private readonly List<string> _downloads = [];

  public ModelUpdatesTest() => _list = List();

  public void Dispose()
  {
    if (Directory.Exists(_dir)) Directory.Delete(_dir, true);
  }

  /// <summary>models.json as the release job builds it, for a newer Hub tag on another commit.</summary>
  private JsonObject List(string tag = "v9.9.9", string revision = NewRevision)
  {
    var truth = JsonNode.Parse(File.ReadAllText(Repo.Samples("ground_truth.json")))!;
    var lines = new JsonArray(SelfTestLines.Select(n => (JsonNode)new JsonObject
    {
      ["image"] = "selftest-" + n,
      ["sha256"] = Convert.ToHexStringLower(SHA256.HashData(File.ReadAllBytes(Repo.Samples("lines/" + n)))),
      ["text"] = truth["lines/" + n]!.GetValue<string>(),
    }).ToArray());
    return new JsonObject
    {
      ["schema"] = 1, ["contract"] = 1, ["hf_repo"] = "iw4p/ketab-ocr", ["hub_tag"] = tag, ["revision"] = revision,
      ["reader"] = "v10", ["files"] = _lock["files"]!.DeepClone(),
      ["min_app"] = new JsonObject { ["windows"] = "0.2.0" },
      ["selftest"] = new JsonObject { ["max_cer"] = 0.05, ["lines"] = lines },
    };
  }

  /// <summary>The app's models as built from the lock, with the reader's (and optionally other files') recorded sha256
  /// made "older", so the list's are newer.</summary>
  private ModelUpdates Updates(params string[] older)
  {
    var builtIn = ModelSet.FromLock(_lock);
    var files = builtIn.Files.ToDictionary(f => f.Key, f => older.Append("models/v10.onnx").Contains(f.Key) ? f.Value with { Sha256 = new string('0', 64) } : f.Value);
    var updates = new ModelUpdates(_dir, builtIn with { Files = files }, Repo.Model, "windows", "0.2.0")
    {
      Get = (url, _) =>
      {
        if (url.StartsWith(ModelUpdates.ListUrl))
        {
          if (!_github) throw new HttpRequestException("GitHub can't be reached");
          var name = url[ModelUpdates.ListUrl.Length..];
          return Task.FromResult(name == "models.json"
            ? Encoding.UTF8.GetBytes(_list.ToJsonString())
            : File.ReadAllBytes(Repo.Samples("lines/" + name["selftest-".Length..])));
        }
        if (_hub is not { } hub) throw new HttpRequestException("the Hub can't be reached");
        var answer = url.EndsWith("/refs") ? hub.Refs : url.EndsWith("config.json") ? hub.Config : hub.Tree;
        return Task.FromResult(Encoding.UTF8.GetBytes(answer.ToJsonString()));
      },
      Download = (url, target, progress, _) =>
      {
        var name = url[(url.IndexOf("/resolve/", StringComparison.Ordinal) + "/resolve/".Length + 41)..];
        _downloads.Add($"{name}@{url.Split("/resolve/")[1][..40]}");
        if (_corrupt) File.WriteAllBytes(target, new byte[new FileInfo(Repo.Model(name)).Length]);
        else File.Copy(Repo.Model(name), target, true);
        progress(new FileInfo(target).Length);
        return Task.CompletedTask;
      },
    };
    return updates;
  }

  private static string Read(ModelUpdates u, string line = "upstream_example_1.png")
  {
    using var ocr = new KetabOcr(u.Path(u.Active.ReaderFile), u.Path("book/lines.onnx"));
    using var gray = Images.ReadGray(Repo.Samples("lines/" + line), orient: false);
    return ocr.Read(gray).Text;
  }

  [Fact]
  public async Task AnUpdateIsDownloadedTestedAndSwitchedTo()
  {
    var u = Updates();
    var offer = Assert.IsType<ModelOffer>(await u.Check(bookInstalled: false));
    Assert.Equal(["models/v10.onnx"], offer.Download);  // the line finder is the same as the built-in one
    await u.Install(offer, (_, _, _) => { });
    Assert.Equal([$"models/v10.onnx@{NewRevision}"], _downloads);
    Assert.True(u.Updated);
    Assert.Equal(("v9.9.9", NewRevision), (u.Active.Tag, u.Active.Revision));
    Assert.StartsWith(Path.Combine(_dir, "updates", NewRevision[..10]), u.Path("models/v10.onnx"));
    Assert.Equal(Repo.Model("book/lines.onnx"), u.Path("book/lines.onnx"));
    Assert.False(Directory.Exists(Path.Combine(_dir, "staging")));
    Assert.Equal("کتاب خواندن بهترین راه برای یادگیری است.", Read(u));
    Assert.Equal("current", await u.Check(bookInstalled: false));
    Assert.True(Updates().Updated);  // a new start reads active.json
  }

  [Fact]
  public async Task AFileWithTheWrongSha256ChangesNothing()
  {
    var u = Updates();
    _corrupt = true;
    var offer = (ModelOffer)await u.Check(false);
    await Assert.ThrowsAsync<InvalidDataException>(() => u.Install(offer, (_, _, _) => { }));
    Assert.False(u.Updated);
    Assert.False(Directory.Exists(Path.Combine(_dir, "staging")));
  }

  [Fact]
  public async Task AReaderThatFailsTheSelfTestChangesNothing()
  {
    foreach (var line in _list["selftest"]!["lines"]!.AsArray()) line!["text"] = "متنی کاملاً دیگر که در تصویر نیست";
    var u = Updates();
    var offer = (ModelOffer)await u.Check(false);
    await Assert.ThrowsAsync<SelfTestFailedException>(() => u.Install(offer, (_, _, _) => { }));
    Assert.False(u.Updated);
  }

  [Fact]
  public async Task AFailedSecondUpdateKeepsTheFirst()
  {
    var u = Updates();
    await u.Install((ModelOffer)await u.Check(false), (_, _, _) => { });
    var first = u.Active;
    _list = List("v9.9.10", "2222222222222222222222222222222222222222");
    _list["files"]!["models/v10.onnx"]!["sha256"] = new string('f', 64);  // what the download won't match
    var offer = (ModelOffer)await u.Check(false);
    await Assert.ThrowsAsync<InvalidDataException>(() => u.Install(offer, (_, _, _) => { }));
    Assert.Equal(first.Revision, Updates().Active.Revision);
  }

  [Fact]
  public async Task ListsTheAppCannotUseAreNotOffered()
  {
    var u = Updates();
    _list["contract"] = 2;
    Assert.Equal("app", await u.Check(false));
    _list = List();
    _list["min_app"]!["windows"] = "9.0.0";
    Assert.Equal("app", await u.Check(false));
    _list = List();
    _list["schema"] = 2;
    Assert.Equal("app", await u.Check(false));
  }

  [Fact]
  public async Task TheSameFilesAreCurrent()
  {
    var u = Updates();
    _list["files"]!["models/v10.onnx"]!["sha256"] = new string('0', 64);
    Assert.Equal("current", await u.Check(false));
  }

  [Fact]
  public async Task WithoutGitHubTheHubListIsUsedWithTheKeptSelfTest()
  {
    var files = _lock["files"]!.AsObject();
    _hub = (
      new JsonObject { ["tags"] = new JsonArray(
        new JsonObject { ["name"] = "v1.8.0", ["targetCommit"] = _lock["revision"]!.GetValue<string>() },
        new JsonObject { ["name"] = "v9.9.9", ["targetCommit"] = NewRevision }) },
      new JsonObject { ["default_version"] = "v10", ["contract"] = 1, ["files"] = new JsonObject(files.Select(f =>
        KeyValuePair.Create<string, JsonNode?>(f.Key, f.Value!["sha256"]!.GetValue<string>()))) },
      new JsonArray(files.Select(f => (JsonNode)new JsonObject { ["type"] = "file", ["path"] = f.Key, ["size"] = f.Value!["size"]!.GetValue<long>() }).ToArray()));
    var u = Updates();
    _github = false;
    Assert.Equal("untestable", await u.Check(false));  // no self-test lines kept yet
    _github = true;
    await u.Check(false);  // keeps them
    _github = false;
    var offer = Assert.IsType<ModelOffer>(await u.Check(false));
    Assert.Equal("v9.9.9", offer.Models.Tag);
    await u.Install(offer, (_, _, _) => { });
    Assert.Equal(NewRevision, u.Active.Revision);
  }

  [Fact]
  public async Task WithoutGitHubAndAHubListWithoutFilesTheCheckFails()
  {
    _hub = (new JsonObject { ["tags"] = new JsonArray(new JsonObject { ["name"] = "v1.8.0", ["targetCommit"] = NewRevision }) },
      new JsonObject { ["default_version"] = "v10" }, new JsonArray());
    _github = false;
    await Assert.ThrowsAsync<HttpRequestException>(() => Updates().Check(false));
  }

  [Fact]
  public async Task BookModelsInstalledAfterAnUpdateGetItsChangedFiles()
  {
    var u = Updates("book/english.onnx");
    var offer = (ModelOffer)await u.Check(bookInstalled: false);
    Assert.DoesNotContain("book/english.onnx", offer.Download);  // no book models yet: nothing of theirs to download
    await u.Install(offer, (_, _, _) => { });
    Assert.Equal(["book/english.onnx"], u.Missing(u.Active.BookFiles));
    await u.FetchMissing(u.Active.BookFiles, (_, _) => { });
    Assert.Empty(u.Missing(u.Active.BookFiles));
    Assert.StartsWith(Path.Combine(_dir, "updates"), u.Path("book/english.onnx"));
    Assert.Equal(Repo.Model("book/layout.onnx"), u.Path("book/layout.onnx"));
  }

  [Fact]
  public async Task TwoUnexpectedExitsInARowGiveTheUpdateUp()
  {
    var u = Updates();
    await u.Install((ModelOffer)await u.Check(false), (_, _, _) => { });
    u.CheckCrashes(true);
    Assert.True(u.Updated);
    u.CheckCrashes(true);
    Assert.False(u.Updated);
    Assert.Contains("twice", u.FellBack);
  }

  [Fact]
  public async Task ANormalExitResetsTheCount()
  {
    var u = Updates();
    await u.Install((ModelOffer)await u.Check(false), (_, _, _) => { });
    u.CheckCrashes(true);
    u.CheckCrashes(false);
    u.CheckCrashes(true);
    Assert.True(u.Updated);
  }

  [Fact]
  public async Task BackToTheBuiltInModels()
  {
    var u = Updates();
    await u.Install((ModelOffer)await u.Check(false), (_, _, _) => { });
    u.UseBuiltIn();
    Assert.False(u.Updated);
    Assert.False(Directory.Exists(Path.Combine(_dir, "updates")));
    Assert.Equal("", u.FellBack);
  }

  [Fact]
  public void CerCountsEdits()
  {
    Assert.Equal(0, ModelUpdates.Cer("کتاب", "کتاب"));
    Assert.Equal(0.25, ModelUpdates.Cer("کتب", "کتاب"));
  }
}
