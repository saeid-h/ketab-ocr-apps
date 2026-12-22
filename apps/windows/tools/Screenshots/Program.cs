using System.Diagnostics;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Media;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Ketab.App;
using Ketab.Core.Book;

// The manual's screenshots, English and Farsi: the real window, rendered headless with Skia, walked through its steps
// like a user would (so it is also a test of the flow: a step that does not come fails the run). Book mode needs the book
// models: they are downloaded (or installed from KETAB_PACK, a pack zip) into a scratch data folder, so nothing of the
// user's own settings, models or books is touched. One language per empty data folder:
//   KETAB_OCR_DATA=<empty folder> dotnet run --project apps/windows/tools/Screenshots -- en   (then fa)
// `-- demo en fa` makes the manual's demo GIF instead (images/<lang>/demo.gif; needs ffmpeg).
var repo = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "../../../../../../.."));
var output = Environment.GetEnvironmentVariable("KETAB_SHOTS") ?? Path.Combine(repo, "docs/manuals/windows/images");
var data = Environment.GetEnvironmentVariable("KETAB_OCR_DATA")
  ?? throw new InvalidOperationException("set KETAB_OCR_DATA to a scratch folder");
Console.WriteLine($"repo {repo}, data {data}");

AppBuilder.Configure<App>()
  .UseSkia()
  .UseHeadless(new AvaloniaHeadlessPlatformOptions { UseHeadlessDrawing = false })
  .With(new FontManagerOptions { DefaultFamilyName = "avares://KetabOCR/Assets#Vazirmatn" })
  .SetupWithoutStarting();

void Pump(int ms = 50)
{
  Dispatcher.UIThread.RunJobs();
  Thread.Sleep(ms);
  Dispatcher.UIThread.RunJobs();
}

void Wait(Func<bool> done, int seconds = 600)
{
  var timer = Stopwatch.StartNew();
  while (!done())
  {
    if (timer.Elapsed.TotalSeconds > seconds) throw new TimeoutException("the app did not get there in time");
    Pump(100);
  }
  Pump();
}

// the tool runs on the UI thread: wait for a task by running the UI's jobs (an await would go on elsewhere)
void Finish(Task task)
{
  Wait(() => task.IsCompleted);
  task.GetAwaiter().GetResult();
}

void Check(bool ok, string what)
{
  if (!ok) throw new InvalidOperationException("not as expected: " + what);
}

void Shot(Window window, string lang, string name)
{
  Pump(200);
  window.UpdateLayout();
  Pump();
  var frame = window.CaptureRenderedFrame() ?? throw new InvalidOperationException("no frame");
  Directory.CreateDirectory(Path.Combine(output, lang));
  frame.Save(Path.Combine(output, lang, name + ".png"));
  Console.WriteLine($"{lang}/{name}.png");
}

T Find<T>(Control root, Func<T, bool>? where = null) where T : Control
{
  (root as Window)?.UpdateLayout();  // a view just shown has its controls only then
  return root.GetVisualDescendants().OfType<T>().First(c => where == null || where(c));
}

Button ButtonOf(Control root, string text) => Find<Button>(root, b => b.Content as string == text);

void Click(Control root, string text)
{
  var b = ButtonOf(root, text);
  Check(b.IsEffectivelyEnabled, $"\"{text}\" can be clicked");
  b.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
  Pump();
}

MainWindow NewWindow()
{
  var w = new MainWindow { Width = 1280, Height = 820 };
  w.Show();
  Pump(200);
  return w;
}

void Press(Window w, Key key, PhysicalKey physical)
{
  w.KeyPress(key, RawInputModifiers.None, physical, null);
  w.KeyRelease(key, RawInputModifiers.None, physical, null);
  Pump();
}

var worn = Path.Combine(repo, "samples/pages/golestan_worn.png");

