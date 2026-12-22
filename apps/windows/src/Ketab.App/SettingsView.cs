using Avalonia;
using Avalonia.Controls;
using Avalonia.Input.Platform;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Threading;
using Ketab.Core;

namespace Ketab.App;

/// <summary>The app's own updates (ADR 0013): looked for when the user asks, or weekly if they turned that on.</summary>
public static class AppUpdate
{
  public static Core.AppUpdate? Found { get; set; }

  public static void WeeklyCheck(MainWindow window)
  {
    if (Storage.Setting("app_weekly") != "true") return;
    if (DateTime.TryParse(Storage.Setting("app_checked"), out var last) && DateTime.UtcNow - last < TimeSpan.FromDays(7)) return;
    DispatcherTimer.RunOnce(async () =>
    {
      if (await Check() == "" && window.Item == null) window.Home();  // shown on the first screen
    }, TimeSpan.FromSeconds(3));
  }

  /// <summary>The answer as a string key; "" when there is a new version (<see cref="Found"/>).</summary>
  public static async Task<string> Check()
  {
    try
    {
      Found = await Task.Run(() => new AppUpdates("windows", "x64", Models.AppVersion).Check());
    }
    catch (Exception)
    {
      return "app_no_network";
    }
    Storage.SaveSetting("app_checked", DateTime.UtcNow.ToString("o"));
    return Found == null ? "app_current" : "";
  }

  /// <summary>The new version, on the first screen and in Settings, until the user takes it or says later.</summary>
  public static Control? Offer(MainWindow window)
  {
    if (Found is not { } u) return null;
    var get = Ui.Button("app_get", accent: true);
    var later = Ui.Button("app_later");
    get.Click += (_, _) => Storage.Open(u.Url);
    later.Click += (_, _) =>
    {
      Found = null;
      window.Build();
    };
    var body = Ui.Column(10, new TextBlock { Text = S.T("app_offer", u.Version, (int)Math.Round(u.Size / 1e6)), FontWeight = FontWeight.SemiBold, TextWrapping = TextWrapping.Wrap });
    if (u.News.TryGetValue(S.Fa ? "fa" : "en", out var news)) body.Children.Add(Ui.Para(news));
    body.Children.Add(Ui.Note(S.T("app_offer_note")));
    body.Children.Add(Ui.Row(get, later));
    return Ui.Card(body);
  }
}

/// <summary>Settings, help, credits and licences on one page.</summary>
public sealed class SettingsView : UserControl
{
  public const string Manual = "https://github.com/saeid-h/ketab-ocr-apps/blob/main/docs/manuals/windows/";
  private readonly MainWindow _window;

  public SettingsView(MainWindow window)
  {
    _window = window;
    var keep = Toggle("keep_documents", Documents.Keep, on => Documents.Keep = on);
    var body = Ui.Column(14,
      Ui.Card(Ui.Column(12,
        Choice("language_title", [("en", "English"), ("fa", "فارسی")], S.Fa ? "fa" : "en", v =>
        {
          S.Fa = v == "fa";
          Storage.SaveFarsi(S.Fa);
          window.Build();
        }),
        Choice("theme", [("system", S.T("theme_system")), ("light", S.T("theme_light")), ("dark", S.T("theme_dark"))], Storage.Setting("theme") ?? "system", v =>
        {
          Storage.SaveSetting("theme", v);
          Palette.Apply(v);
        }))),
      Section("app_updates", Updates()));
    if (AppUpdate.Offer(window) is { } offer) body.Children.Add(offer);
    body.Children.AddRange(
    [
      Section("models_title", Models.Section(this)),
      Section("book_models", new BookModelsRows()),
      Ui.Card(Ui.Column(6, keep, Ui.Note(S.T("keep_documents_text")))),
      Fold("help", Help()),
      Fold("about", About()),
      Section("about_privacy_title", Ui.Para(S.T("about_privacy"))),
    ]);
    Content = Ui.Scrolled(body);
  }

  private static Border Section(string title, Control content) => Ui.Card(Ui.Column(10, Ui.Title(S.T(title)), content));

