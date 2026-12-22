using Avalonia;
using Avalonia.Controls;
using Avalonia.Input.Platform;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using Ketab.Core.Book;
using Grid = Avalonia.Controls.Grid;

namespace Ketab.App;

/// <summary>An image's Read step: the whole page, or the part dragged over.</summary>
public sealed class DocumentReadView : DockPanel
{
  public DocumentReadView(MainWindow window, Document d)
  {
    var page = new PageView { Bitmap = d.Image, CanSelect = true };
    var status = Ui.Note(S.T("read_hint"));
    status.TextAlignment = TextAlignment.Center;
    var readPage = Ui.Button("read_page", accent: true);
    var readSelection = Ui.Button("read_selection");
    void Update()
    {
      readPage.IsEnabled = !d.Busy;
      readSelection.IsEnabled = !d.Busy && page.Selection is { Width: > 4, Height: > 4 };
    }
    async Task Read(Rect? area)
    {
      status.Text = S.T(Models.ReaderLoaded ? "reading" : "loading_model");
      try
      {
        var reading = d.Read(area);
        Update();
        await reading;
        if (d.Lines.Count == 0) status.Text = S.T("nothing_found");
        else if (window.Item == d && window.Step == Step.Read) window.Go(d.Left(0) > 0 ? Step.Check : Step.Export);
      }
      catch (Exception e)
      {
        status.Text = e.Message;
      }
      Update();
    }
    readPage.Click += async (_, _) => await Read(null);
    readSelection.Click += async (_, _) => await Read(page.Selection);
    page.SelectionChanged += Update;
    Update();
    var buttons = Ui.Row(readPage, readSelection);
    buttons.HorizontalAlignment = HorizontalAlignment.Center;
    var bar = Ui.Column(10, status, buttons);
    bar.Margin = new Thickness(14);
    SetDock(bar, Dock.Bottom);
    Children.Add(bar);
    Children.Add(page);
  }
}

/// <summary>An image's Export step: its text, corrected, to copy or save.</summary>
public sealed class DocumentExportView : Grid
{
  public DocumentExportView(Document d)
  {
    ColumnDefinitions = new ColumnDefinitions("*,460");
    var status = Ui.Note("");
    status.VerticalAlignment = VerticalAlignment.Center;
    var page = new PageView { Bitmap = d.Image, Lines = d.CheckLines(0) };
    page.LineClicked += async id =>
    {
      await Copy(d.Lines[id].Text);
      status.Text = S.T("line_copied");
    };
    var text = new TextBox { Text = d.Text, AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, FlowDirection = Ui.Direction(d.Text), FontSize = 17 };
    text.TextChanged += (_, _) =>
    {
      if (text.Text == d.Text) return;
      d.Text = text.Text ?? "";
      d.Save();
    };
    var copy = Ui.Button("copy", accent: true);
    var save = Ui.Button("save");
    void Exported(string key)
    {
      status.Text = S.T(key);
      d.Exported = true;
      d.Save();
    }
    copy.Click += async (_, _) =>
    {
      await Copy(d.Text);
      Exported("copied");
    };
    save.Click += async (_, _) =>
    {
      var file = await TopLevel.GetTopLevel(this)!.StorageProvider.SaveFilePickerAsync(new FilePickerSaveOptions
      {
        SuggestedFileName = d.Title + ".txt", DefaultExtension = "txt",
        FileTypeChoices = [new FilePickerFileType("Text") { Patterns = ["*.txt"] }],
      });
      if (file == null) return;
      try
      {
        await using var stream = await file.OpenWriteAsync();
        await using var writer = new StreamWriter(stream);
        await writer.WriteAsync(d.Text);
        Exported("saved");
      }
      catch (Exception)
      {
        status.Text = S.T("save_failed");
      }
    };
    var side = new DockPanel { Margin = new Thickness(20) };
    var bottom = Ui.Column(10, Ui.Row(copy, save, status), Ui.Note(d.Summary));
    bottom.Margin = new Thickness(0, 12, 0, 0);
    DockPanel.SetDock(bottom, Dock.Bottom);
    side.Children.Add(bottom);
    if (d.Left(0) > 0)
    {
      var warning = Ui.Warning(S.T("export_unchecked", d.Left(0)));
      warning.Margin = new Thickness(0, 0, 0, 10);
      DockPanel.SetDock(warning, Dock.Top);
      side.Children.Add(warning);
    }
    side.Children.Add(text);
    SetColumn(side, 1);
    Children.Add(page);
    Children.Add(side);
  }

