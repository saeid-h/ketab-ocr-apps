using System.Security.Cryptography;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace Ketab.Core;

/// <summary>A newer version of this app: its file in our latest release, and what is new (English and Farsi).</summary>
public sealed record AppUpdate(
  string Version, string Release, string File, long Size, string Sha256, IReadOnlyDictionary<string, string> News)
{
  /// <summary>The file in that release (never one the list could point elsewhere).</summary>
  public string Url => $"{AppUpdates.Releases}download/{Release}/{File}";
  public string Page => $"{AppUpdates.Releases}tag/{Release}";
}

/// <summary>
/// The app's own updates (ADR 0013), the same in every app: <c>apps.json</c> of our latest release says which version
/// it carries. The list counts only with our signature (<c>apps.json.sig</c>), made with a key that is not on GitHub.
/// Only looked at when the user asks, or weekly if they turned that on; nothing about the user is sent.
/// </summary>
/// <param name="platform">This app in the list ("windows").</param>
/// <param name="kind">This device's kind of file ("x64").</param>
/// <param name="appVersion">The version running now.</param>
public sealed class AppUpdates(string platform, string kind, string appVersion)
{
  public const string Releases = "https://github.com/saeid-h/ketab-ocr-apps/releases/";

  // the public half of the update key (ECDSA P-256), the same in every app; see docs/releasing.md
  private const string OurKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEY45S2sWhU4ALJRyHGqo/IpRclnkv" +
    "KzobcV/NFSG7IotidXfcUPn5X9Xv56ZQFrc6iWrZB8kNnIADJQyOBBfSVQ==";
  private static readonly Regex Safe = new(@"\A[A-Za-z0-9_][A-Za-z0-9._-]*\z");

  /// <summary>Fetches a URL. Replaced in tests.</summary>
  public Func<string, CancellationToken, Task<byte[]>> Get { get; set; } = ModelUpdates.DefaultGet;

  /// <summary>Whose signature the list must have (its public key, DER). Replaced in tests.</summary>
  public byte[] Key { get; set; } = Convert.FromBase64String(OurKey);

  /// <summary>The newer version, or null when this is the newest. Throws when the list can't be read or isn't signed by
  /// us.</summary>
  public async Task<AppUpdate?> Check(CancellationToken token = default)
  {
    var data = await Get(ModelUpdates.ListUrl + "apps.json", token);
    var signature = await Get(ModelUpdates.ListUrl + "apps.json.sig", token);
    using var key = ECDsa.Create();
    key.ImportSubjectPublicKeyInfo(Key, out _);
    if (!key.VerifyData(data, signature, HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence))
      throw new InvalidDataException("the app list is not signed by us");
    var list = JsonNode.Parse(data)!;
    if (list["schema"]!.GetValue<int>() != 1) throw new InvalidDataException("unknown app list");
    var app = list["apps"]![platform]!;
    var version = app["version"]!.GetValue<string>();
    if (ModelUpdates.Version(version) <= ModelUpdates.Version(appVersion) || app["files"]![kind] is not { } file) return null;
    var release = list["release"]!.GetValue<string>();
    var name = file["name"]!.GetValue<string>();
    if (!Safe.IsMatch(release) || !Safe.IsMatch(name)) throw new InvalidDataException("unexpected name in the app list");
    var news = list["news"]!.AsObject().ToDictionary(n => n.Key, n => n.Value!.GetValue<string>());
    return new AppUpdate(version, release, name, file["size"]!.GetValue<long>(), file["sha256"]!.GetValue<string>(), news);
  }
}
