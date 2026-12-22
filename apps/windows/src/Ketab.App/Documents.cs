using System.Diagnostics;
using System.Text.Json;
using System.Text.Json.Nodes;
using Avalonia;
using Avalonia.Media.Imaging;
using Ketab.Core;
using Ketab.Core.Book;
using OpenCvSharp;
using Rect = Avalonia.Rect;

namespace Ketab.App;

/// <summary>One line read, how sure the reader was, and where it is on the page (image pixels).</summary>
public sealed record LineBox(string Text, double Confidence, Rect Box, bool Checked = false)
{
  /// <summary>The user should look at this line.</summary>
  public bool Unsure => !Checked && Text.Length > 0 && Confidence < Line.LowConfidence;
}

/// <summary>What the Check step works on: an image read, or a book (its pages by index).</summary>
public interface ICheckable
{
  /// <summary>The pages read so far, in order.</summary>
  List<int> CheckPages { get; }

  /// <summary>How many lines of the page are left to check.</summary>
  int Left(int page);

  /// <summary>The page's lines (reading order); the numbers are what <see cref="Correct"/> takes.</summary>
  List<(int Id, LineBox Line)> CheckLines(int page);

  Task<Bitmap?> PageImage(int page);
  void Correct(int page, int id, string text);

  /// <summary>More lines may still come.</summary>
  bool Reading { get; }

  int LeftInAll => CheckPages.Sum(Left);
}

/// <summary>An image read (a photo, a screenshot, one PDF page), kept so the user can come back to it.</summary>
public sealed class Document : ICheckable
{
  private static readonly SemaphoreSlim ReaderLock = new(1, 1);

  public required string Id { get; init; }
  public required string Title { get; init; }
  public List<LineBox> Lines { get; private set; } = [];

  /// <summary>What is exported: the lines, and the user's own changes to them.</summary>
  public string Text { get; set; } = "";

  /// <summary>Copied or saved: no longer among the unfinished.</summary>
  public bool Exported { get; set; }

  public Bitmap? Image { get; private set; }
  private Mat? _gray;
  public bool Busy { get; private set; }
  public string Summary { get; private set; } = "";

  public string Dir => Path.Combine(Storage.Documents, Id);
  private string ImageFile => Path.Combine(Dir, "image");

  public void Save()
  {
    var json = new JsonObject
    {
      ["title"] = Title, ["text"] = Text, ["exported"] = Exported,
      ["lines"] = new JsonArray(Lines.Select(l => (JsonNode)new JsonObject
      {
        ["text"] = l.Text, ["confidence"] = l.Confidence, ["checked"] = l.Checked,
        ["box"] = new JsonArray(l.Box.X, l.Box.Y, l.Box.Width, l.Box.Height),
      }).ToArray()),
    };
    var file = Path.Combine(Dir, "document.json");
    File.WriteAllText(file + ".part", json.ToJsonString(Storage.Json));
    File.Move(file + ".part", file, overwrite: true);
  }

  public static Document? Load(string dir)
  {
    try
    {
      var json = JsonNode.Parse(File.ReadAllText(Path.Combine(dir, "document.json")))!;
      return new Document
      {
        Id = Path.GetFileName(dir), Title = json["title"]!.GetValue<string>(), Text = json["text"]!.GetValue<string>(),
        Exported = json["exported"]!.GetValue<bool>(),
        Lines = json["lines"]!.AsArray().Select(l =>
        {
          var b = l!["box"]!.AsArray().Select(v => v!.GetValue<double>()).ToArray();
          return new LineBox(l["text"]!.GetValue<string>(), l["confidence"]!.GetValue<double>(), new Rect(b[0], b[1], b[2], b[3]), l["checked"]!.GetValue<bool>());
        }).ToList(),
      };
    }
    catch (Exception)
    {
      return null;
    }
  }

  /// <summary>A new document from an image file's bytes; null when it is no image.</summary>
  public static Document? Create(byte[] bytes, string title)
  {
    var d = new Document { Id = Documents.NewId(), Title = title };
    if (!d.Decode(bytes)) return null;
    Directory.CreateDirectory(d.Dir);
    File.WriteAllBytes(d.ImageFile, bytes);
    d.Save();
    return d;
  }

