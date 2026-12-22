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
      Palettes =
      {
        [Avalonia.Styling.ThemeVariant.Light] = new ColorPaletteResources { Accent = Color.Parse("#2346B0") },
        [Avalonia.Styling.ThemeVariant.Dark] = new ColorPaletteResources { Accent = Color.Parse("#9DB4FF") },
      },
    });
    Palette.AddTo(this);
    Palette.Apply(Storage.Setting("theme"));
  }

  public override void OnFrameworkInitializationCompleted()
  {
    if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
    {
      CrashLog.Start();
      Models.Updates.CheckCrashes(CrashLog.LastRunCrashed);
      Documents.ForgetUnkept();
      desktop.Exit += (_, _) =>
      {
        Documents.ForgetUnkept();
        CrashLog.Stop();
      };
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