  private static Expander Fold(string title, Control content) => new()
  {
    Header = Ui.Title(S.T(title)), Content = content, HorizontalAlignment = HorizontalAlignment.Stretch, CornerRadius = new CornerRadius(9),
  };

  private static CheckBox Toggle(string key, bool on, Action<bool> set)
  {
    var box = new CheckBox { Content = S.T(key), IsChecked = on };
    box.IsCheckedChanged += (_, _) => set(box.IsChecked == true);
    return box;
  }

  private static DockPanel Choice(string title, (string Value, string Label)[] options, string now, Action<string> set)
  {
    var row = Ui.Row();
    foreach (var (value, label) in options)
    {
      var radio = new RadioButton { Content = label, GroupName = title, IsChecked = value == now };
      radio.IsCheckedChanged += (_, _) =>
      {
        if (radio.IsChecked == true) set(value);
      };
      row.Children.Add(radio);
    }
    DockPanel.SetDock(row, Dock.Right);
    return new DockPanel { Children = { row, new TextBlock { Text = S.T(title), VerticalAlignment = VerticalAlignment.Center } } };
  }

  private Control Updates()
  {
    var status = Ui.Para("");
    status.IsVisible = false;
    var check = Ui.Button("app_check");
    check.Click += async (_, _) =>
    {
      check.IsEnabled = false;
      status.IsVisible = true;
      status.Text = S.T("app_checking");
      var answer = await AppUpdate.Check();
      check.IsEnabled = true;
      if (answer == "") _window.Build();
      else status.Text = S.T(answer);
    };
    return Ui.Column(8, Ui.Para(S.T("app_version", Models.AppVersion)), check, status,
      Toggle("app_weekly", Storage.Setting("app_weekly") == "true", on => Storage.SaveSetting("app_weekly", on ? "true" : "false")),
      Ui.Note(S.T("app_privacy")));
  }

  private Control Help()
  {
    TextBlock Head(string key) => new() { Text = S.T(key), FontWeight = FontWeight.SemiBold, Margin = new Thickness(0, 6, 0, 0) };
    var body = Ui.Column(8);
    foreach (var k in new[] { "help_1", "help_2", "help_3", "help_4", "help_5" }) body.Children.Add(Ui.Para(S.T(k)));
    body.Children.Add(Head("help_tips_title"));
    foreach (var k in new[] { "help_tip_1", "help_tip_2", "help_tip_3" }) body.Children.Add(Ui.Para(S.T(k)));
    body.Children.Add(Head("help_limits_title"));
    body.Children.Add(Ui.Para(S.T("help_limits")));
    var manual = Ui.Button("full_manual");
    manual.Click += (_, _) => Storage.Open(Manual + (S.Fa ? "fa.md" : "en.md"));
    body.Children.Add(manual);
    body.Children.Add(Head("crash_title"));
    var report = CrashLog.Read();
    body.Children.Add(Ui.Para(S.T(report == null ? "crash_none" : "crash_some")));
    if (report == null) return body;
    var copy = Ui.Button("crash_copy");
    var folder = Ui.Button("crash_folder");
    copy.Click += async (_, _) =>
    {
      if (TopLevel.GetTopLevel(this)?.Clipboard is not { } clipboard) return;
      await clipboard.SetTextAsync(report);
      copy.Content = S.T("copied");
    };
    folder.Click += (_, _) => Storage.Open(Storage.Data);
    body.Children.Add(Ui.Row(copy, folder));
    return body;
  }

  private static Control About()
  {
    var set = Models.Updates.Active;
    return Ui.Column(8,
      new TextBlock { Text = S.T("about_credit_title"), FontWeight = FontWeight.SemiBold }, Ui.Para(S.T("about_credit")),
      Ui.Note(S.T("about_links")), Ui.Para(S.T("about_app")),
      Ui.Note(S.T("about_versions", Models.AppVersion, set.Reader, ModelPack.Instance.UpstreamTag, $"{set.Tag} {set.Revision[..10]}")),
      new TextBlock { Text = S.T("about_licenses_title"), FontWeight = FontWeight.SemiBold }, Ui.Note(S.T("about_licenses")));
  }
}
