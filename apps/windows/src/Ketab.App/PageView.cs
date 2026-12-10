using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Media;
using Avalonia.Media.Imaging;

namespace Ketab.App;

/// <summary>One line read on the page (image pixels) and how sure the reader was.</summary>
public sealed record LineBox(string Text, float Confidence, Rect Box);

/// <summary>
/// The page, fitted to the view: drag to select the part to read (image pixels in <see cref="Selection"/>); the lines
/// read are outlined (red when the reader was unsure) and a click on one raises <see cref="LineClicked"/>.
/// </summary>
public sealed class PageView : Control
{
  public const float LowConfidence = 0.85f;  // as in the Android app

  private static readonly IBrush Teal = new SolidColorBrush(Color.Parse("#17777D"));
  private static readonly IBrush Shade = new SolidColorBrush(Color.Parse("#66000000"));
  private static readonly IPen SelectionPen = new Pen(new SolidColorBrush(Color.Parse("#FFC857")), 2);
  private static readonly IPen LinePen = new Pen(new SolidColorBrush(Color.Parse("#B017777D")), 1.5);
  private static readonly IPen LowPen = new Pen(new SolidColorBrush(Color.Parse("#D0D32F2F")), 2);

  private Bitmap? _bitmap;
  private Point? _start;
  private Rect? _selection;  // image pixels
  private List<LineBox> _lines = [];

  public event Action<LineBox>? LineClicked;
  public event Action? SelectionChanged;

  public Bitmap? Bitmap
  {
    get => _bitmap;
    set
    {
      _bitmap = value;
      _selection = null;
      _lines = [];
      InvalidateVisual();
    }
  }

  public Rect? Selection => _selection;

  public IReadOnlyList<LineBox> Lines
  {
    get => _lines;
    set
    {
      _lines = value.ToList();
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

  public void ClearSelection()
  {
    _selection = null;
    InvalidateVisual();
    SelectionChanged?.Invoke();
  }

  public PageView()
  {
    ClipToBounds = true;
    FlowDirection = Avalonia.Media.FlowDirection.LeftToRight;  // an image is never mirrored, also in the Farsi window
    Cursor = new Cursor(StandardCursorType.Cross);
  }

  /// <summary>Where the image is drawn and its scale (view units per image pixel).</summary>
  private (Rect Area, double Scale) Fit()
  {
    if (_bitmap == null) return (default, 1);
    var size = _bitmap.PixelSize;
    var scale = Math.Min(Bounds.Width / size.Width, Bounds.Height / size.Height);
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
    context.FillRectangle(Brushes.Transparent, new Rect(Bounds.Size));  // the whole view takes the pointer
    if (_bitmap == null) return;
    var (area, _) = Fit();
    context.DrawImage(_bitmap, new Rect(_bitmap.Size), area);
    foreach (var line in _lines) context.DrawRectangle(null, line.Confidence < LowConfidence ? LowPen : LinePen, ToView(line.Box));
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
    if (_start is not { } a || _bitmap == null) return;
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
      var hit = _lines.Where(l => l.Box.Contains(b)).MinBy(l => l.Box.Width * l.Box.Height);
      if (hit != null) LineClicked?.Invoke(hit);
      else _selection = null;
    }
    else
    {
      _selection = new Rect(a, b).Normalize();
    }
    InvalidateVisual();
    SelectionChanged?.Invoke();
  }

  public static IBrush Accent => Teal;
}