  private async Task Copy(string text)
  {
    if (TopLevel.GetTopLevel(this)?.Clipboard is { } clipboard) await clipboard.SetTextAsync(text);
  }
}

/// <summary>A PDF just opened, before the user says what to read of it.</summary>
public sealed class PdfChoice(string path, PdfDocument pdf)
{
  public enum Scopes { Whole, Some, One }

  public string Path { get; } = path;
  public PdfDocument Pdf { get; } = pdf;
  public string Title { get; set; } = System.IO.Path.GetFileNameWithoutExtension(path);
  public Scopes Scope { get; set; }
  public string Pages { get; set; } = "";
  public int Page { get; set; } = 1;
  public string Name => string.IsNullOrWhiteSpace(Title) ? System.IO.Path.GetFileNameWithoutExtension(Path) : Title.Trim();

  /// <summary>The pages to read (0-based), or null when they are not written right.</summary>
  public List<int>? Chosen()
  {
    if (Scope == Scopes.Whole) return Enumerable.Range(0, Pdf.PageCount).ToList();
    var range = PdfDocument.ParseRange(Pages);
    return range == null || range.Count == 0 || range.Any(p => p < 1 || p > Pdf.PageCount) ? null : range.Distinct().Select(p => p - 1).ToList();
  }
}

public sealed class PdfChoiceView : Grid
{
  private readonly MainWindow _window;
  private readonly PdfChoice _choice;
  private readonly PageView _page = new();
  private readonly StackPanel _form = new() { Spacing = 14 };
  private byte[]? _png;
  private bool _wrong;

  public PdfChoiceView(MainWindow window, PdfChoice choice)
  {
    (_window, _choice) = (window, choice);
    ColumnDefinitions = new ColumnDefinitions("*,420");
    var side = Ui.Scrolled(_form);
    SetColumn(side, 1);
    Children.Add(_page);
    Children.Add(side);
    ModelPack.Instance.Changed += OnPack;
    DetachedFromVisualTree += (_, _) => ModelPack.Instance.Changed -= OnPack;
    Build();
    ShowPage();
  }

  private ModelPack.Status _state;

  private void OnPack() => Dispatcher.UIThread.Post(() =>
  {
    if (ModelPack.Instance.State != _state) Build();  // the progress shows itself
  });

  private void Build()
  {
    _state = ModelPack.Instance.State;
    var radios = Ui.Column(8);
    foreach (var (scope, label) in new[] { (PdfChoice.Scopes.Whole, S.T("pdf_whole", _choice.Pdf.PageCount)), (PdfChoice.Scopes.Some, S.T("pdf_some")), (PdfChoice.Scopes.One, S.T("pdf_one")) })
    {
      var radio = new RadioButton { Content = label, IsChecked = _choice.Scope == scope, GroupName = "scope" };
      radio.IsCheckedChanged += (_, _) =>
      {
        if (radio.IsChecked != true || _choice.Scope == scope) return;
        _choice.Scope = scope;
        _wrong = false;
        Build();
      };
      radios.Children.Add(radio);
      if (_choice.Scope != scope) continue;
      if (scope == PdfChoice.Scopes.Some)
      {
        var pages = new TextBox { Text = _choice.Pages, PlaceholderText = S.T("pdf_pages_hint"), Margin = new Thickness(28, 0, 0, 0) };
        pages.TextChanged += (_, _) => _choice.Pages = pages.Text ?? "";
        radios.Children.Add(pages);
        if (_wrong) radios.Children.Add(Ui.Warning(S.T("book_pages_bad", _choice.Pdf.PageCount)));
      }
      else if (scope == PdfChoice.Scopes.One && _choice.Pdf.PageCount > 1)
      {
        var number = new NumericUpDown { Minimum = 1, Maximum = _choice.Pdf.PageCount, Increment = 1, FormatString = "0", Width = 140, Value = _choice.Page };
        number.ValueChanged += (_, e) =>
        {
          if (e.NewValue is not { } v) return;
          _choice.Page = (int)v;
          ShowPage();
        };
        var row = Ui.Row(new TextBlock { Text = S.T("page"), VerticalAlignment = VerticalAlignment.Center }, number);
        row.Margin = new Thickness(28, 0, 0, 0);
        radios.Children.Add(row);
      }
    }
    _form.Children.Clear();
    _form.Children.Add(Ui.Title(S.T("pdf_title")));
    _form.Children.Add(Ui.Card(radios));
    if (_choice.Scope == PdfChoice.Scopes.One)
    {
      var open = Ui.Button("pdf_open_page", accent: true);
      open.Click += (_, _) => Start();
      _form.Children.Add(open);
      return;
    }
    var title = new TextBox { Text = _choice.Title };
    title.TextChanged += (_, _) => _choice.Title = title.Text ?? "";
    _form.Children.Add(Ui.Column(6, Ui.Note(S.T("book_name")), title));
    if (_state == ModelPack.Status.Ready)
    {
      var start = Ui.Button("pdf_start", accent: true);
      start.Click += (_, _) => Start();
      _form.Children.Add(start);
    }
    else
    {
      _form.Children.Add(Ui.Card(new BookModelsRows()));
    }
  }

