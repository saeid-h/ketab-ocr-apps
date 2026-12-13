using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using Ketab.Core.Book;

namespace Ketab.App;

/// <summary>The Books tab: the book models, a new conversion, and the conversions so far.</summary>
public sealed class BooksView : ScrollViewer
{
  protected override Type StyleKeyOverride => typeof(ScrollViewer);  // the theme's template, so it scrolls

  private static readonly (BookFormat Format, string Key)[] FormatNames =
  [
    (BookFormat.Pdf, "book_format_pdf"), (BookFormat.Docx, "book_format_docx"), (BookFormat.Epub, "book_format_epub"),
    (BookFormat.Markdown, "book_format_markdown"), (BookFormat.Text, "book_format_text"),
  ];

  private readonly StackPanel _models = new() { Spacing = 6 };
  private readonly StackPanel _setup = new() { Spacing = 8, IsVisible = false };
  private readonly StackPanel _list = new() { Spacing = 8 };
  private readonly Button _choose = Ui.Button("book_choose", accent: true);
  private readonly TextBlock _chooseHint = new() { Opacity = 0.75 };

  public BooksView()
  {
    var body = new StackPanel { Margin = new Thickness(20, 12), MaxWidth = 760, HorizontalAlignment = HorizontalAlignment.Stretch };
    body.Children.Add(Ui.Title("book_title"));
    body.Children.Add(Ui.Para(S.T("book_intro")));
    body.Children.Add(Card(_models));
    _choose.Click += async (_, _) => await Choose();
    body.Children.Add(Ui.Row(_choose, _chooseHint));
    body.Children.Add(_setup);
    body.Children.Add(Ui.Title("book_conversions"));
    body.Children.Add(_list);
    Content = body;
    ModelPack.Instance.Changed += OnPackChanged;
    Conversions.Instance.Changed += ShowList;
    DetachedFromVisualTree += (_, _) =>
    {
      ModelPack.Instance.Changed -= OnPackChanged;
      Conversions.Instance.Changed -= ShowList;
    };
    ShowModels();
    ShowList();
  }

  private void OnPackChanged() => Dispatcher.UIThread.Post(ShowModels);

  private static Border Card(Control child) => new()
  {
    Child = child, Padding = new Thickness(14), Margin = new Thickness(0, 10), CornerRadius = new CornerRadius(8),
    Background = new SolidColorBrush(Color.Parse("#1417777D")),
  };

  private static string Mb(long bytes) => S.Fa ? S.Digits((bytes / 1e6).ToString("0")) : (bytes / 1e6).ToString("0");

