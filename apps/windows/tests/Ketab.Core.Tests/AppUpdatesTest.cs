using System.Security.Cryptography;
using System.Text;
using Ketab.Core.Book;
using Xunit;

namespace Ketab.Core.Tests;

public class AppUpdatesTest
{
  private static readonly ECDsa Keys = ECDsa.Create(ECCurve.NamedCurves.nistP256);

  private static byte[] Sign(byte[] data) => Keys.SignData(data, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);

  private static AppUpdates Updates(string version, string name = "app.exe", int schema = 1)
  {
    var list = Encoding.UTF8.GetBytes($$$"""
      {"schema": {{{schema}}}, "release": "release-2027.01.01", "news": {"en": "New", "fa": "تازه"},
       "apps": {"windows": {"version": "{{{version}}}",
        "files": {"x64": {"name": "{{{name}}}", "size": 6, "sha256": "00"} } } } }
      """);
    return new("windows", "x64", "0.3.0")
    {
      Key = Keys.ExportSubjectPublicKeyInfo(),
      Get = (url, _) => Task.FromResult(url.EndsWith(".sig") ? Sign(list) : list),
    };
  }

  [Fact]
  public async Task AListWithoutOurSignatureIsRefused()
  {
    foreach (var signature in new byte[][] { Sign("another list"u8.ToArray()), [], "not a signature"u8.ToArray() })
    {
      var u = Updates("0.4.0");
      var get = u.Get;
      u.Get = (url, token) => url.EndsWith(".sig") ? Task.FromResult(signature) : get(url, token);
      await Assert.ThrowsAsync<InvalidDataException>(() => u.Check());
    }
  }

  /// <summary>samples/app-update is signed with the real key, whose public half is in the app.</summary>
  [Fact]
  public async Task TheRealKeyIsInTheApp()
  {
    static byte[] Read(string url) => File.ReadAllBytes(Repo.Samples("app-update/" + url[(url.LastIndexOf('/') + 1)..]));
    var u = new AppUpdates("windows", "x64", "0.3.0") { Get = (url, _) => Task.FromResult(Read(url)) };
    Assert.Null(await u.Check());
    u.Get = (url, _) => Task.FromResult(url.EndsWith(".sig") ? Read(url) : [.. Read(url), (byte)' ']);
    await Assert.ThrowsAsync<InvalidDataException>(() => u.Check());
  }

  [Fact]
  public async Task ANewerVersionIsOffered()
  {
    var u = (await Updates("0.10.0").Check())!;
    Assert.Equal("0.10.0", u.Version);
    Assert.Equal("https://github.com/saeid-h/ketab-ocr-apps/releases/download/release-2027.01.01/app.exe", u.Url);
    Assert.Equal("تازه", u.News["fa"]);
  }

  [Fact]
  public async Task TheSameOrAnOlderVersionIsNot()
  {
    Assert.Null(await Updates("0.3.0").Check());
    Assert.Null(await Updates("0.2.9").Check());
  }

  [Fact]
  public async Task OfflineOrAnUnreadableListIsAnError()
  {
    var offline = Updates("0.4.0");
    offline.Get = (_, _) => throw new HttpRequestException("offline");
    await Assert.ThrowsAsync<HttpRequestException>(() => offline.Check());
    await Assert.ThrowsAsync<InvalidDataException>(() => Updates("0.4.0", schema: 2).Check());
    await Assert.ThrowsAsync<InvalidDataException>(() => Updates("0.4.0", name: "../../evil").Check());
  }
}

/// <summary>The Check step on a saved page: which lines it shows, and what a correction changes.</summary>
public class CheckTest
{
  [Fact]
  public void UnsureLinesAreShownInOrderAndCorrectionsKept()
  {
    var dir = Directory.CreateTempSubdirectory("check").FullName;
    static Line L(string text, string visual, double? confidence, Role role = Role.Body) =>
      new([0, 0, 100, 20], text, visual, role, confidence: confidence);
    List<Line> lines =
    [
      L("کتاب ۱۲", "۱۲ باتک", 0.99), L("گلستن", "نتسلگ", 0.5), L("سر صفحه", "هحفص رس", 0.4, Role.Header),
      L("بوستان", "ناتسوب", 0.7), L("old", "old", null),
    ];
    Directory.CreateDirectory(Path.Combine(dir, "pages"));
    File.WriteAllText(Path.Combine(dir, "pages", "book_p0001.json"),
      new Page("book_p0001", 100, 100, lines, [2, 0, 3, 1, 4], [], []).ToJson().ToJsonString());
    var job = new BookJob(dir);
    Assert.Equal([3, 1], job.Unsure(0));
    job.Check(0, 1, "گلستان ۱۲");
    Assert.Equal([3], job.Unsure(0));
    job.Check(0, 3, "بوستان");
    var page = job.Load(0);
    Assert.Equal("گلستان ۱۲", page.Lines[1].Text);
    Assert.Equal("۱۲ ناتسلگ", page.Lines[1].Visual);
    Assert.Equal("ناتسوب", page.Lines[3].Visual);
    Assert.Equal(0.5, page.Lines[1].Confidence);
    Assert.DoesNotContain(page.Lines, l => l.Unsure);
    Directory.Delete(dir, true);
  }
}
