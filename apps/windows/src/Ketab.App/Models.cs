using System.Reflection;
using System.Text.Json.Nodes;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Threading;
using Ketab.Core;

namespace Ketab.App;

/// <summary>The models the app reads with: the ones it came with, or a model update's (docs/models.md, ADR 0011).</summary>
public static class Models
{
  private static readonly object Lock = new();
  private static KetabOcr? _reader;

  public static string AppVersion { get; } = Assembly.GetExecutingAssembly().GetName().Version is { } v ? $"{v.Major}.{v.Minor}.{v.Build}" : "0";

  public static ModelUpdates Updates { get; } = Create();

  private static ModelUpdates Create()
  {
    using var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("models.lock.json")!;
    return new ModelUpdates(Path.Combine(Storage.Data, "models"), ModelSet.FromLock(JsonNode.Parse(stream)!), BuiltInPath, "windows", AppVersion);
  }

  /// <summary>The reader and line finder inside the app; the book models in the downloaded pack.</summary>
  private static string BuiltInPath(string name) =>
    name.StartsWith("book/") && name != "book/lines.onnx" ? ModelPack.Instance.File(name) : Storage.Bundled(name);

  public static bool ReaderLoaded => _reader != null;

  /// <summary>The reader with the line finder (loaded once). An update that does not load is given up for the
  /// built-in models.</summary>
  public static KetabOcr Reader()
  {
    lock (Lock)
    {
      if (_reader != null) return _reader;
      var set = Updates.Active;
      try
      {
        _reader = new KetabOcr(Updates.Path(set.ReaderFile), Updates.Path("book/lines.onnx"));
      }
      catch (Exception e) when (Updates.Updated)
      {
        Updates.UseBuiltIn($"the updated reader did not load: {e.Message}");
        CrashLog.Record("Back to the built-in models", e.ToString());
        _reader = new KetabOcr(Updates.Path(Updates.Active.ReaderFile), Updates.Path("book/lines.onnx"));
      }
      return _reader;
    }
  }

  /// <summary>After an update or going back: the next read loads the models again.</summary>
  public static void Reset()
  {
    lock (Lock) _reader = null;  // a read in progress keeps the old one; the garbage collector frees it
    Conversions.Instance.Unload();
  }

  /// <summary>The weekly check, if the user turned it on: says something only when there is a newer model.</summary>
  public static void WeeklyCheck(Window owner)
  {
    if (Storage.Setting("models_weekly") != "true") return;
    if (DateTime.TryParse(Storage.Setting("models_checked"), out var last) && DateTime.UtcNow - last < TimeSpan.FromDays(7)) return;
    DispatcherTimer.RunOnce(() => _ = Check(owner, null), TimeSpan.FromSeconds(5));
  }

  /// <summary>Asked from Help (<paramref name="status"/> shows the answer) or by the weekly check.</summary>
  public static async Task Check(Window owner, TextBlock? status)
  {
    if (status != null) status.Text = S.T("models_checking");
    object result;
    try
    {
      result = await Task.Run(() => Updates.Check(ModelPack.Instance.State == ModelPack.Status.Ready));
    }
    catch (Exception)
    {
      result = "no_network";
    }
    Storage.SaveSetting("models_checked", DateTime.UtcNow.ToString("o"));
    if (result is ModelOffer offer) await Offer(owner, offer, status);
    else if (status != null) status.Text = S.T($"models_{result}");
  }

  private static async Task Offer(Window owner, ModelOffer offer, TextBlock? status)
  {
    var mb = Math.Max(1, (int)Math.Round(offer.Size / 1e6));
    var set = offer.Models;
    if (!await Dialog.Ask(owner, S.T("models_offer", set.Reader, set.Tag, mb))) return;
    var cancel = new CancellationTokenSource();
    var progress = Dialog.Progress(owner, S.T("models_downloading", 0, mb), cancel);
    CrashLog.Note("installing a model update");
    try
    {
      await Task.Run(() => Updates.Install(offer, (kind, done, total) => Dispatcher.UIThread.Post(() =>
        progress.Text = kind == "download"
          ? S.T("models_downloading", (int)Math.Round(done / 1e6), Math.Max(1, (int)Math.Round(total / 1e6)))
          : S.T("models_testing")), cancel.Token));
      progress.Close();
      Reset();
      await Dialog.Tell(owner, S.T("models_done", set.Reader, set.Tag));
      (owner as MainWindow)?.Rebuild();
    }
    catch (Exception e)
    {
      progress.Close();
      if (!cancel.IsCancellationRequested)
      {
        var why = S.T("models_failed", e switch
        {
          SelfTestFailedException f => S.T("models_selftest_failed", Math.Round(100 * f.Cer, 1)),
          HttpRequestException or IOException when e is not InvalidDataException => S.T("models_no_network"),
          _ => e.Message,
        });
        if (status != null) status.Text = why;
        else await Dialog.Tell(owner, why);
      }
    }
    finally
    {
      CrashLog.Note("idle");
    }
  }

