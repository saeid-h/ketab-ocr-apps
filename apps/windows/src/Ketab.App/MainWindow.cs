using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Input.Platform;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform;
using Avalonia.Platform.Storage;
using Avalonia.VisualTree;
using Ketab.Core.Book;
using Grid = Avalonia.Controls.Grid;

namespace Ketab.App;

/// <summary>The four steps, the same for a photo and a whole book.</summary>
public enum Step { Open, Read, Check, Export }

/// <summary>The window: what is open, and the frame around it (title, the four steps, settings).</summary>
public sealed class MainWindow : Window
{
  private readonly DockPanel _root = new();

  /// <summary>null: the first screen; else a <see cref="PdfChoice"/>, a <see cref="Document"/> or a <see cref="Conversion"/>.</summary>
  public object? Item { get; private set; }
  public Step Step { get; private set; }
  private bool _settings;
  private string _message = "";  // a string key, shown on the first screen
  private readonly StackPanel _steps = new() { Orientation = Orientation.Horizontal, Spacing = 6 };

  public MainWindow(string? open = null)
  {
    Width = 1200;
    Height = 800;
    MinWidth = 860;
    MinHeight = 560;
    Icon = new WindowIcon(AssetLoader.Open(new Uri("avares://KetabOCR/Assets/ketab.ico")));
    this.Paint(BackgroundProperty, "Background");
    this.Paint(ForegroundProperty, "Text");
    Content = _root;
    Build();
    Conversions.Instance.Changed += Steps;  // a book's pages come in: there may be lines to check now
    Closed += (_, _) => Conversions.Instance.Changed -= Steps;
    Opened += (_, _) =>
    {
      Models.WeeklyCheck(this);
      AppUpdate.WeeklyCheck(this);
    };
    if (open != null) Opened += async (_, _) => await OpenFile(open);
    DragDrop.SetAllowDrop(this, true);
    AddHandler(DragDrop.DropEvent, async (_, e) =>
    {
      if (e.DataTransfer.TryGetFile() is { } file && file.TryGetLocalPath() is { } path) await OpenFile(path);
    });
    KeyDown += async (_, e) =>
    {
      if (e.Key != Key.V || !e.KeyModifiers.HasFlag(KeyModifiers.Control) || FocusManager?.GetFocusedElement() is TextBox) return;
      e.Handled = true;
      await Paste();
    };
  }

  /// <summary>Builds the window again: another place, step, language or model.</summary>
  public void Build()
  {
    Title = S.T("app_name");
    FlowDirection = S.Fa ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
    _root.Children.Clear();
    var header = Header();
    DockPanel.SetDock(header, Dock.Top);
    _root.Children.Add(header);
    _root.Children.Add(_settings ? new SettingsView(this) : (Item, Step) switch
    {
      (PdfChoice c, _) => new PdfChoiceView(this, c),
      (ICheckable c, Step.Check) => new CheckView(c, () => Go(Step.Export)),
      (Document d, Step.Export) => new DocumentExportView(d),
      (Document d, _) => new DocumentReadView(this, d),
      (Conversion b, Step.Export) => new BookExportView(b),
      (Conversion b, _) => new BookReadView(this, b),
      _ => new HomeView(this, _message),
    });
  }

  private Control Header()
  {
    var home = Item == null && !_settings;
    var title = new TextBlock
    {
      Text = _settings ? S.T("settings") : Item switch { PdfChoice c => c.Name, Document d => d.Title, Conversion b => b.Title, _ => S.T("app_name") },
      FontSize = 17, FontWeight = FontWeight.SemiBold, VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis,
    };
    var start = new DockPanel();
    Control first;
    if (home)
    {
      first = new Image { Source = new Bitmap(AssetLoader.Open(new Uri("avares://KetabOCR/Assets/ketab.png"))), Width = 26, Height = 26, Margin = new Thickness(0, 0, 10, 0) };
    }
    else
    {
      var back = Ui.Link("‹ " + S.T("back"));
      back.Click += (_, _) => Home();
      back.Margin = new Thickness(0, 0, 10, 0);
      first = back;
    }
    DockPanel.SetDock(first, Dock.Left);
    start.Children.Add(first);
    start.Children.Add(title);
    var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,*"), Margin = new Thickness(16, 8) };
    grid.Children.Add(start);
    if (!_settings)
    {
      (_steps.Parent as Panel)?.Children.Remove(_steps);
      Grid.SetColumn(_steps, 1);
      grid.Children.Add(_steps);
      Steps();
      var gear = Ui.Link(S.T("settings"));
      gear.HorizontalAlignment = HorizontalAlignment.Right;
      gear.Click += (_, _) => Settings();
      Grid.SetColumn(gear, 2);
      grid.Children.Add(gear);
    }
    return new Border { Child = grid, BorderThickness = new Thickness(0, 0, 0, 1) }
      .Paint(Border.BackgroundProperty, "Card").Paint(Border.BorderBrushProperty, "Line");
  }

