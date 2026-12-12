using System.Reflection;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input.Platform;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform;

namespace Ketab.App;

/// <summary>The window: Read, Books, Help and about; the language switch rebuilds it in the other language.</summary>
public sealed class MainWindow : Window
{
  private int _tab;

  public MainWindow(string? open = null)
  {
    Width = 1200;
    Height = 800;
    MinWidth = 760;
    MinHeight = 520;
    Icon = new WindowIcon(AssetLoader.Open(new Uri("avares://KetabOCR/Assets/ketab.ico")));
    Build();
    Opened += (_, _) => Models.WeeklyCheck(this);
    if (open != null) Opened += async (_, _) => await ((ReadView)((TabItem)Tabs.Items[0]!).Content!).Open(open);
  }

  private TabControl Tabs => (TabControl)((DockPanel)Content!).Children[1];

  /// <summary>After a model update: the same tab, built again.</summary>
  public void Rebuild()
  {
    _tab = Tabs.SelectedIndex;
    Build();
  }

  private void Build()
  {
    Title = S.T("app_name");
    FlowDirection = S.Fa ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
    var language = new Button { Content = S.T("language"), VerticalAlignment = VerticalAlignment.Center };
    language.Click += (_, _) =>
    {
      _tab = Tabs.SelectedIndex;
      S.Fa = !S.Fa;
      Storage.SaveFarsi(S.Fa);
      Build();
    };
    var logo = new Image { Source = new Bitmap(AssetLoader.Open(new Uri("avares://KetabOCR/Assets/ketab.png"))), Width = 32, Height = 32 };
    var header = new DockPanel { Margin = new Thickness(14, 10, 14, 0) };
    DockPanel.SetDock(language, Dock.Right);
    header.Children.Add(language);
    header.Children.Add(Ui.Row(logo,
      new TextBlock { Text = S.T("app_name"), FontSize = 20, FontWeight = FontWeight.Bold, VerticalAlignment = VerticalAlignment.Center },
      new TextBlock { Text = S.T("tagline"), Opacity = 0.65, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 0) }));
    var tabs = new TabControl
    {
      Margin = new Thickness(4, 0),
      Items =
      {
        new TabItem { Header = S.T("tab_read"), Content = new ReadView() },
        new TabItem { Header = S.T("tab_books"), Content = new BooksView() },
        new TabItem { Header = S.T("tab_about"), Content = new AboutView() },
      },
      SelectedIndex = _tab,
    };
    var root = new DockPanel();
    DockPanel.SetDock(header, Dock.Top);
    root.Children.Add(header);
    root.Children.Add(tabs);
    Content = root;
  }
}

/// <summary>Help, credits to the model's creator, privacy, versions and licences.</summary>
public sealed class AboutView : ScrollViewer
{
  protected override Type StyleKeyOverride => typeof(ScrollViewer);  // the theme's template, so it scrolls

  public const string Manual = "https://github.com/saeid-h/ketab-ocr-apps/blob/main/docs/manuals/windows/";

  public AboutView()
  {
    var body = new StackPanel { Margin = new Thickness(20, 12), MaxWidth = 760, HorizontalAlignment = HorizontalAlignment.Stretch };
    void Add(Control c) => body.Children.Add(c);
    Add(Ui.Title("help_title"));
    foreach (var k in new[] { "help_1", "help_2", "help_3", "help_4" }) Add(Ui.Para(S.T(k)));
    Add(Ui.Title("help_tips_title"));
    foreach (var k in new[] { "help_tip_1", "help_tip_2", "help_tip_3" }) Add(Ui.Para(S.T(k)));
    Add(Ui.Title("help_limits_title"));
    Add(Ui.Para(S.T("help_limits")));
    var manual = Ui.Button("full_manual");
    manual.Margin = new Thickness(0, 8);
    manual.Click += (_, _) => Storage.Open(Manual + (S.Fa ? "fa.md" : "en.md"));
    Add(manual);
    Add(Ui.Title("crash_title"));
    var report = CrashLog.Read();
    Add(Ui.Para(S.T(report == null ? "crash_none" : "crash_some")));
    if (report != null)
    {
      var copy = Ui.Button("crash_copy");
      var folder = Ui.Button("crash_folder");
      copy.Click += async (_, _) =>
      {
        if (TopLevel.GetTopLevel(this)?.Clipboard is not { } clipboard) return;
        await clipboard.SetTextAsync(report);
        copy.Content = S.T("copied");
      };
      folder.Click += (_, _) => Storage.Open(Storage.Data);
      var buttons = Ui.Row(copy, folder);
      buttons.Margin = new Thickness(0, 6);
      Add(buttons);
    }
    Add(Ui.Title("models_title"));
    Add(Models.Section(this));
    Add(Ui.Title("about_credit_title"));
    Add(Ui.Para(S.T("about_credit")));
    Add(new SelectableTextBlock { Text = S.T("about_links"), TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 4) });
    Add(new SelectableTextBlock { Text = S.T("about_app"), TextWrapping = TextWrapping.Wrap });
    var version = Assembly.GetExecutingAssembly().GetName().Version!;
    Add(new TextBlock
    {
      Text = S.T("about_versions", $"{version.Major}.{version.Minor}.{version.Build}", Models.Updates.Active.Reader, ModelPack.Instance.UpstreamTag,
        $"{Models.Updates.Active.Tag} {Models.Updates.Active.Revision[..10]}"),
      Opacity = 0.7, Margin = new Thickness(0, 6), TextWrapping = TextWrapping.Wrap,
    });
    Add(Ui.Title("about_privacy_title"));
    Add(Ui.Para(S.T("about_privacy")));
    Add(Ui.Title("about_licenses_title"));
    Add(new SelectableTextBlock { Text = S.T("about_licenses"), TextWrapping = TextWrapping.Wrap });
    Content = body;
  }
}