if (args.Length > 0 && args[0] == "demo")
{
  foreach (var lang in args.Length > 1 ? args[1..] : ["en", "fa"])
  {
    S.Fa = lang == "fa";
    var frames = Directory.CreateTempSubdirectory("ketab-demo").FullName;
    var count = 0;
    var w = NewWindow();
    void Record(double seconds, Func<bool>? until = null)
    {
      var timer = Stopwatch.StartNew();
      while (until == null ? timer.Elapsed.TotalSeconds < seconds : !until())
      {
        Pump(100);
        w.UpdateLayout();
        w.CaptureRenderedFrame()!.Save(Path.Combine(frames, $"{count++:D5}.png"));
      }
    }
    Record(1);
    w.OpenImage(File.ReadAllBytes(worn), S.Fa ? "گلستان" : "Golestan");
    Record(1.2);
    Click(w, S.T("read_page"));
    Record(0, () => w.Step == Step.Check);
    Record(2);
    foreach (var right in new[] { "گناه فاحش ندرد و وظیفهٔ روزی به خطای منکر نبرد.", "دوستان را کجا کنی محروم" })  // as the book has them
    {
      Press(w, Key.Tab, PhysicalKey.Tab);
      Record(0.5);
      Find<TextBox>(w).Text = right;
      Record(1.5);
      Press(w, Key.Enter, PhysicalKey.Enter);
      Record(0.8);
    }
    Click(w, S.T("to_export"));
    Record(2);
    w.Close();
    var gif = Path.Combine(output, lang, "demo.gif");
    Directory.CreateDirectory(Path.GetDirectoryName(gif)!);
    const string scale = "fps=10,scale='min(900,iw)':-1:flags=lanczos";
    var pattern = Path.Combine(frames, "%05d.png");
    var palette = Path.Combine(frames, "palette.png");
    foreach (var ffmpeg in new[]
    {
      $"-v error -y -framerate 10 -i \"{pattern}\" -vf \"{scale},palettegen=stats_mode=diff\" \"{palette}\"",
      $"-v error -y -framerate 10 -i \"{pattern}\" -i \"{palette}\" -lavfi \"{scale} [x]; [x][1:v] paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle\" \"{gif}\"",
    })
    {
      using var p = Process.Start("ffmpeg", ffmpeg)!;
      p.WaitForExit();
      if (p.ExitCode != 0) throw new InvalidOperationException("ffmpeg failed");
    }
    Console.WriteLine($"{gif}: {count} frames, {new FileInfo(gif).Length / 1024} KB");
  }
  return;
}