  /// <summary>The image, from the store when the document is opened again.</summary>
  public bool LoadImage()
  {
    if (Image != null) return true;
    try
    {
      return Decode(File.ReadAllBytes(ImageFile));
    }
    catch (IOException)
    {
      return false;
    }
  }

  private bool Decode(byte[] bytes)
  {
    using var color = Cv2.ImDecode(bytes, ImreadModes.Color);
    if (color.Empty()) return false;
    Image = Picture(color);
    _gray = Images.ReadGray(bytes);
    return true;
  }

  public static Bitmap Picture(Mat color)
  {
    Cv2.ImEncode(".png", color, out var png);
    return new Bitmap(new MemoryStream(png));
  }

  /// <summary>Reads the area (image pixels) or the whole page. Throws when the models can't.</summary>
  public async Task Read(Rect? area)
  {
    if (_gray is not { } gray || Busy) return;
    Busy = true;
    CrashLog.Note(Models.ReaderLoaded ? "reading an image" : "loading the reader model, then reading an image");
    var timer = Stopwatch.StartNew();
    try
    {
      Lines = await Task.Run(async () =>
      {
        await ReaderLock.WaitAsync();
        try
        {
          var ocr = Models.Reader();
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
      Text = string.Join("\n", Lines.Select(l => l.Text));
      Exported = false;
      var confidence = Lines.Count == 0 ? 0 : (int)Math.Round(100 * Lines.Average(l => l.Confidence));
      Summary = S.T("text_summary", Lines.Count, confidence, timer.Elapsed.TotalSeconds);
      Save();
    }
    catch (Exception e)
    {
      CrashLog.Record("Reading failed", e.ToString());
      throw;
    }
    finally
    {
      CrashLog.Note("idle");
      Busy = false;
    }
  }

  private static LineBox Box(ReadLine l, int dx, int dy) =>
    new(l.Recognition.Text, l.Recognition.Confidence, new Rect(l.Left + dx, l.Top + dy, l.Right - l.Left, l.Bottom - l.Top));

  public List<int> CheckPages => Lines.Count == 0 ? [] : [0];
  public int Left(int page) => Lines.Count(l => l.Unsure);
  public List<(int Id, LineBox Line)> CheckLines(int page) => Lines.Select((l, i) => (i, l)).ToList();
  public Task<Bitmap?> PageImage(int page) => Task.FromResult(Image);
  public bool Reading => false;

  public void Correct(int page, int id, string text)
  {
    var old = Lines[id].Text;
    Lines[id] = Lines[id] with { Text = text, Checked = true };
    // the text may hold the user's own changes: replace this line only
    var rows = Text.Split('\n');
    if (rows.Length == Lines.Count)
    {
      rows[id] = text;
      Text = string.Join("\n", rows);
    }
    else if (Text.IndexOf(old, StringComparison.Ordinal) is >= 0 and var at)
    {
      Text = Text[..at] + text + Text[(at + old.Length)..];
    }
    Save();
  }
}

/// <summary>The images read, newest first.</summary>
public static class Documents
{
  public static List<Document> All { get; } = Directory.Exists(Storage.Documents)
    ? Directory.GetDirectories(Storage.Documents).Select(Document.Load).OfType<Document>().OrderByDescending(d => d.Id, StringComparer.Ordinal).ToList()
    : [];

  /// <summary>Off: the images read are deleted when the app closes (and, after a crash, when it starts).</summary>
  public static bool Keep
  {
    get => Storage.Setting("keep_documents") != "false";
    set => Storage.SaveSetting("keep_documents", value ? "true" : "false");
  }

  public static void ForgetUnkept()
  {
    if (!Keep) All.ToList().ForEach(Delete);
  }

  public static void Delete(Document d)
  {
    All.Remove(d);
    try
    {
      Directory.Delete(d.Dir, true);
    }
    catch (IOException)
    {
      // a file still open: it goes the next time
    }
  }

  /// <summary>Folder names of documents and books: the time they were made.</summary>
  public static string NewId() => DateTime.Now.ToString("yyyyMMdd-HHmmss-fff");
}
