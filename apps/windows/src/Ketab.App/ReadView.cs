using System.Diagnostics;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Input.Platform;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform.Storage;
using Avalonia.Threading;
using Ketab.Core;
using PdfDocument = Ketab.Core.Book.PdfDocument;
using OpenCvSharp;
using Rect = Avalonia.Rect;

namespace Ketab.App;

/// <summary>The Read tab: open an image or a PDF page, select lines (or not), read; the text can be corrected, copied
/// and saved.</summary>
public sealed class ReadView : Grid
{
  private static readonly Lazy<KetabOcr> Reader = new(() =>
    new KetabOcr(Storage.Bundled("models/v10.onnx"), Storage.Bundled("book/lines.onnx")));
  private static readonly SemaphoreSlim ReaderLock = new(1, 1);

  private readonly PageView _page = new();
  private readonly TextBlock _empty = Ui.Hint("empty_read");
  private readonly TextBox _text = new()
  {
    AcceptsReturn = true, TextWrapping = TextWrapping.Wrap, FlowDirection = FlowDirection.RightToLeft, FontSize = 17,
    PlaceholderText = S.T("text_hint"),
  };
  private readonly TextBlock _summary = new() { Opacity = 0.75 };
  private readonly TextBlock _warning = new() { Foreground = Brushes.Firebrick, TextWrapping = TextWrapping.Wrap, IsVisible = false };
  private readonly TextBlock _status = new() { Opacity = 0.75, VerticalAlignment = VerticalAlignment.Center };
  private readonly Button _readSelection = Ui.Button("read_selection", accent: true);
  private readonly Button _readPage = Ui.Button("read_page");
  private readonly NumericUpDown _pageNumber = new() { Minimum = 1, Increment = 1, FormatString = "0", Width = 130 };
  private readonly TextBlock _pageCount = new() { VerticalAlignment = VerticalAlignment.Center };
  private readonly StackPanel _pdfBar;

  private Mat? _gray;  // the page being read
  private PdfDocument? _pdf;
  private string _name = "text";
  private bool _busy;

  public ReadView()
  {
    var open = Ui.Button("open_image");
    var openPdf = Ui.Button("open_pdf");
    var paste = Ui.Button("paste");
    open.Click += async (_, _) => await Pick(pdf: false);
    openPdf.Click += async (_, _) => await Pick(pdf: true);
    paste.Click += async (_, _) => await Paste();
    _readSelection.Click += async (_, _) => await Read(_page.Selection);
    _readPage.Click += async (_, _) => await Read(null);
    _pdfBar = Ui.Row(new TextBlock { Text = S.T("page"), VerticalAlignment = VerticalAlignment.Center }, _pageNumber, _pageCount);
    _pdfBar.IsVisible = false;
    _pageNumber.ValueChanged += (_, e) =>
    {
      if (_pdf != null && e.NewValue is { } v) ShowPdfPage((int)v - 1);
    };

    var toolbar = new WrapPanel { Margin = new Thickness(12, 10) };
    foreach (var c in new Control[] { open, openPdf, paste, _pdfBar, _readSelection, _readPage, _status })
    {
      c.Margin = new Thickness(0, 0, 8, 4);
      toolbar.Children.Add(c);
    }

    var copy = Ui.Button("copy");
    var save = Ui.Button("save");
    copy.Click += async (_, _) => await Copy(_text.Text ?? "", "copied");
    save.Click += async (_, _) => await Save();

    var pageArea = new Border
    {
      Background = new SolidColorBrush(Color.Parse("#14000000")), CornerRadius = new CornerRadius(8), Margin = new Thickness(12, 0, 6, 12),
      Child = new Panel { Children = { _page, _empty } },
    };
    var textArea = new DockPanel { Margin = new Thickness(6, 0, 12, 12) };
    var actions = Ui.Row(copy, save);
    DockPanel.SetDock(actions, Dock.Bottom);
    DockPanel.SetDock(_summary, Dock.Top);
    DockPanel.SetDock(_warning, Dock.Top);
    actions.Margin = new Thickness(0, 8, 0, 0);
    textArea.Children.Add(actions);
    textArea.Children.Add(_summary);
    textArea.Children.Add(_warning);
    textArea.Children.Add(_text);

    RowDefinitions = new RowDefinitions("Auto,*");
    ColumnDefinitions = new ColumnDefinitions("3*,2*");
    SetColumnSpan(toolbar, 2);
    Children.Add(toolbar);
    SetRow(pageArea, 1);
    SetRow(textArea, 1);
    SetColumn(textArea, 1);
    Children.Add(pageArea);
    Children.Add(textArea);

    _page.LineClicked += async line => await Copy(line.Text, "line_copied");
    _page.SelectionChanged += Update;
    DragDrop.SetAllowDrop(this, true);
    AddHandler(DragDrop.DropEvent, async (_, e) =>
    {
      if (e.DataTransfer.TryGetFile() is { } file && file.TryGetLocalPath() is { } path) await Open(path);
    });
    KeyDown += async (_, e) =>
    {
      if (e.Key == Key.V && e.KeyModifiers.HasFlag(KeyModifiers.Control) && !_text.IsFocused)
      {
        e.Handled = true;
        await Paste();
      }
    };
    Update();
  }

