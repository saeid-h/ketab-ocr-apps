using System.Collections.Concurrent;
using System.Diagnostics;
using System.Text.Json.Nodes;
using Ketab.Core;
using Ketab.Core.Book;
using Avalonia.Media.Imaging;
using Avalonia.Threading;

namespace Ketab.App;

/// <summary>One book: a PDF and the pages to read (0-based). Its pages are analysed into <see cref="Dir"/>
/// (<see cref="BookJob"/>), so a stopped reading goes on where it stopped, even after the app was closed. Files are written
/// from the saved pages, at any time later.</summary>
public sealed class Conversion : ICheckable
{
  public enum Status { Waiting, Running, Stopped, Failed, Read }

  public required string Id { get; init; }
  public required string Pdf { get; init; }
  public required string Title { get; init; }
  public required List<int> Pages { get; init; }
  public required string Output { get; init; }
  public Status State { get; set; }
  public int Done { get; set; }
  public double SecondsPerPage { get; set; }
  public List<BookFormat> Written { get; private set; } = [];  // the files made so far
  public bool Writing { get; private set; }
  public bool WriteFailed { get; private set; }

  private readonly ConcurrentDictionary<int, int> _toCheck = new();  // lines to check on each page read
  private (int Index, Page Page)? _shown;
  private PdfDocument? _document;

  public string Dir => Path.Combine(Storage.Books, Id);
  private BookJob Job => new(Dir);

  /// <summary><paramref name="pdf"/> is copied into the book's own folder, so it is there to resume and is deleted with
  /// it.</summary>
  public static Conversion New(string pdf, string title, List<int> pages)
  {
    var id = Documents.NewId();
    var dir = Path.Combine(Storage.Books, id);
    Directory.CreateDirectory(dir);
    var copy = Path.Combine(dir, "source.pdf");
    File.Copy(pdf, copy);
    return new Conversion { Id = id, Pdf = copy, Title = title, Pages = pages, Output = Folder(title) };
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

  public void Save()
  {
    Directory.CreateDirectory(Dir);
    var json = new JsonObject
    {
      ["pdf"] = Pdf, ["title"] = Title, ["output"] = Output, ["done"] = Written.Count > 0,
      ["pages"] = new JsonArray(Pages.Select(p => (JsonNode)p).ToArray()),
      ["formats"] = new JsonArray(Written.Select(f => (JsonNode)f.ToString()).ToArray()),
    };
    File.WriteAllText(Path.Combine(Dir, "job.json"), json.ToJsonString(Storage.Json));
  }

  /// <summary>A saved book, 0.2's too ("formats" were then the files asked for: made only when "done").</summary>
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
      };
      if (json["done"]?.GetValue<bool>() == true)
        c.Written = json["formats"]!.AsArray().Select(f => Enum.Parse<BookFormat>(f!.GetValue<string>())).ToList();
      c.Done = c.Pages.Count(c.Job.IsDone);
      c.State = c.Done == c.Pages.Count ? Status.Read : Status.Stopped;
      return c;
    }
    catch (Exception)
    {
      return null;
    }
  }

  public bool IsRead(int index) => _toCheck.ContainsKey(index);

  /// <summary>Counts the lines to check of the pages read before (a long book takes a moment).</summary>
  public void Count()
  {
    foreach (var p in Pages)
      if (!_toCheck.ContainsKey(p) && Job.IsDone(p)) _toCheck.TryAdd(p, Job.Unsure(p).Count);
  }

  public void PageRead(int index, Page page) => _toCheck[index] = page.Order.Count(i => page.Lines[i].Unsure);

  public List<int> CheckPages => Pages.Where(IsRead).ToList();
  public int Left(int page) => _toCheck.GetValueOrDefault(page);
  public bool Reading => State != Status.Read;

  private Page PageOf(int index)
  {
    if (_shown is not { } s || s.Index != index) _shown = s = (index, Job.Load(index));
    return s.Page;
  }

  public List<(int Id, LineBox Line)> CheckLines(int page)
  {
    var p = PageOf(page);
    return p.Order.Where(i => !Roles.OutOfFlow.Contains(p.Lines[i].Role)).Select(i =>
    {
      var l = p.Lines[i];
      return (i, new LineBox(l.Text, l.Confidence ?? 1, new Avalonia.Rect(l.Box[0], l.Box[1], l.Box[2] - l.Box[0], l.Box[3] - l.Box[1]), l.Checked));
    }).ToList();
  }

  public Task<Bitmap?> PageImage(int page) => Task.Run(() =>
  {
    try
    {
      _document ??= new PdfDocument(Pdf);
      using var image = _document.Render(page).Image;
      return Document.Picture(image);
    }
    catch (Exception)
    {
      return null;
    }
  });

  public void Correct(int page, int id, string text)
  {
    Job.Check(page, id, text);
    _shown = null;
    PageRead(page, PageOf(page));
  }

  /// <summary>Makes the files from the saved pages, the user's corrections in them.</summary>
  public async Task Write(IReadOnlySet<BookFormat> formats)
  {
    if (State != Status.Read || Writing || formats.Count == 0) return;
    (Writing, WriteFailed) = (true, false);
    Conversions.Instance.Notify();
    CrashLog.Note("writing a converted book");
    try
    {
      await Task.Run(() =>
      {
        using var pdf = new PdfDocument(Pdf);
        Job.Write(Pages, Title, formats.ToHashSet(), pdf, Output);
      });
      Written = Enum.GetValues<BookFormat>().Where(f => formats.Contains(f) || Written.Contains(f)).ToList();
      Save();
    }
    catch (Exception e)
    {
      CrashLog.Record("Writing a book failed", e.ToString());
      WriteFailed = true;
    }
    Writing = false;
    Conversions.Instance.Notify();
  }

  /// <summary>The files there are, in the output folder.</summary>
  public List<string> Files => Written.Select(f => Path.Combine(Output, f.File())).Where(File.Exists).ToList();
}

/// <summary>The books, read one at a time on a worker thread with the book models loaded once.</summary>
public sealed class Conversions
{
  public static Conversions Instance { get; } = new();

  private readonly object _lock = new();
  private Conversion? _running;
  private CancellationTokenSource? _cancel;
  private BookModels? _models;

  public List<Conversion> All { get; }

  public bool IsBusy => _running != null;

  /// <summary>Raised on the interface thread when a book changes.</summary>
  public event Action? Changed;

  private Conversions()
  {
    All = Directory.Exists(Storage.Books)
      ? Directory.GetDirectories(Storage.Books).Select(Conversion.Load).OfType<Conversion>()
        .OrderByDescending(c => Directory.GetCreationTimeUtc(c.Dir)).ToList()
      : [];
    Task.Run(() =>
    {
      foreach (var c in All.ToList())
      {
        c.Count();
        Notify();
      }
    });
  }

  internal void Notify() => Dispatcher.UIThread.Post(() => Changed?.Invoke());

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
      if (c.State is Conversion.Status.Running or Conversion.Status.Read) return;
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
        next.State = Conversion.Status.Read;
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
      c.PageRead(index, job.Analyze(_models, pdf, index, name));
      var seconds = timer.Elapsed.TotalSeconds;
      c.SecondsPerPage = c.SecondsPerPage == 0 ? seconds : 0.8 * c.SecondsPerPage + 0.2 * seconds;
      c.Done = c.Pages.Count(job.IsDone);
      Notify();
    }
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