  private void ShowPage()
  {
    var (pdf, index) = (_choice.Pdf, _choice.Page - 1);
    _png = null;
    Task.Run(() =>
    {
      using var image = pdf.Render(index).Image;
      OpenCvSharp.Cv2.ImEncode(".png", image, out var png);
      return png;
    }).ContinueWith(t =>
    {
      if (!t.IsCompletedSuccessfully || index != _choice.Page - 1) return;
      _png = t.Result;
      _page.Bitmap = new Avalonia.Media.Imaging.Bitmap(new MemoryStream(_png));
    }, TaskScheduler.FromCurrentSynchronizationContext());
  }

  private void Start()
  {
    if (_choice.Scope == PdfChoice.Scopes.One)
    {
      if (_png != null) _window.OpenImage(_png, $"{_choice.Name} · {S.T("page")} {S.T("number", _choice.Page)}");
      return;
    }
    if (_choice.Chosen() is not { } pages)
    {
      _wrong = true;
      Build();
      return;
    }
    try
    {
      var book = Conversion.New(_choice.Path, _choice.Name, pages);
      Conversions.Instance.Add(book);
      _window.Open(book);
    }
    catch (IOException)
    {
      _window.Home("error_pdf");
    }
  }
}

/// <summary>The book models: asked for once, at the first book; then in Settings.</summary>
public sealed class BookModelsRows : StackPanel
{
  public BookModelsRows()
  {
    Spacing = 10;
    void Changed() => Dispatcher.UIThread.Post(Build);
    ModelPack.Instance.Changed += Changed;
    DetachedFromVisualTree += (_, _) => ModelPack.Instance.Changed -= Changed;
    Build();
  }

  private static string Mb(long bytes) => S.T("number", (int)Math.Round(bytes / 1e6));

  private void Build()
  {
    var pack = ModelPack.Instance;
    Children.Clear();
    switch (pack.State)
    {
      case ModelPack.Status.Ready:
        var delete = Ui.Button("book_models_delete");
        delete.IsEnabled = !Conversions.Instance.IsBusy;
        delete.Click += (_, _) =>
        {
          Conversions.Instance.Unload();
          pack.Delete();
        };
        Children.Add(Ui.Para(S.T("book_models_ready", Mb(pack.Size))));
        Children.Add(delete);
        break;
      case ModelPack.Status.Downloading:
        var cancel = Ui.Button("cancel");
        cancel.Click += (_, _) => pack.Cancel();
        Children.Add(new ProgressBar { Minimum = 0, Maximum = Math.Max(1, pack.Total), Value = pack.Done, Height = 6 });
        Children.Add(Ui.Para(S.T("book_models_progress", Mb(pack.Done), Mb(pack.Total))));
        Children.Add(cancel);
        break;
      default:
        if (pack.State == ModelPack.Status.Failed) Children.Add(Ui.Warning(S.T(pack.Error)));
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
        Children.Add(Ui.Para(S.T("book_models_missing", Mb(pack.Size))));
        Children.Add(Ui.Note(S.T("book_models_notice", Mb(pack.Size))));
        Children.Add(Ui.Row(download, fromFile));
        break;
    }
  }
}

