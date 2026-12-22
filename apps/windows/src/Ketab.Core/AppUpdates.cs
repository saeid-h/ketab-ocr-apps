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
/// it carries. Only looked at when the user asks, or weekly if they turned that on; nothing about the user is sent.
/// </summary>
/// <param name="platform">This app in the list ("windows").</param>
/// <param name="kind">This device's kind of file ("x64").</param>
/// <param name="appVersion">The version running now.</param>
public sealed class AppUpdates(string platform, string kind, string appVersion)
{
  public const string Releases = "https://github.com/saeid-h/ketab-ocr-apps/releases/";
  private static readonly Regex Safe = new(@"\A[A-Za-z0-9_][A-Za-z0-9._-]*\z");

  /// <summary>Fetches a URL. Replaced in tests.</summary>
  public Func<string, CancellationToken, Task<byte[]>> Get { get; set; } = ModelUpdates.DefaultGet;

  /// <summary>The newer version, or null when this is the newest. Throws when the list can't be read.</summary>
  public async Task<AppUpdate?> Check(CancellationToken token = default)
  {
    var list = JsonNode.Parse(await Get(ModelUpdates.ListUrl + "apps.json", token))!;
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
