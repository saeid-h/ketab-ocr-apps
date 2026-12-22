using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Threading;

namespace Ketab.App;

/// <summary>The Check step, the same for an image and a book: one unsure line after another, its print above, the text
/// below, right or corrected. Any other line can be picked on the page.</summary>
public sealed class CheckView : Grid
{
  private readonly ICheckable _item;
  private readonly Action _toExport;
  private readonly PageView _page = new();
  private readonly StackPanel _strip = new() { Spacing = 8, Margin = new Thickness(10) };
  private readonly StackPanel _pane = new() { Spacing = 12, Margin = new Thickness(20) };
  private readonly TextBox _text = new() { FontSize = 18, TextWrapping = TextWrapping.Wrap, Padding = new Thickness(10) };
  private readonly Button _accept = Ui.Button("check_right", accent: true);

  private int? _index;  // the page
  private int? _line;  // the line looked at (its number on the page)
  private List<(int Id, LineBox Line)> _lines = [];
  private int _answered;

  public CheckView(ICheckable item, Action toExport)
  {
    (_item, _toExport) = (item, toExport);
    Focusable = true;
    ColumnDefinitions = new ColumnDefinitions("Auto,*,400");
    if (item.CheckPages.Count > 1 || item.Reading)
      Children.Add(new Border { Child = new ScrollViewer { Content = _strip } }.Paint(Border.BackgroundProperty, "Card"));
    SetColumn(_page, 1);
    Children.Add(_page);
    var side = new ScrollViewer { Content = _pane };
    SetColumn(side, 2);
    Children.Add(side);
    _page.LineClicked += id => Look(id);
    _accept.Click += (_, _) => Accept();
    _text.TextChanged += (_, _) => _accept.Content = S.T(_text.Text == Current?.Text ? "check_right" : "check_save");
    AddHandler(KeyDownEvent, Keys, RoutingStrategies.Tunnel);
    AttachedToVisualTree += (_, _) => Dispatcher.UIThread.Post(() => Focus());
    Conversions.Instance.Changed += OnRead;
    DetachedFromVisualTree += (_, _) => Conversions.Instance.Changed -= OnRead;
    Next();
  }

  private LineBox? Current => _lines.Where(l => l.Id == _line).Select(l => l.Line).FirstOrDefault();

  private void OnRead()  // more of the book was read
  {
    Strip();
    if (_line == null) Pane();
  }

  private void Keys(object? sender, KeyEventArgs e)
  {
    if (_line == null) return;
    if (e.Key == Key.Enter)
    {
      e.Handled = true;
      Accept();
    }
    else if (e.Key == Key.Tab && !_text.IsFocused)
    {
      e.Handled = true;
      Edit();
    }
  }

  private void Edit()
  {
    _text.Focus();
    _text.CaretIndex = _text.Text?.Length ?? 0;
  }

  private void Strip()
  {
    _strip.Children.Clear();
    foreach (var p in _item.CheckPages)
    {
      var tile = new PageTile(p + 1, _item.Left(p) > 0 ? PageTile.States.Check : PageTile.States.Read, p == _index) { Cursor = new Cursor(StandardCursorType.Hand) };
      tile.Tapped += (_, _) => OpenPage(p);
      _strip.Children.Add(tile);
      if (p == _index) Dispatcher.UIThread.Post(() => tile.BringIntoView());
    }
  }

  private void Pane()
  {
    (_accept.Parent as Panel)?.Children.Remove(_accept);  // it moves to the new row
    _pane.Children.Clear();
    if (Current is not { } line)
    {
      var done = _answered > 0 || _item.Reading;
      _pane.Children.Add(Ui.Title(S.T(done ? "check_done" : "check_none")));
      if (_item.Reading || _answered == 0) _pane.Children.Add(Ui.Note(S.T(_item.Reading ? "check_waiting" : "check_none_text")));
      var next = Ui.Button(_item.LeftInAll > 0 ? "check_next" : "to_export", accent: true);
      next.Click += (_, _) =>
      {
        if (_item.LeftInAll > 0) Next();
        else _toExport();
      };
      _pane.Children.Add(next);
      return;
    }
    var head = new DockPanel();
    if (line.Unsure)
    {
      var count = Ui.Note(S.T("check_count", _answered + 1, _answered + _item.LeftInAll));
      DockPanel.SetDock(count, Dock.Right);
      head.Children.Add(count);
    }
    head.Children.Add(Ui.Title(S.T("check_title")));
    _pane.Children.Add(head);
    if (Print(line) is { } print) _pane.Children.Add(print);
    _pane.Children.Add(_text);
    var fix = Ui.Button("check_fix");
    fix.Click += (_, _) => Edit();
    var buttons = new DockPanel();
    // on the end side, so "back" and "forward" mirror with the interface
    var move = Ui.Row(Arrow("‹", "check_previous", -1), Arrow("›", "check_next", 1));
    DockPanel.SetDock(move, Dock.Right);
    buttons.Children.Add(move);
    buttons.Children.Add(Ui.Row(_accept, fix));
    _pane.Children.Add(buttons);
    _pane.Children.Add(Ui.Note(S.T("check_keys")));
    var skip = Ui.Link(S.T("check_skip"));
    skip.Click += (_, _) => _toExport();
    _pane.Children.Add(skip);
  }