var pack = ModelPack.Instance;
foreach (var lang in args.Length > 0 ? args : ["en", "fa"])
{
  S.Fa = lang == "fa";
  var w = NewWindow();

  // a photo: Read, Check, Export
  w.OpenImage(File.ReadAllBytes(worn), S.Fa ? "گلستان" : "Golestan");
  var document = (Document)w.Item!;
  Check(w.Step == Step.Read, "an image opens at Read");
  Find<PageView>(w).Select(new Rect(150, 320, 1250, 420));
  Shot(w, lang, "02-read");
  Click(w, S.T("read_page"));
  Wait(() => !document.Busy && w.Step != Step.Read);
  Check(w.Step == Step.Check, "unsure lines go to Check");
  Shot(w, lang, "03-check");
  var unsure = document.Left(0);
  Press(w, Key.Tab, PhysicalKey.Tab);  // Tab edits, Enter keeps
  var field = Find<TextBox>(w);
  Check(field.IsFocused, "Tab goes to the text");
  var id = document.Lines.FindIndex(l => l.Unsure);
  field.Text = "نوشتهٔ درست";
  Press(w, Key.Enter, PhysicalKey.Enter);
  Check(document.Lines[id] is { Text: "نوشتهٔ درست", Checked: true } && document.Text.Contains("نوشتهٔ درست"), "the correction is kept, in the text too");
  Check(document.Left(0) == unsure - 1, "one line fewer to check");
  var again = Document.Load(document.Dir)!;
  Check(again.Lines[id].Checked && again.Text == document.Text, "the correction is saved");
  while (document.Left(0) > 0) Press(w, Key.Enter, PhysicalKey.Enter);
  Finish(document.Read(null));  // as read, for the picture
  w.Go(Step.Export);
  Shot(w, lang, "04-export");

  // a book: what to read, the models, Read, Check, Export
  Finish(w.OpenFile(Path.Combine(repo, "samples/book/golestan_worn.pdf")));
  Find<TextBox>(w).Text = S.Fa ? "گلستان" : "Golestan";
  Pump(1500);
  if (pack.State != ModelPack.Status.Ready)
  {
    Shot(w, lang, "05-pdf");
    var zip = Environment.GetEnvironmentVariable("KETAB_PACK");
    if (zip != null) pack.InstallFile(zip);
    else pack.Download();
    Wait(() => pack.State != ModelPack.Status.Downloading, 1800);
    Check(pack.State == ModelPack.Status.Ready, $"model pack: {pack.State} {pack.Error}");
    Pump(300);
  }
  Click(w, S.T("pdf_start"));
  var book = (Conversion)w.Item!;
  ICheckable check = book;
  Wait(() => book.State is Conversion.Status.Failed or Conversion.Status.Read || book.Done >= 4 && check.LeftInAll > 0, 1800);
  Check(w.Available(Step.Check), "a book being read can be checked");
  Shot(w, lang, "06-book-read");
  Wait(() => book.State is Conversion.Status.Failed or Conversion.Status.Read, 1800);
  Check(book.State == Conversion.Status.Read, "the book is read");
  Check(check.LeftInAll > 0, "the book has lines to check");
  w.Go(Step.Check);
  Pump(1500);
  Shot(w, lang, "07-book-check");
  Press(w, Key.Tab, PhysicalKey.Tab);
  var page = check.CheckPages.First(p => check.Left(p) > 0);
  Find<TextBox>(w).Text = "سطرِ بازخوانده";
  Press(w, Key.Enter, PhysicalKey.Enter);
  Check(check.CheckLines(page).Any(l => l.Line.Text == "سطرِ بازخوانده"), "the correction is in the book");
  w.Go(Step.Export);
  Finish(book.Write(new HashSet<BookFormat> { BookFormat.Docx, BookFormat.Epub, BookFormat.Pdf, BookFormat.Text }));
  Check(!book.WriteFailed && book.Files.Count == 4, "the files are made");
  Check(File.ReadAllText(Path.Combine(book.Output, "book.txt")).Contains("سطرِ بازخوانده"), "the correction is in the files");
  Shot(w, lang, "08-book-export");

  // what is unfinished and finished, on the first screen
  Finish(w.OpenFile(Path.Combine(repo, "samples/pages/golestan_p3.png")));
  Click(w, S.T("read_page"));
  var clean = (Document)w.Item!;
  Wait(() => !clean.Busy && w.Step != Step.Read);
  w.Home();
  Shot(w, lang, "01-home");
  AppUpdate.Found = new Ketab.Core.AppUpdate("9.9.9", "release-x", "KetabOCR.exe", 88_000_000, new string('0', 64),
    new Dictionary<string, string> { ["en"] = "Example news.", ["fa"] = "نمونهٔ خبر." });
  w.Home();
  Check(ButtonOf(w, S.T("app_get")) != null, "a new version is offered on the first screen");
  if (Environment.GetEnvironmentVariable("KETAB_SHOTS") != null) Shot(w, lang, "x-offer");
  Click(w, S.T("app_later"));

  w.Settings();
  Shot(w, lang, "09-settings");
  Palette.Apply("dark");
  w.Open(book);
  w.Go(Step.Check);
  Pump(1500);
  Shot(w, lang, "11-dark");
  Palette.Apply("light");
  w.Close();
}
