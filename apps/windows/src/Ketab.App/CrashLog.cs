using System.Reflection;
using System.Runtime.InteropServices;

namespace Ketab.App;

/// <summary>
/// A plain-text crash report the user can copy from Help and send with an issue: errors that would close the app, and
/// (for crashes in native code, which .NET cannot catch) a note on the next start that the app closed unexpectedly,
/// with what it was doing then. It holds no text or images read; error
/// messages in it can name a file the app was using.
/// </summary>
public static class CrashLog
{
  private const int MaxBytes = 64 * 1024;  // keep the newest part
  private static readonly object Lock = new();

  public static string File => Path.Combine(Storage.Data, "crash.log");
  private static string Marker => Path.Combine(Storage.Data, "running.txt");

  /// <summary>The last run did not end normally (read at <see cref="Start"/>).</summary>
  public static bool LastRunCrashed { get; private set; }

  /// <summary>At start: catch errors that would close the app, and report the last run if it did not end normally.</summary>
  public static void Start()
  {
    AppDomain.CurrentDomain.UnhandledException += (_, e) => Record("Unhandled error", e.ExceptionObject.ToString() ?? "");
    TaskScheduler.UnobservedTaskException += (_, e) => Record("Unobserved task error", e.Exception.ToString());
    try
    {
      LastRunCrashed = System.IO.File.Exists(Marker);
      if (LastRunCrashed)
        Record("The app closed unexpectedly (a crash outside .NET, or it was ended)", "Last activity: " + System.IO.File.ReadAllText(Marker));
    }
    catch (IOException)
    {
    }
    Note("started");
  }

  /// <summary>What the app is doing now, kept until the next note: shown in the report if the app crashes meanwhile.</summary>
  public static void Note(string activity)
  {
    try
    {
      Directory.CreateDirectory(Storage.Data);
      System.IO.File.WriteAllText(Marker, $"{DateTime.Now:yyyy-MM-dd HH:mm:ss} {activity}");
    }
    catch (IOException)
    {
    }
    catch (UnauthorizedAccessException)
    {
    }
  }

  /// <summary>On a normal exit.</summary>
  public static void Stop()
  {
    try
    {
      System.IO.File.Delete(Marker);
    }
    catch (IOException)
    {
    }
  }

  public static void Record(string what, string details)
  {
    lock (Lock)
    {
      try
      {
        Directory.CreateDirectory(Storage.Data);
        var entry = $"=== {DateTime.Now:yyyy-MM-dd HH:mm:ss} {what}\n{Environment()}\n{details}\n\n";
        var old = System.IO.File.Exists(File) ? System.IO.File.ReadAllText(File) : "";
        var text = old + entry;
        if (text.Length > MaxBytes) text = text[^MaxBytes..];
        System.IO.File.WriteAllText(File, text);
      }
      catch (IOException)
      {
      }
      catch (UnauthorizedAccessException)
      {
      }
    }
  }

  /// <summary>The report, or null when there is none.</summary>
  public static string? Read()
  {
    try
    {
      return System.IO.File.Exists(File) ? System.IO.File.ReadAllText(File) : null;
    }
    catch (IOException)
    {
      return null;
    }
  }

  private static string Environment()
  {
    var version = Assembly.GetExecutingAssembly().GetName().Version!;
    var memory = GC.GetGCMemoryInfo().TotalAvailableMemoryBytes / (1024 * 1024);
    return $"Ketab OCR {version.Major}.{version.Minor}.{version.Build}, {RuntimeInformation.OSDescription} " +
           $"{RuntimeInformation.OSArchitecture}, {System.Environment.ProcessorCount} CPUs, {memory} MB memory, " +
           $"{RuntimeInformation.FrameworkDescription}";
  }
}