  private Button Arrow(string sign, string key, int by)
  {
    var b = Ui.Link(sign);
    b.FontSize = 20;
    b.Padding = new Thickness(10, 0);
    ToolTip.SetTip(b, S.T(key));
    Avalonia.Automation.AutomationProperties.SetName(b, S.T(key));
    b.Click += (_, _) => Move(by);
    return b;
  }

  /// <summary>The line as it is printed.</summary>
  private Control? Print(LineBox line)
  {
    if (_page.Bitmap is not { } bitmap) return null;
    var pad = line.Box.Height * 0.25;
    var r = line.Box.Inflate(pad).Intersect(new Rect(0, 0, bitmap.PixelSize.Width, bitmap.PixelSize.Height));
    if (r.Width < 1 || r.Height < 1) return null;
    var crop = new CroppedBitmap(bitmap, new PixelRect((int)r.X, (int)r.Y, (int)r.Width, (int)r.Height));
    return new Border
    {
      Background = Brushes.White, CornerRadius = new CornerRadius(9), Padding = new Thickness(8), BorderThickness = new Thickness(line.Unsure ? 1.5 : 0),
      BorderBrush = Palette.CheckInk, FlowDirection = FlowDirection.LeftToRight,
      Child = new Image { Source = crop, MaxHeight = 90, Stretch = Stretch.Uniform },
    };
  }

  // moving

  private void OpenPage(int p)
  {
    LoadPage(p);
    var first = _lines.Where(l => l.Line.Unsure).Select(l => (int?)l.Id).FirstOrDefault();
    Look(first);
  }

  private void LoadPage(int p)
  {
    _lines = _item.CheckLines(p);
    if (_index == p) return;
    _index = p;
    _page.Bitmap = null;
    _ = ShowImage(p);
  }

  private async Task ShowImage(int p)
  {
    var image = await _item.PageImage(p);
    if (_index != p) return;
    _page.Bitmap = image;
    Mark();
    var editing = _text.IsFocused;
    Pane();
    if (editing) Edit();
  }

  private void Mark()
  {
    _page.Lines = _lines;
    _page.Current = _line;
  }

  private void Look(int? id)
  {
    _line = id;
    var text = Current?.Text ?? "";
    _text.Text = text;
    _text.FlowDirection = Ui.Direction(text);
    _accept.Content = S.T("check_right");
    Mark();
    Strip();
    Pane();
  }

  /// <summary>The next unsure line after this one, on this page or a later one, then from the start.</summary>
  private void Next()
  {
    var pages = _item.CheckPages;
    if (pages.Count == 0) return;
    var at = _lines.FindIndex(l => l.Id == _line);
    if (_index != null && at >= 0)
    {
      var rest = _lines.Skip(at + 1).Where(l => l.Line.Unsure).ToList();
      if (rest.Count > 0)
      {
        Look(rest[0].Id);
        return;
      }
    }
    var start = _index is { } i ? pages.IndexOf(i) : -1;
    for (var k = 1; k <= pages.Count; k++)
    {
      var p = pages[(start + k) % pages.Count];
      if (_item.Left(p) == 0) continue;
      OpenPage(p);
      return;
    }
    if (_index == null) LoadPage(pages[0]);  // nothing to check: the page is there to pick a line
    Look(null);
  }

  /// <summary>To the unsure line before or after, without an answer.</summary>
  private void Move(int by)
  {
    if (by > 0)
    {
      Next();
      return;
    }
    var at = _lines.FindIndex(l => l.Id == _line);
    var before = _lines.Take(at < 0 ? _lines.Count : at).Where(l => l.Line.Unsure).ToList();
    if (before.Count > 0)
    {
      Look(before[^1].Id);
      return;
    }
    var earlier = _item.CheckPages.TakeWhile(p => p != _index).Where(p => _item.Left(p) > 0).ToList();
    if (earlier.Count == 0) return;
    LoadPage(earlier[^1]);
    Look(_lines.Last(l => l.Line.Unsure).Id);
  }

  private void Accept()
  {
    if (_index is not { } page || _line is not { } id || Current is not { } line) return;
    var text = _text.Text?.Trim() ?? "";
    if (text.Length == 0) return;
    _item.Correct(page, id, text);
    _lines = _item.CheckLines(page);
    if (line.Unsure) _answered++;
    Focus();
    Next();
  }
}