/// <summary>A page of a book as a numbered tile.</summary>
public sealed class PageTile : Border
{
  public enum States { Waiting, Reading, Read, Check }

  public PageTile(int number, States state, bool current = false)
  {
    MinWidth = 46;
    Height = 34;
    Padding = new Thickness(6, 0);
    CornerRadius = new CornerRadius(6);
    var strong = current || state == States.Reading;
    BorderThickness = new Thickness(strong ? 2 : 1);
    var text = new TextBlock { Text = S.T("number", number), HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
    if (state == States.Check)
    {
      Background = Palette.CheckFill;
      text.Foreground = Palette.PaperText;
    }
    else
    {
      this.Paint(BackgroundProperty, state == States.Waiting ? "Card" : "Soft");
      text.Paint(TextBlock.ForegroundProperty, state == States.Waiting ? "Muted" : "Accent");
    }
    if (state == States.Check && !strong) BorderBrush = Palette.CheckInk;
    else this.Paint(BorderBrushProperty, strong ? "Accent" : "Line");
    Child = text;
  }
}

/// <summary>A book's Read step: its pages as they are read.</summary>
public sealed class BookReadView : UserControl
{
  private readonly MainWindow _window;
  private readonly Conversion _book;
  private readonly StackPanel _body = new() { Spacing = 14 };

  public BookReadView(MainWindow window, Conversion book)
  {
    (_window, _book) = (window, book);
    Content = Ui.Scrolled(_body);
    void OnPack() => Dispatcher.UIThread.Post(Refresh);
    Conversions.Instance.Changed += Refresh;
    ModelPack.Instance.Changed += OnPack;
    DetachedFromVisualTree += (_, _) =>
    {
      Conversions.Instance.Changed -= Refresh;
      ModelPack.Instance.Changed -= OnPack;
    };
    Refresh();
  }

  public static string Status(Conversion b)
  {
    var total = b.Pages.Count;
    return b.State switch
    {
      Conversion.Status.Running => S.T("book_reading", Math.Min(total, b.Done + 1), total) +
        (b.SecondsPerPage > 0 ? " · " + S.T("book_minutes_left", Math.Max(1, (int)Math.Ceiling((total - b.Done) * b.SecondsPerPage / 60))) : ""),
      Conversion.Status.Waiting => S.T("book_waiting"),
      Conversion.Status.Failed => S.T("book_failed"),
      Conversion.Status.Read => S.T("book_all_read", total),
      _ => S.T("book_stopped", b.Done, total),
    };
  }

