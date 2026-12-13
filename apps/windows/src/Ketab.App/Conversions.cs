using System.Diagnostics;
using System.Text.Json.Nodes;
using Ketab.Core;
using Ketab.Core.Book;
using Avalonia.Threading;

namespace Ketab.App;

/// <summary>One book conversion: a PDF, the pages to convert (0-based), the formats and where they go. Its pages are
/// analysed into <see cref="Dir"/> (<see cref="BookJob"/>), so a stopped conversion goes on where it stopped, even
/// after the app was closed.</summary>
public sealed class Conversion
{
  public enum Status { Waiting, Running, Writing, Stopped, Failed, Done }

  public required string Id { get; init; }
  public required string Pdf { get; init; }
  public required string Title { get; init; }
  public required List<int> Pages { get; init; }
  public required List<BookFormat> Formats { get; init; }
  public required string Output { get; init; }
  public Status State { get; set; }
  public int Done { get; set; }
  public double SecondsPerPage { get; set; }

  public string Dir => Path.Combine(Storage.Books, Id);

  public void Save()
  {
    Directory.CreateDirectory(Dir);
    var json = new JsonObject
    {
      ["pdf"] = Pdf, ["title"] = Title, ["output"] = Output, ["done"] = State == Status.Done,
      ["pages"] = new JsonArray(Pages.Select(p => (JsonNode)p).ToArray()),
      ["formats"] = new JsonArray(Formats.Select(f => (JsonNode)f.ToString()).ToArray()),
    };
    File.WriteAllText(Path.Combine(Dir, "job.json"), json.ToJsonString(Storage.Json));
  }

  public static Conversion? Load(string dir)
  {
    try
    {
      var json = JsonNode.Parse(File.ReadAllText(Path.Combine(dir, "job.json")))!;
      var c = new Conversion
      {
        Id = Path.GetFileName(dir), Pdf = json["pdf"]!.GetValue<string>(), Title = json["title"]!.GetValue<string>(),
        Output = json["output"]!.GetValue<string>(),
        Pages = json["pages"]!.AsArray().Select(p => p!.GetValue<int>()).ToList(),
        Formats = json["formats"]!.AsArray().Select(f => Enum.Parse<BookFormat>(f!.GetValue<string>())).ToList(),
      };
      var job = new BookJob(c.Dir);
      c.Done = c.Pages.Count(job.IsDone);
      c.State = json["done"]?.GetValue<bool>() == true ? Status.Done : Status.Stopped;
      return c;
    }
    catch (Exception)
    {
      return null;
    }
  }
}

/// <summary>The conversions, run one at a time on a worker thread with the book models loaded once.</summary>
public sealed class Conversions
{
  public static Conversions Instance { get; } = new();

  private readonly object _lock = new();
  private Conversion? _running;
  private CancellationTokenSource? _cancel;
  private BookModels? _models;

  public List<Conversion> All { get; }

  /// <summary>Raised on the interface thread when a conversion changes.</summary>
  public event Action? Changed;

  private Conversions()
  {
    All = Directory.Exists(Storage.Books)
      ? Directory.GetDirectories(Storage.Books).Select(Conversion.Load).OfType<Conversion>()
        .OrderByDescending(c => Directory.GetCreationTimeUtc(c.Dir)).ToList()
      : [];
  }

  private void Notify() => Dispatcher.UIThread.Post(() => Changed?.Invoke());

  public void Add(Conversion c)
  {
    c.Save();
    All.Insert(0, c);
    Start(c);
  }

  public void Start(Conversion c)
  {
    lock (_lock)
    {
      if (c.State is Conversion.Status.Running or Conversion.Status.Writing) return;
      c.State = Conversion.Status.Waiting;
    }
    Notify();
    Next();
  }

  public void Stop(Conversion c)
  {
    lock (_lock)
    {
      if (c == _running) _cancel?.Cancel();
      else if (c.State == Conversion.Status.Waiting) c.State = Conversion.Status.Stopped;
    }
    Notify();
  }

  public void Delete(Conversion c)
  {
    Stop(c);
    All.Remove(c);
    Task.Run(async () =>
    {
      while (_running == c) await Task.Delay(100);
      try
      {
        Directory.Delete(c.Dir, true);
      }
      catch (IOException)
      {
      }
    });
    Notify();
  }

  private void Next()
  {
    Conversion? next;
    lock (_lock)
    {
      if (_running != null) return;
      next = All.LastOrDefault(c => c.State == Conversion.Status.Waiting);  // the oldest first
      if (next == null) return;
      _running = next;
      _cancel = new CancellationTokenSource();
    }
    var token = _cancel.Token;
    Task.Run(() =>
    {
      try
      {
        Run(next, token);
        next.State = Conversion.Status.Done;
        next.Save();
      }
      catch (OperationCanceledException)
      {
        next.State = Conversion.Status.Stopped;
      }
      catch (Exception e)
      {
        Trace.WriteLine(e);
        CrashLog.Record("Book conversion failed", e.ToString());
        next.State = Conversion.Status.Failed;
      }
      lock (_lock) _running = null;
      Notify();
      Next();
    });
  }

  private void Run(Conversion c, CancellationToken token)
  {
    c.State = Conversion.Status.Running;
    Notify();
    CrashLog.Note("loading the book models");
    _models ??= LoadModels();
    var job = new BookJob(c.Dir);
    using var pdf = new PdfDocument(c.Pdf);
    var name = Path.GetFileName(c.Pdf);
    foreach (var index in c.Pages)
    {
      token.ThrowIfCancellationRequested();
      if (job.IsDone(index)) continue;
      CrashLog.Note($"converting a book: page {index + 1} of {pdf.PageCount}");
      var timer = Stopwatch.StartNew();
      job.Analyze(_models, pdf, index, name);
      var seconds = timer.Elapsed.TotalSeconds;
      c.SecondsPerPage = c.SecondsPerPage == 0 ? seconds : 0.8 * c.SecondsPerPage + 0.2 * seconds;
      c.Done = c.Pages.Count(job.IsDone);
      Notify();
    }
    token.ThrowIfCancellationRequested();
    c.State = Conversion.Status.Writing;
    Notify();
    CrashLog.Note("writing a converted book");
    job.Write(c.Pages, c.Title, c.Formats.ToHashSet(), pdf, c.Output);
  }

  private static BookModels LoadModels()
  {
    var u = Models.Updates;
    if (u.Missing(u.Active.BookFiles).Count > 0)  // a model update's book files, if the pack came after it
      u.FetchMissing(u.Active.BookFiles, (_, _) => { }).GetAwaiter().GetResult();
    return new BookModels(
      new KetabOcr(u.Path(u.Active.ReaderFile), u.Path("book/lines.onnx")),
      new LayoutDetector(u.Path("book/layout.onnx")),
      new CoupletModel(u.Path("book/couplets.onnx")),
      new EnglishReader(u.Path("book/english.onnx")),
      new TableModel(u.Path("book/tables.onnx")));
  }

  /// <summary>Frees the book models when the pack is deleted.</summary>
  public void Unload()
  {
    lock (_lock)
    {
      if (_running != null) return;
      _models?.Dispose();
      _models = null;
    }
  }
}
