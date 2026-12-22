using System.Diagnostics;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace Ketab.App;

/// <summary>Where the app keeps its files, and its settings.</summary>
public static class Storage
{
  /// <summary>Set to keep everything in one folder (the screenshot tool does, to leave the user's own files alone).</summary>
  private static readonly string? Override = Environment.GetEnvironmentVariable("KETAB_OCR_DATA");

  /// <summary>%LOCALAPPDATA%\KetabOCR on Windows: settings, book models, book conversions in progress.</summary>
  public static string Data { get; } = Override ?? Path.Combine(
    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "KetabOCR");

  /// <summary>The bundled models, next to the program.</summary>
  public static string Bundled(string name) => Path.Combine(AppContext.BaseDirectory, "models", name);

  public static string Books => Path.Combine(Data, "books");
  public static string Documents => Path.Combine(Data, "documents");

  /// <summary>Where converted books are written: Documents\Ketab OCR.</summary>
  public static string Output => Override != null
    ? Path.Combine(Override, "Documents", "Ketab OCR")
    : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments), "Ketab OCR");

  private static string SettingsFile => Path.Combine(Data, "settings.json");

  public static bool LoadFarsi() => Setting("language") == "fa";

  public static void SaveFarsi(bool fa) => SaveSetting("language", fa ? "fa" : "en");

  private static JsonObject Settings()
  {
    try
    {
      return File.Exists(SettingsFile) && JsonNode.Parse(File.ReadAllText(SettingsFile)) is JsonObject o ? o : new JsonObject();
    }
    catch (Exception)
    {
      return new JsonObject();
    }
  }

  /// <summary>A setting (settings.json), or null.</summary>
  public static string? Setting(string key) => Settings()[key]?.GetValue<string>();

  public static void SaveSetting(string key, string value)
  {
    var settings = Settings();
    settings[key] = value;
    Directory.CreateDirectory(Data);
    File.WriteAllText(SettingsFile, settings.ToJsonString());
  }

  /// <summary>Opens a folder, file or web address with the system's own app.</summary>
  public static void Open(string target)
  {
    try
    {
      if (OperatingSystem.IsMacOS()) Process.Start("open", target);
      else if (OperatingSystem.IsLinux()) Process.Start("xdg-open", target);
      else Process.Start(new ProcessStartInfo(target) { UseShellExecute = true });
    }
    catch (Exception)
    {
      // nothing to open it with: nothing else to do
    }
  }

  internal static readonly JsonSerializerOptions Json = new() { WriteIndented = true };
}
