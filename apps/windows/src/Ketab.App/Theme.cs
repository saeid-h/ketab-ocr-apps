using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.Primitives;
using Avalonia.Layout;
using Avalonia.Markup.Xaml.MarkupExtensions;
using Avalonia.Media;
using Avalonia.Styling;

namespace Ketab.App;

/// <summary>The look of "Proofread" (docs/decisions/0012-proofread-design.md): colours, light and dark. Yellow only ever
/// means "check this".</summary>
public static class Palette
{
  private static readonly (string Name, string Light, string Dark)[] Colors =
  [
    ("Background", "#F5F6F8", "#10131B"), ("Card", "#FFFFFF", "#191E2A"), ("Line", "#D9DDE5", "#323A4C"),
    ("Desk", "#DFE3EA", "#090B10"),  // behind the page
    ("Text", "#13182A", "#E8EBF5"), ("Muted", "#59607A", "#A5ADC3"), ("Accent", "#2346B0", "#9DB4FF"),
    ("Soft", "#E2E8FA", "#252F50"), ("OnAccent", "#FFFFFF", "#0C1536"), ("Check", "#C27A00", "#F0B04D"),
  ];

  public static readonly IBrush CheckFill = new SolidColorBrush(Color.Parse("#FFE2A8"));
  public static readonly IBrush CheckMark = new SolidColorBrush(Color.Parse("#59FFBE3C"));  // over the page: the print stays readable
  public static readonly IBrush CheckInk = new SolidColorBrush(Color.Parse("#C27A00"));
  public static readonly IBrush PaperText = new SolidColorBrush(Color.Parse("#13182A"));

  public static void AddTo(Application app)
  {
    var light = new ResourceDictionary();
    var dark = new ResourceDictionary();
    foreach (var (name, l, d) in Colors)
    {
      light[name] = new SolidColorBrush(Color.Parse(l));
      dark[name] = new SolidColorBrush(Color.Parse(d));
    }
    foreach (var state in new[] { "", "PointerOver", "Pressed" })  // the theme's own are white, faint on the dark theme's accent
    {
      light["AccentButtonForeground" + state] = light["OnAccent"];
      dark["AccentButtonForeground" + state] = dark["OnAccent"];
    }
    app.Resources.ThemeDictionaries[ThemeVariant.Light] = light;
    app.Resources.ThemeDictionaries[ThemeVariant.Dark] = dark;
  }

  /// <summary>The colour of that name, also after the theme changes.</summary>
  public static T Paint<T>(this T control, AvaloniaProperty property, string name) where T : AvaloniaObject
  {
    control[!property] = new DynamicResourceExtension(name);
    return control;
  }

  public static void Apply(string? theme) =>
    Application.Current!.RequestedThemeVariant = theme switch { "light" => ThemeVariant.Light, "dark" => ThemeVariant.Dark, _ => ThemeVariant.Default };
}

/// <summary>Small helpers for building the interface in code.</summary>
public static class Ui
{
  public static Button Button(string key, bool accent = false) => ButtonOf(S.T(key), accent);

  public static Button ButtonOf(string text, bool accent = false)
  {
    var b = new Button { Content = text, Padding = new Thickness(16, 8), CornerRadius = new CornerRadius(9), VerticalAlignment = VerticalAlignment.Center };
    if (accent)
    {
      b.Classes.Add("accent");
      b.FontWeight = FontWeight.SemiBold;
    }
    else
    {
      b.Paint(TemplatedControl.BackgroundProperty, "Card").Paint(TemplatedControl.BorderBrushProperty, "Line");
      b.BorderThickness = new Thickness(1);
    }
    return b;
  }

  /// <summary>A button that looks like text in the accent colour.</summary>
  public static Button Link(string text)
  {
    var b = new Button { Content = text, Background = Brushes.Transparent, Padding = new Thickness(4, 6), BorderThickness = new Thickness(0) };
    return b.Paint(TemplatedControl.ForegroundProperty, "Accent");
  }

  public static StackPanel Row(params Control[] children)
  {
    var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10 };
    row.Children.AddRange(children);
    return row;
  }

  public static StackPanel Column(double spacing, params Control[] children)
  {
    var column = new StackPanel { Spacing = spacing };
    column.Children.AddRange(children);
    return column;
  }

  public static TextBlock Title(string text) => new() { Text = text, FontSize = 16, FontWeight = FontWeight.SemiBold, TextWrapping = TextWrapping.Wrap };

  public static SelectableTextBlock Para(string text) => new() { Text = text, TextWrapping = TextWrapping.Wrap };

  public static SelectableTextBlock Note(string text) => new SelectableTextBlock { Text = text, TextWrapping = TextWrapping.Wrap, FontSize = 13 }
    .Paint(TextBlock.ForegroundProperty, "Muted");

  public static TextBlock Warning(string text) => new TextBlock { Text = text, TextWrapping = TextWrapping.Wrap }.Paint(TextBlock.ForegroundProperty, "Check");

  public static Border Card(Control child) => new Border
  {
    Child = child, Padding = new Thickness(14), CornerRadius = new CornerRadius(9), BorderThickness = new Thickness(1),
  }.Paint(Border.BackgroundProperty, "Card").Paint(Border.BorderBrushProperty, "Line");

  /// <summary>A scrolled column of cards, at most a comfortable reading width.</summary>
  public static ScrollViewer Scrolled(Control body, double width = 760)
  {
    body.MaxWidth = width;
    body.Margin = new Thickness(20);
    return new ScrollViewer { Content = body };
  }

  /// <summary>Persian text in its own direction, whatever the interface's.</summary>
  public static FlowDirection Direction(string text) =>
    text.Any(c => c is >= '\u0590' and <= '\u08FF') ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
}