  private void Steps()
  {
    _steps.Children.Clear();
    foreach (var step in Enum.GetValues<Step>())
    {
      var here = step == Step;
      var past = step < Step;
      var open = Available(step);
      var number = new Border
      {
        Width = 22, Height = 22, CornerRadius = new CornerRadius(11), BorderThickness = new Thickness(1), VerticalAlignment = VerticalAlignment.Center,
        Child = new TextBlock { Text = S.T("number", (int)step + 1), FontSize = 12, FontWeight = FontWeight.Bold, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center }
          .Paint(TextBlock.ForegroundProperty, here ? "OnAccent" : past ? "Accent" : "Muted"),
      }.Paint(Border.BackgroundProperty, here ? "Accent" : past ? "Soft" : "Card").Paint(Border.BorderBrushProperty, here ? "Accent" : "Line");
      var label = new TextBlock { Text = S.T("step_" + step.ToString().ToLowerInvariant()), FontWeight = here ? FontWeight.SemiBold : FontWeight.Normal, VerticalAlignment = VerticalAlignment.Center }
        .Paint(TextBlock.ForegroundProperty, here ? "Text" : "Muted");
      var button = new Button { Content = Ui.Row(number, label), Background = Brushes.Transparent, BorderThickness = new Thickness(0), Padding = new Thickness(4), IsHitTestVisible = !here && open, Focusable = !here && open, Opacity = here || open ? 1 : 0.5 };
      button.Click += (_, _) => Go(step);
      _steps.Children.Add(button);
      if (step != Step.Export) _steps.Children.Add(new Border { Width = 30, Height = 1, VerticalAlignment = VerticalAlignment.Center }.Paint(Border.BackgroundProperty, "Line"));
    }
  }

  public bool Available(Step step) => step == Step.Open || Item switch
  {
    PdfChoice => step == Step.Read,
    Document d => step == Step.Read || d.Lines.Count > 0,
    Conversion b => step != Step.Check || b.CheckPages.Count > 0,
    _ => false,
  };

  public void Go(Step step)
  {
    if (step == Step.Open)
    {
      Home();
      return;
    }
    Step = step;
    Build();
  }

  public void Home(string message = "")
  {
    Show(null, Step.Open, message);
  }

  public void Settings()
  {
    _settings = true;
    Build();
  }

  private void Show(object? item, Step step, string message = "")
  {
    (Item, Step, _settings, _message) = (item, step, false, message);
    Build();
  }

  // opening

  public async Task Pick(bool pdf)
  {
    var files = await StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
    {
      AllowMultiple = false,
      FileTypeFilter = pdf
        ? [new FilePickerFileType("PDF") { Patterns = ["*.pdf"] }]
        : [new FilePickerFileType("Images") { Patterns = ["*.png", "*.jpg", "*.jpeg", "*.bmp", "*.tif", "*.tiff", "*.webp"] }],
    });
    if (files.Count > 0 && files[0].TryGetLocalPath() is { } path) await OpenFile(path);
  }

  public async Task Paste()
  {
    if (Clipboard is not { } clipboard) return;
    if (await clipboard.TryGetFileAsync() is { } file && file.TryGetLocalPath() is { } path)
    {
      await OpenFile(path);
      return;
    }
    if (await clipboard.TryGetBitmapAsync() is not { } bitmap) return;
    using var png = new MemoryStream();
    bitmap.Save(png, new PngBitmapEncoderOptions());
    OpenImage(png.ToArray(), S.T("screenshot"));
  }

  /// <summary>An image or a PDF file.</summary>
  public async Task OpenFile(string path)
  {
    var title = Path.GetFileNameWithoutExtension(path);
    if (path.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase))
    {
      try
      {
        Show(new PdfChoice(path, await Task.Run(() => new PdfDocument(path))), Step.Read);
      }
      catch (Exception)
      {
        Home("error_pdf");
      }
      return;
    }
    try
    {
      OpenImage(await File.ReadAllBytesAsync(path), title);
    }
    catch (IOException)
    {
      Home("error_open");
    }
  }

  public void OpenImage(byte[] bytes, string title)
  {
    if (Document.Create(bytes, title) is not { } d)
    {
      Home("error_open");
      return;
    }
    Documents.All.Insert(0, d);
    Open(d);
  }

  /// <summary>Where the user left it: to read, to check, or to export.</summary>
  public void Open(Document d)
  {
    if (!d.LoadImage()) Home("error_open");
    else Show(d, d.Lines.Count == 0 ? Step.Read : d.Left(0) > 0 && !d.Exported ? Step.Check : Step.Export);
  }

  public void Open(Conversion b) =>
    Show(b, b.State != Conversion.Status.Read ? Step.Read : ((ICheckable)b).LeftInAll > 0 && b.Written.Count == 0 ? Step.Check : Step.Export);
}

