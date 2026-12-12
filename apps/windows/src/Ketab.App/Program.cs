using Avalonia;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Media;
using Avalonia.Themes.Fluent;

namespace Ketab.App;

public sealed class App : Application
{
  public override void Initialize()
  {
    Styles.Add(new FluentTheme
    {
      Palettes =  // Ketab's teal, as in the Android app
      {
        [Avalonia.Styling.ThemeVariant.Light] = new ColorPaletteResources { Accent = Color.Parse("#17777D") },
        [Avalonia.Styling.ThemeVariant.Dark] = new ColorPaletteResources { Accent = Color.Parse("#4FB3B8") },
      },
    });
    RequestedThemeVariant = Avalonia.Styling.ThemeVariant.Default;  // follows the system's light or dark mode
  }

  public override void OnFrameworkInitializationCompleted()
  {
    if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
    {
      CrashLog.Start();
      Models.Updates.CheckCrashes(CrashLog.LastRunCrashed);
      desktop.Exit += (_, _) => CrashLog.Stop();
      S.Fa = Storage.LoadFarsi();
      var open = desktop.Args?.FirstOrDefault(File.Exists);  // "Open with" Ketab OCR
      desktop.MainWindow = new MainWindow(open);
    }
    base.OnFrameworkInitializationCompleted();
  }
}

public static class Program
{
  [STAThread]
  public static void Main(string[] args) => BuildAvaloniaApp().StartWithClassicDesktopLifetime(args);

  public static AppBuilder BuildAvaloniaApp() => AppBuilder.Configure<App>()
    .UsePlatformDetect()
    .With(new FontManagerOptions
    {
      // Vazirmatn for Persian (and Latin); the system's fonts for anything else
      DefaultFamilyName = "avares://KetabOCR/Assets#Vazirmatn",
    });
}