  private void Refresh()
  {
    var b = _book;
    var left = ((ICheckable)b).LeftInAll;
    var read = b.State == Conversion.Status.Read;
    var ready = ModelPack.Instance.State == ModelPack.Status.Ready;
    var stopped = b.State is Conversion.Status.Stopped or Conversion.Status.Failed;
    var buttons = Ui.Row();
    void Add(string text, bool accent, Action click)
    {
      var button = Ui.ButtonOf(text, accent);
      button.Click += (_, _) => click();
      buttons.Children.Add(button);
    }
    if (read) Add(left > 0 ? S.ToCheck(left) : S.T("to_export"), true, () => _window.Go(left > 0 ? Step.Check : Step.Export));
    else if (left > 0) Add($"{S.T("book_check_now")} ({S.T("number", left)})", true, () => _window.Go(Step.Check));
    if (b.State is Conversion.Status.Running or Conversion.Status.Waiting) Add(S.T("book_stop"), false, () => Conversions.Instance.Stop(b));
    if (stopped && ready) Add(S.T("book_resume"), false, () => Conversions.Instance.Start(b));
    var card = Ui.Column(10, Ui.Title(Status(b)));
    if (!read) card.Children.Add(new ProgressBar { Minimum = 0, Maximum = Math.Max(1, b.Pages.Count), Value = b.Done, Height = 6 });
    card.Children.Add(buttons);
    _body.Children.Clear();
    _body.Children.Add(Ui.Card(card));
    if (stopped && !ready) _body.Children.Add(Ui.Card(new BookModelsRows()));
    if (left > 0 && !read) _body.Children.Add(Ui.Note(S.T("book_legend")));
    var reading = b.State == Conversion.Status.Running ? b.Pages.Where(p => !b.IsRead(p)).Cast<int?>().FirstOrDefault() : null;
    var tiles = new WrapPanel { ItemSpacing = 8, LineSpacing = 8 };
    foreach (var p in b.Pages)
    {
      tiles.Children.Add(new PageTile(p + 1, b.Left(p) > 0 ? PageTile.States.Check : b.IsRead(p) ? PageTile.States.Read
        : p == reading ? PageTile.States.Reading : PageTile.States.Waiting));
    }
    _body.Children.Add(tiles);
  }
}

/// <summary>A book's Export step: which files; made again whenever the user likes.</summary>
public sealed class BookExportView : UserControl
{
  private static readonly BookFormat[] Formats = [BookFormat.Docx, BookFormat.Epub, BookFormat.Pdf, BookFormat.Markdown, BookFormat.Text];

  private readonly Conversion _book;
  private readonly StackPanel _body = new() { Spacing = 14 };
  private readonly HashSet<BookFormat> _chosen = [BookFormat.Docx, BookFormat.Epub, BookFormat.Pdf];

  public BookExportView(Conversion book)
  {
    _book = book;
    Content = Ui.Scrolled(_body);
    Conversions.Instance.Changed += Refresh;
    DetachedFromVisualTree += (_, _) => Conversions.Instance.Changed -= Refresh;
    Refresh();
  }

  public static string FormatName(BookFormat f) => S.T("book_format_" + f.ToString().ToLowerInvariant());

  private void Refresh()
  {
    var read = _book.State == Conversion.Status.Read;
    var left = ((ICheckable)_book).LeftInAll;
    var make = Ui.ButtonOf("", accent: true);
    void Label()
    {
      make.Content = _chosen.Count == 1 ? S.T("export_make_one") : S.T("export_make", _chosen.Count);
      make.IsEnabled = read && !_book.Writing && _chosen.Count > 0;
    }
    Label();
    make.Click += (_, _) => _ = _book.Write(_chosen.ToHashSet());
    var checks = Ui.Column(4);
    foreach (var f in Formats)
    {
      var check = new CheckBox { Content = FormatName(f), IsChecked = _chosen.Contains(f) };
      check.IsCheckedChanged += (_, _) =>
      {
        if (check.IsChecked == true) _chosen.Add(f);
        else _chosen.Remove(f);
        Label();
      };
      checks.Children.Add(check);
    }
    _body.Children.Clear();
    _body.Children.Add(Ui.Title(S.T("export_what")));
    if (left > 0) _body.Children.Add(Ui.Warning(S.T("export_unchecked", left)));
    _body.Children.Add(Ui.Card(checks));
    var writing = Ui.Note(_book.Writing ? S.T("book_writing") : "");
    writing.VerticalAlignment = VerticalAlignment.Center;
    _body.Children.Add(Ui.Row(make, writing));
    _body.Children.Add(Ui.Note(S.T(read ? "export_again" : "export_unread")));
    if (_book.WriteFailed) _body.Children.Add(Ui.Warning(S.T("export_failed")));
    if (_book.Written.Count == 0 || _book.Writing) return;
    var made = Ui.Column(6, new TextBlock { Text = S.T("export_done"), FontWeight = FontWeight.SemiBold });
    foreach (var file in _book.Files)
    {
      var link = Ui.Link(Path.GetFileName(file));
      link.Click += (_, _) => Storage.Open(file);
      made.Children.Add(link);
    }
    var folder = Ui.Button("book_open_folder");
    ToolTip.SetTip(folder, _book.Output);
    folder.Click += (_, _) => Storage.Open(_book.Output);
    made.Children.Add(folder);
    _body.Children.Add(Ui.Card(made));
  }
}