  private void Update()
  {
    _empty.IsVisible = _page.Bitmap == null;
    _readSelection.IsEnabled = !_busy && _gray != null && _page.Selection is { Width: > 4, Height: > 4 };
    _readPage.IsEnabled = !_busy && _gray != null;
    if (!_busy && _gray != null && string.IsNullOrEmpty(_status.Text)) _status.Text = S.T("select_hint");
  }

  private async Task Pick(bool pdf)
  {
    var files = await TopLevel.GetTopLevel(this)!.StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions
    {
      AllowMultiple = false,
      FileTypeFilter = pdf
        ? [new FilePickerFileType("PDF") { Patterns = ["*.pdf"] }]
        : [new FilePickerFileType("Images") { Patterns = ["*.png", "*.jpg", "*.jpeg", "*.bmp", "*.tif", "*.tiff", "*.webp"] }],
    });
    if (files.Count > 0 && files[0].TryGetLocalPath() is { } path) await Open(path);
  }

  public async Task Open(string path)
  {
    _name = Path.GetFileNameWithoutExtension(path);
    if (path.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase))
    {
      try
      {
        var pdf = await Task.Run(() => new PdfDocument(path));
        _pdf?.Dispose();
        _pdf = pdf;
        _pageNumber.Maximum = pdf.PageCount;
        _pageCount.Text = S.T("of", pdf.PageCount);
        _pdfBar.IsVisible = true;
        if (_pageNumber.Value == 1) ShowPdfPage(0);
        else _pageNumber.Value = 1;
      }
      catch (Exception)
      {
        Status("error_pdf");
      }
      return;
    }
    try
    {
      var bytes = await File.ReadAllBytesAsync(path);
      ShowImage(bytes);
    }
    catch (Exception)
    {
      Status("error_open");
    }
  }

  private async Task Paste()
  {
    var clipboard = TopLevel.GetTopLevel(this)?.Clipboard;
    if (clipboard == null) return;
    if (await clipboard.TryGetFileAsync() is { } file && file.TryGetLocalPath() is { } path)
    {
      await Open(path);
      return;
    }
    if (await clipboard.TryGetBitmapAsync() is not { } bitmap) return;
    using var png = new MemoryStream();
    bitmap.Save(png);
    _name = "screenshot";
    ShowImage(png.ToArray());
  }

  private void ShowImage(byte[] bytes)
  {
    using var color = Cv2.ImDecode(bytes, ImreadModes.Color);
    if (color.Empty())
    {
      Status("error_open");
      return;
    }
    _pdf?.Dispose();
    _pdf = null;
    _pdfBar.IsVisible = false;
    Show(color, Images.ReadGray(bytes));
  }

  private void ShowPdfPage(int index)
  {
    if (_pdf == null) return;
    var pdf = _pdf;
    Task.Run(() => pdf.Render(index)).ContinueWith(t =>
    {
      if (t.IsFaulted || pdf != _pdf)
      {
        if (t.IsFaulted) Status("error_pdf");
        return;
      }
      using var image = t.Result.Image;
      Show(image, Images.ToGray(image));
    }, TaskScheduler.FromCurrentSynchronizationContext());
  }

  private void Show(Mat color, Mat gray)
  {
    _gray?.Dispose();
    _gray = gray;
    Cv2.ImEncode(".png", color, out var png);
    _page.Bitmap = new Bitmap(new MemoryStream(png));
    _text.Text = "";
    _summary.Text = "";
    _warning.IsVisible = false;
    _status.Text = S.T("select_hint");
    Update();
  }

  private async Task Read(Rect? area)
  {
    if (_gray == null || _busy) return;
    _busy = true;
    if (area == null) _page.ClearSelection();
    _status.Text = Reader.IsValueCreated ? S.T("reading") : S.T("loading_model");
    Update();
    CrashLog.Note(Reader.IsValueCreated ? "reading an image" : "loading the reader model, then reading an image");
    var gray = _gray;
    var timer = Stopwatch.StartNew();
    try
    {
      var lines = await Task.Run(async () =>
      {
        await ReaderLock.WaitAsync();
        try
        {
          var ocr = Reader.Value;
          Dispatcher.UIThread.Post(() => _status.Text = S.T("reading"));
          if (area is not { } a) return ocr.ReadPage(gray).Select(l => Box(l, 0, 0)).ToList();
          var x = (int)Math.Floor(a.X);
          var y = (int)Math.Floor(a.Y);
          var rect = new OpenCvSharp.Rect(x, y, Math.Min(gray.Cols - x, (int)Math.Ceiling(a.Width)), Math.Min(gray.Rows - y, (int)Math.Ceiling(a.Height)));
          using var crop = new Mat(gray, rect);
          return ocr.ReadLines(crop).Select(l => Box(l, x, y)).ToList();
        }
        finally
        {
          ReaderLock.Release();
        }
      });
      if (gray != _gray) return;  // another image was opened meanwhile
      _page.Lines = lines;
      _text.Text = string.Join("\n", lines.Select(l => l.Text));
      var confidence = lines.Count == 0 ? 0 : (int)Math.Round(100 * lines.Average(l => l.Confidence));
      _summary.Text = S.T("text_summary", lines.Count, confidence, timer.Elapsed.TotalSeconds);
      _warning.Text = S.T(lines.Count == 0 ? "nothing_found" : "low_confidence");
      _warning.IsVisible = lines.Count == 0 || lines.Any(l => l.Confidence < PageView.LowConfidence);
      _status.Text = "";
    }
    catch (Exception e)
    {
      _status.Text = e.Message;
      CrashLog.Record("Reading failed", e.ToString());
    }
    finally
    {
      CrashLog.Note("idle");
      _busy = false;
      Update();
    }
  }

  private static LineBox Box(ReadLine l, int dx, int dy) =>
    new(l.Recognition.Text, l.Recognition.Confidence, new Rect(l.Left + dx, l.Top + dy, l.Right - l.Left, l.Bottom - l.Top));

  private async Task Copy(string text, string done)
  {
    if (text.Length == 0 || TopLevel.GetTopLevel(this)?.Clipboard is not { } clipboard) return;
    await clipboard.SetTextAsync(text);
    Status(done);
  }

  private async Task Save()
  {
    var file = await TopLevel.GetTopLevel(this)!.StorageProvider.SaveFilePickerAsync(new FilePickerSaveOptions
    {
      SuggestedFileName = _name + ".txt", DefaultExtension = "txt",
      FileTypeChoices = [new FilePickerFileType("Text") { Patterns = ["*.txt"] }],
    });
    if (file == null) return;
    try
    {
      await using var stream = await file.OpenWriteAsync();
      await using var writer = new StreamWriter(stream);
      await writer.WriteAsync(_text.Text ?? "");
      Status("saved");
    }
    catch (Exception)
    {
      Status("save_failed");
    }
  }

  private void Status(string key) => _status.Text = S.T(key);
}

/// <summary>Small helpers for building the interface in code.</summary>
public static class Ui
{
  public static Button Button(string key, bool accent = false)
  {
    var b = new Button { Content = S.T(key), Padding = new Thickness(14, 6) };
    if (accent) b.Classes.Add("accent");
    return b;
  }

  public static TextBlock Hint(string key) => new()
  {
    Text = S.T(key), Opacity = 0.6, TextWrapping = TextWrapping.Wrap, TextAlignment = TextAlignment.Center,
    HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(24), MaxWidth = 420,
  };

  public static StackPanel Row(params Control[] children)
  {
    var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
    row.Children.AddRange(children);
    return row;
  }

  public static TextBlock Title(string key) => new() { Text = S.T(key), FontSize = 18, FontWeight = FontWeight.Bold, Margin = new Thickness(0, 12, 0, 4) };

  public static TextBlock Para(string text) => new() { Text = text, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 2) };
}