/// <summary>The first screen: open something, or go on with something.</summary>
public sealed class HomeView : UserControl
{
  private readonly MainWindow _window;
  private readonly StackPanel _lists = new() { Spacing = 10 };

  public HomeView(MainWindow window, string message)
  {
    _window = window;
    var image = Ui.Button("choose_image", accent: true);
    var pdf = Ui.Button("open_pdf", accent: true);
    var paste = Ui.Button("paste");
    image.Click += async (_, _) => await window.Pick(pdf: false);
    pdf.Click += async (_, _) => await window.Pick(pdf: true);
    paste.Click += async (_, _) => await window.Paste();
    var hint = Ui.Note(S.T("drop_hint"));
    hint.VerticalAlignment = VerticalAlignment.Center;
    var body = Ui.Column(14);
    if (AppUpdate.Offer(window) is { } offer) body.Children.Add(offer);
    body.Children.Add(Ui.Row(image, pdf, paste, hint));
    if (message != "") body.Children.Add(Ui.Warning(S.T(message)));
    body.Children.Add(_lists);
    Content = Ui.Scrolled(body);
    Conversions.Instance.Changed += Refresh;
    DetachedFromVisualTree += (_, _) => Conversions.Instance.Changed -= Refresh;
    Refresh();
  }

  private void Refresh()
  {
    _lists.Children.Clear();
    var rows = Documents.All.Select(d => (d.Id, Finished: d.Lines.Count > 0 && (d.Exported || d.Left(0) == 0), Row: Row(d)))
      .Concat(Conversions.Instance.All.Select(b => (b.Id, Finished: b.Written.Count > 0, Row: Row(b))))
      .OrderByDescending(r => r.Id, StringComparer.Ordinal).ToList();
    if (rows.Count == 0) _lists.Children.Add(Ui.Note(S.T("home_empty")));
    foreach (var finished in new[] { false, true })
    {
      var part = rows.Where(r => r.Finished == finished).Select(r => r.Row).ToArray();
      if (part.Length == 0) continue;
      var title = Ui.Title(S.T(finished ? "finished" : "unfinished"));
      title.Margin = new Thickness(0, 10, 0, 0);
      _lists.Children.Add(title);
      _lists.Children.AddRange(part);
    }
  }

  private Control Row(Document d)
  {
    var left = d.Exported ? 0 : d.Left(0);
    return Row(d.Title, d.Lines.Count == 0 ? S.T("not_read") : left > 0 ? S.ToCheck(left) : S.T("lines_read", d.Lines.Count), left > 0,
      d.Lines.Count > 0 && left == 0, () => _window.Open(d), () => Documents.Delete(d));
  }

  private Control Row(Conversion b)
  {
    var left = ((ICheckable)b).LeftInAll;
    var detail = b.Written.Count > 0
      ? string.Join(S.Fa ? "، " : ", ", b.Written.Select(BookExportView.FormatName))
      : BookReadView.Status(b) + (left > 0 ? " · " + S.ToCheck(left) : "");
    return Row(b.Title, detail, b.Written.Count == 0 && b.State == Conversion.Status.Read && left > 0, b.Written.Count > 0,
      () => _window.Open(b), () => Conversions.Instance.Delete(b));
  }

  private Control Row(string title, string detail, bool check, bool finished, Action open, Action delete)
  {
    var text = Ui.Column(2,
      new TextBlock { Text = title, FontWeight = FontWeight.Medium, TextTrimming = TextTrimming.CharacterEllipsis },
      new TextBlock { Text = detail, FontSize = 13, TextTrimming = TextTrimming.CharacterEllipsis }.Paint(TextBlock.ForegroundProperty, check ? "Check" : "Muted"));
    var go = Ui.Link(S.T(finished ? "open" : "go_on"));
    var remove = Ui.Link(S.T("delete"));
    remove.Paint(ForegroundProperty, "Muted");
    go.Click += (_, _) => open();
    remove.Click += (_, _) =>
    {
      delete();
      Refresh();
    };
    var grid = new Grid { ColumnDefinitions = new ColumnDefinitions("*,Auto,Auto"), Background = Brushes.Transparent, Cursor = new Cursor(StandardCursorType.Hand) };
    Grid.SetColumn(go, 1);
    Grid.SetColumn(remove, 2);
    grid.Children.AddRange([text, go, remove]);
    grid.Tapped += (_, e) =>
    {
      if (e.Source is Visual v && (v == remove || remove.IsVisualAncestorOf(v) || v == go || go.IsVisualAncestorOf(v))) return;
      open();
    };
    return Ui.Card(grid);
  }
}