  private void ShowModels()
  {
    var pack = ModelPack.Instance;
    _models.Children.Clear();
    _models.Children.Add(new TextBlock { Text = S.T("book_models"), FontWeight = FontWeight.Bold });
    _choose.IsEnabled = pack.State == ModelPack.Status.Ready;
    _chooseHint.Text = pack.State == ModelPack.Status.Ready ? "" : S.T("book_need_models");
    switch (pack.State)
    {
      case ModelPack.Status.Ready:
        var delete = Ui.Button("book_models_delete");
        delete.Click += (_, _) =>
        {
          Conversions.Instance.Unload();
          pack.Delete();
        };
        _models.Children.Add(Ui.Para(S.T("book_models_ready", Mb(pack.Size))));
        _models.Children.Add(delete);
        break;
      case ModelPack.Status.Downloading:
        var cancel = Ui.Button("cancel");
        cancel.Click += (_, _) => pack.Cancel();
        _models.Children.Add(new ProgressBar { Minimum = 0, Maximum = Math.Max(1, pack.Total), Value = pack.Done, Height = 6 });
        _models.Children.Add(Ui.Para(S.T("book_models_progress", Mb(pack.Done), Mb(pack.Total))));
        _models.Children.Add(cancel);
        break;
      default:
        if (pack.State == ModelPack.Status.Failed)
          _models.Children.Add(new TextBlock { Text = S.T(pack.Error), Foreground = Brushes.Firebrick, TextWrapping = TextWrapping.Wrap });
        var download = Ui.Button("book_models_download", accent: true);
        var fromFile = Ui.Button("book_models_from_file");
        download.Click += (_, _) => pack.Download();
        fromFile.Click += async (_, _) =>
        {
          var files = await TopLevel.GetTopLevel(this)!.StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
          {
            FileTypeFilter = [new FilePickerFileType("Zip") { Patterns = ["*.zip"] }],
          });
          if (files.Count > 0 && files[0].TryGetLocalPath() is { } path) pack.InstallFile(path);
        };
        _models.Children.Add(Ui.Para(S.T("book_models_missing", Mb(pack.Size))));
        _models.Children.Add(new TextBlock { Text = S.T("book_models_notice", Mb(pack.Size)), TextWrapping = TextWrapping.Wrap, Opacity = 0.7, FontSize = 12 });
        _models.Children.Add(Ui.Row(download, fromFile));
        break;
    }
  }

  private async Task Choose()
  {
    var files = await TopLevel.GetTopLevel(this)!.StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
    {
      FileTypeFilter = [new FilePickerFileType("PDF") { Patterns = ["*.pdf"] }],
    });
    if (files.Count == 0 || files[0].TryGetLocalPath() is not { } path) return;
    int count;
    try
    {
      using var pdf = new PdfDocument(path);
      count = pdf.PageCount;
    }
    catch (Exception)
    {
      _chooseHint.Text = S.T("error_pdf");
      return;
    }
    Setup(path, count);
  }

  /// <summary>Title, pages, formats for the chosen PDF.</summary>
  private void Setup(string path, int count)
  {
    var title = new TextBox { Text = Path.GetFileNameWithoutExtension(path) };
    var pages = new TextBox { PlaceholderText = S.T("book_all_pages", count) };
    var pagesError = new TextBlock { Foreground = Brushes.Firebrick, IsVisible = false };
    var checks = FormatNames.Select(f => new CheckBox
    {
      Content = S.T(f.Key), Tag = f.Format, IsChecked = f.Format is BookFormat.Pdf or BookFormat.Docx,
    }).ToList();
    var output = new TextBlock { Opacity = 0.75, TextWrapping = TextWrapping.Wrap };
    void ShowOutput() => output.Text = $"{S.T("book_output")}: {Folder(title.Text ?? "")}";
    title.TextChanged += (_, _) => ShowOutput();
    ShowOutput();
    var start = Ui.Button("book_start", accent: true);
    var cancel = Ui.Button("cancel");
    cancel.Click += (_, _) => _setup.IsVisible = false;
    start.Click += (_, _) =>
    {
      var spec = pages.Text?.Trim() ?? "";
      var range = spec.Length == 0 ? Enumerable.Range(1, count).ToList() : PdfDocument.ParseRange(spec);
      if (range == null || range.Any(p => p > count))
      {
        pagesError.Text = S.T("book_pages_bad", count);
        pagesError.IsVisible = true;
        return;
      }
      var formats = checks.Where(c => c.IsChecked == true).Select(c => (BookFormat)c.Tag!).ToList();
      if (formats.Count == 0) return;
      var name = string.IsNullOrWhiteSpace(title.Text) ? Path.GetFileNameWithoutExtension(path) : title.Text.Trim();
      Conversions.Instance.Add(new Conversion
      {
        Id = DateTime.Now.ToString("yyyyMMdd-HHmmss-fff"), Pdf = path, Title = name,
        Pages = range.Distinct().Select(p => p - 1).ToList(), Formats = formats, Output = Folder(name),
      });
      _setup.IsVisible = false;
    };
    var formatsPanel = new WrapPanel();
    foreach (var c in checks)
    {
      c.Margin = new Thickness(0, 0, 16, 0);
      formatsPanel.Children.Add(c);
    }
    _setup.Children.Clear();
    _setup.Children.Add(new TextBlock { Text = Path.GetFileName(path), FontWeight = FontWeight.Bold });
    _setup.Children.Add(new TextBlock { Text = S.T("book_name") });
    _setup.Children.Add(title);
    _setup.Children.Add(new TextBlock { Text = S.T("book_pages") });
    _setup.Children.Add(pages);
    _setup.Children.Add(pagesError);
    _setup.Children.Add(new TextBlock { Text = S.T("book_formats") });
    _setup.Children.Add(formatsPanel);
    _setup.Children.Add(output);
    _setup.Children.Add(Ui.Row(start, cancel));
    _setup.IsVisible = true;
  }

  /// <summary>Documents\Ketab OCR\&lt;title&gt;, numbered when that folder is taken.</summary>
  private static string Folder(string title)
  {
    var safe = string.Concat(title.Select(c => Path.GetInvalidFileNameChars().Contains(c) || c is ':' or '/' or '\\' ? '_' : c)).Trim();
    if (safe.Length == 0) safe = "book";
    var taken = Conversions.Instance.All.Select(c => c.Output).ToHashSet();
    var folder = Path.Combine(Storage.Output, safe);
    for (var n = 2; Directory.Exists(folder) || taken.Contains(folder); n++) folder = Path.Combine(Storage.Output, $"{safe} ({n})");
    return folder;
  }

  private void ShowList()
  {
    _list.Children.Clear();
    if (Conversions.Instance.All.Count == 0) _list.Children.Add(Ui.Para(S.T("book_none")));
    foreach (var c in Conversions.Instance.All) _list.Children.Add(Card(Row(c)));
  }

  private static Control Row(Conversion c)
  {
    var total = c.Pages.Count;
    var status = c.State switch
    {
      Conversion.Status.Running => S.T("book_running", Math.Min(total, c.Done + 1), total) +
        (c.SecondsPerPage > 0 ? " · " + S.T("book_minutes_left", Math.Max(1, (int)Math.Ceiling((total - c.Done) * c.SecondsPerPage / 60))) : ""),
      Conversion.Status.Writing => S.T("book_writing"),
      Conversion.Status.Waiting => S.T("book_waiting"),
      Conversion.Status.Failed => S.T("book_failed"),
      Conversion.Status.Done => S.T("book_done", total),
      _ => S.T("book_stopped", c.Done, total),
    };
    var panel = new StackPanel { Spacing = 6 };
    panel.Children.Add(new TextBlock { Text = c.Title, FontWeight = FontWeight.Bold });
    panel.Children.Add(new TextBlock { Text = status, Opacity = 0.8, TextWrapping = TextWrapping.Wrap });
    if (c.State != Conversion.Status.Done)
      panel.Children.Add(new ProgressBar { Minimum = 0, Maximum = Math.Max(1, total), Value = c.Done, Height = 6 });
    var buttons = new List<Control>();
    if (c.State is Conversion.Status.Running or Conversion.Status.Waiting)
    {
      var stop = Ui.Button("book_stop");
      stop.Click += (_, _) => Conversions.Instance.Stop(c);
      buttons.Add(stop);
    }
    if (c.State is Conversion.Status.Stopped or Conversion.Status.Failed && ModelPack.Instance.State == ModelPack.Status.Ready)
    {
      var resume = Ui.Button("book_resume", accent: true);
      resume.Click += (_, _) => Conversions.Instance.Start(c);
      buttons.Add(resume);
    }
    if (c.State == Conversion.Status.Done)
    {
      var open = Ui.Button("book_open_folder", accent: true);
      open.Click += (_, _) => Storage.Open(c.Output);
      buttons.Add(open);
    }
    if (c.State is not (Conversion.Status.Running or Conversion.Status.Writing))
    {
      var delete = Ui.Button("delete");
      delete.Click += (_, _) => Conversions.Instance.Delete(c);
      buttons.Add(delete);
    }
    panel.Children.Add(Ui.Row(buttons.ToArray()));
    return panel;
  }
}