  /// <summary>Help's "Model updates" section.</summary>
  public static Control Section(Control owner)
  {
    var body = new StackPanel();
    var set = Updates.Active;
    body.Children.Add(Ui.Para(S.T(Updates.Updated ? "models_updated" : "models_builtin", set.Reader, set.Tag)));
    if (Updates.FellBack != "") body.Children.Add(Ui.Para(S.T("models_back", Updates.FellBack)));
    body.Children.Add(new TextBlock { Text = S.T("models_privacy"), Opacity = 0.7, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 2) });
    var status = new TextBlock { TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 4) };
    var check = Ui.Button("models_check");
    check.Click += async (_, _) =>
    {
      if (TopLevel.GetTopLevel(owner) is not Window window) return;
      check.IsEnabled = false;
      await Check(window, status);
      check.IsEnabled = true;
    };
    var weekly = new CheckBox { Content = S.T("models_weekly"), IsChecked = Storage.Setting("models_weekly") == "true", VerticalAlignment = VerticalAlignment.Center };
    weekly.IsCheckedChanged += (_, _) => Storage.SaveSetting("models_weekly", weekly.IsChecked == true ? "true" : "false");
    var row = Ui.Row(check);
    if (Updates.Updated)
    {
      var builtIn = Ui.Button("models_builtin_button");
      builtIn.Click += (_, _) =>
      {
        Updates.UseBuiltIn();
        Reset();
        (TopLevel.GetTopLevel(owner) as MainWindow)?.Rebuild();
      };
      row.Children.Add(builtIn);
    }
    row.Children.Add(weekly);
    row.Margin = new Thickness(0, 6);
    body.Children.Add(row);
    body.Children.Add(status);
    return body;
  }
}

/// <summary>Small modal windows: a question, a message, a progress note with Cancel.</summary>
public static class Dialog
{
  private static Window Make(string text, out StackPanel buttons, out TextBlock label)
  {
    label = new TextBlock { Text = text, TextWrapping = TextWrapping.Wrap, MaxWidth = 460 };
    buttons = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, HorizontalAlignment = HorizontalAlignment.Right };
    return new Window
    {
      Title = S.T("models_title"), SizeToContent = SizeToContent.WidthAndHeight, CanResize = false,
      WindowStartupLocation = WindowStartupLocation.CenterOwner,
      FlowDirection = S.Fa ? FlowDirection.RightToLeft : FlowDirection.LeftToRight,
      Content = new StackPanel { Margin = new Thickness(20), Spacing = 16, Children = { label, buttons } },
    };
  }

  public static async Task<bool> Ask(Window owner, string text)
  {
    var window = Make(text, out var buttons, out _);
    var yes = Ui.Button("yes", accent: true);
    var no = Ui.Button("no");
    yes.Click += (_, _) => window.Close(true);
    no.Click += (_, _) => window.Close(false);
    buttons.Children.AddRange([no, yes]);
    return await window.ShowDialog<bool>(owner);
  }

  public static async Task Tell(Window owner, string text)
  {
    var window = Make(text, out var buttons, out _);
    var ok = Ui.Button("ok", accent: true);
    ok.Click += (_, _) => window.Close();
    buttons.Children.Add(ok);
    await window.ShowDialog(owner);
  }

  /// <summary>Shown until closed by the caller; Cancel (or closing it) cancels.</summary>
  public static TextBlock Progress(Window owner, string text, CancellationTokenSource cancel)
  {
    var window = Make(text, out var buttons, out var label);
    var stop = Ui.Button("cancel");
    stop.Click += (_, _) => window.Close();
    buttons.Children.Add(stop);
    window.Closed += (_, _) => { if (!Done.Contains(window)) cancel.Cancel(); };
    label.Tag = window;
    _ = window.ShowDialog(owner);
    return label;
  }

  private static readonly HashSet<Window> Done = [];

  /// <summary>Closes a progress window without cancelling.</summary>
  public static void Close(this TextBlock progress)
  {
    if (progress.Tag is not Window window) return;
    Done.Add(window);
    window.Close();
    Done.Remove(window);
  }
}
