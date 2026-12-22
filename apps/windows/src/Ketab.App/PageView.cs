using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Media;
using Avalonia.Media.Imaging;

namespace Ketab.App;

/// <summary>
/// The page, fitted to the view, with its lines: the unsure ones in yellow, the one being looked at outlined. A click on
/// a line raises <see cref="LineClicked"/>; with <see cref="CanSelect"/>, a drag selects the part to read (image pixels
/// in <see cref="Selection"/>).
/// </summary>
public sealed class PageView : Control
{
  private static readonly IBrush Shade = new SolidColorBrush(Color.Parse("#66000000"));
  private static readonly IPen SelectionPen = new Pen(new SolidColorBrush(Color.Parse("#2346B0")), 2);
  private static readonly IPen CheckPen = new Pen(Palette.CheckInk, 1);
  private static readonly IPen CurrentPen = new Pen(Palette.CheckInk, 2.5);

  private Bitmap? _bitmap;
  private Point? _start;
  private Rect? _selection;  // image pixels
  private List<(int Id, LineBox Line)> _lines = [];
  private int? _current;

  public bool CanSelect { get; init; }

  public event Action<int>? LineClicked;
  public event Action? SelectionChanged;

  public Bitmap? Bitmap
  {
    get => _bitmap;
    set
    {
      _bitmap = value;
      _selection = null;
      InvalidateVisual();
    }
  }

  public Rect? Selection => _selection;

  public IReadOnlyList<(int Id, LineBox Line)> Lines
  {
    get => _lines;
    set
    {
      _lines = value.ToList();
      InvalidateVisual();
    }
  }

  /// <summary>The line looked at.</summary>
  public int? Current
  {
    get => _current;
    set
    {
      _current = value;
      InvalidateVisual();
    }
  }

  /// <summary>Selects a part of the image (pixels), as a drag would.</summary>
  public void Select(Rect area)
  {
    _selection = area;
    InvalidateVisual();
    SelectionChanged?.Invoke();
  }

  public PageView()
  {
    ClipToBounds = true;
    FlowDirection = Avalonia.Media.FlowDirection.LeftToRight;  // an image is never mirrored, also in the Farsi window
  }

  /// <summary>Where the image is drawn and its scale (view units per image pixel).</summary>
  private (Rect Area, double Scale) Fit()
  {
    if (_bitmap == null) return (default, 1);
    var size = _bitmap.PixelSize;
    const double margin = 12;
    var scale = Math.Max(0.001, Math.Min((Bounds.Width - 2 * margin) / size.Width, (Bounds.Height - 2 * margin) / size.Height));
    var w = size.Width * scale;
    var h = size.Height * scale;
    return (new Rect((Bounds.Width - w) / 2, (Bounds.Height - h) / 2, w, h), scale);
  }

  private Rect ToView(Rect r)
  {
    var (area, scale) = Fit();
    return new Rect(area.X + r.X * scale, area.Y + r.Y * scale, r.Width * scale, r.Height * scale);
  }

  private Point ToImage(Point p)
  {
    var (area, scale) = Fit();
    var size = _bitmap!.PixelSize;
    return new Point(Math.Clamp((p.X - area.X) / scale, 0, size.Width), Math.Clamp((p.Y - area.Y) / scale, 0, size.Height));
  }

  public override void Render(DrawingContext context)
  {
    if (this.TryFindResource("Desk", ActualThemeVariant, out var desk)) context.FillRectangle((IBrush)desk!, new Rect(Bounds.Size));
    if (_bitmap == null) return;
    var (area, _) = Fit();
    context.DrawImage(_bitmap, new Rect(_bitmap.Size), area);
    foreach (var (id, line) in _lines)
    {
      if (line.Unsure || id == _current) context.DrawRectangle(Palette.CheckMark, id == _current ? CurrentPen : CheckPen, ToView(line.Box).Inflate(2), 2, 2);
    }
    if (_selection is { } s)
    {
      var v = ToView(s);
      using (context.PushGeometryClip(new CombinedGeometry(GeometryCombineMode.Exclude, new RectangleGeometry(area), new RectangleGeometry(v))))
        context.FillRectangle(Shade, area);
      context.DrawRectangle(null, SelectionPen, v);
    }
  }

  protected override void OnPointerPressed(PointerPressedEventArgs e)
  {
    if (_bitmap == null || !e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) return;
    _start = ToImage(e.GetPosition(this));
    e.Pointer.Capture(this);
  }

  protected override void OnPointerMoved(PointerEventArgs e)
  {
    if (_start is not { } a || _bitmap == null || !CanSelect) return;
    var b = ToImage(e.GetPosition(this));
    _selection = new Rect(a, b).Normalize();
    InvalidateVisual();
  }

  protected override void OnPointerReleased(PointerReleasedEventArgs e)
  {
    if (_start is not { } a || _bitmap == null) return;
    _start = null;
    e.Pointer.Capture(null);
    var b = ToImage(e.GetPosition(this));
    var (_, scale) = Fit();
    if (Math.Abs(b.X - a.X) * scale < 6 && Math.Abs(b.Y - a.Y) * scale < 6)  // a click, not a drag
    {
      var hit = _lines.Where(l => l.Line.Box.Inflate(4).Contains(b)).OrderBy(l => l.Line.Box.Width * l.Line.Box.Height).ToList();
      if (hit.Count > 0) LineClicked?.Invoke(hit[0].Id);
      else _selection = null;
    }
    else if (CanSelect)
    {
      _selection = new Rect(a, b).Normalize();
    }
    InvalidateVisual();
    SelectionChanged?.Invoke();
  }
}
