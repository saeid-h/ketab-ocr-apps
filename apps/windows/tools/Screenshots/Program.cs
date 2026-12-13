using System.Diagnostics;
using System.Reflection;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Headless;
using Avalonia.Interactivity;
using Avalonia.Media;
using Avalonia.Threading;
using Avalonia.VisualTree;
using Ketab.App;

// The manual's screenshots, English and Farsi: the real window, rendered headless with Skia. Book mode needs the book
// models: they are downloaded (or installed from KETAB_PACK, a pack zip) into a scratch data folder, so nothing of the
// user's own settings, models or books is touched. One language per empty data folder, to show the models download:
//   KETAB_OCR_DATA=<empty folder> dotnet run --project apps/windows/tools/Screenshots -- en   (then fa)
var repo = Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "../../../../../../.."));
var output = Path.Combine(repo, "docs/manuals/windows/images");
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
void Finish(Task task) => Wait(() => task.IsCompleted);

void Shot(Window window, string lang, string name)
{
  Pump();
  window.UpdateLayout();
  Pump();
  var frame = window.CaptureRenderedFrame() ?? throw new InvalidOperationException("no frame");
  Directory.CreateDirectory(Path.Combine(output, lang));
  frame.Save(Path.Combine(output, lang, name + ".png"));
  Console.WriteLine($"{lang}/{name}.png");
}

T Find<T>(Control root, Func<T, bool>? where = null) where T : Control =>
  root.GetVisualDescendants().OfType<T>().First(c => where == null || where(c));

Button ButtonOf(Control root, string key) => Find<Button>(root, b => b.Content as string == S.T(key));

void Click(Button b) => b.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));

TabControl Tabs(Window w) => Find<TabControl>(w);

MainWindow NewWindow()
{
  var w = new MainWindow { Width = 1280, Height = 820 };
  w.Show();
  Pump(200);
  return w;
}

// `-- demo en fa`: the manual's demo GIF instead (images/<lang>/demo.gif): open a page of the test book, select a
// paragraph, read it, read the whole page. Frames go to a scratch folder; ffmpeg makes the GIF.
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
    var read = Find<ReadView>(w);
    Record(1);
    Finish(read.Open(Path.Combine(repo, "samples/pages/golestan_p3.png")));
    Record(1);
    var page = Find<PageView>(w);
    for (var k = 1; k <= 10; k++)  // the first paragraph, dragged open from its top-right corner
    {
      page.Select(new Rect(78 + 1010 - 101 * k, 235, 101 * k, 33 * k));
      Record(0.1);
    }
    Record(0.5);
    Click(ButtonOf(w, "read_selection"));
    Record(0, () => page.Lines.Count > 0);
    Record(2);
    Click(ButtonOf(w, "read_page"));
    Record(0, () => page.Lines.Count > 10);
    Record(3);
    w.Close();
    var gif = Path.Combine(output, lang, "demo.gif");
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
  Shot(w, lang, "01-home");

  // Read: a paragraph selected on a page of the test book (Golestan), then read
  var read = Find<ReadView>(w);
  Finish(read.Open(Path.Combine(repo, "samples/pages/golestan_p3.png")));
  Pump(300);
  var page = Find<PageView>(w);
  page.Select(new Rect(78, 235, 1010, 330));
  Shot(w, lang, "02-select");
  Click(ButtonOf(w, "read_selection"));
  Wait(() => page.Lines.Count > 0);
  Shot(w, lang, "03-result");
  Click(ButtonOf(w, "read_page"));
  Wait(() => page.Lines.Count > 10);
  Shot(w, lang, "04-page");

  // a PDF page
  Finish(read.Open(Path.Combine(repo, "samples/book/test_book.pdf")));
  Wait(() => page.Bitmap != null && page.Lines.Count == 0);
  Find<NumericUpDown>(w).Value = 5;
  Pump(1500);
  Click(ButtonOf(w, "read_page"));
  Wait(() => page.Lines.Count > 0);
  Shot(w, lang, "05-pdf");

  // Books: the models
  Tabs(w).SelectedIndex = 1;
  Pump(300);
  if (pack.State != ModelPack.Status.Ready)
  {
    Shot(w, lang, "06-models");
    var zip = Environment.GetEnvironmentVariable("KETAB_PACK");
    if (zip != null) pack.InstallFile(zip);
    else pack.Download();
    Wait(() => pack.State == ModelPack.Status.Downloading && pack.Done > pack.Total / 4 || pack.State != ModelPack.Status.Downloading);
    Shot(w, lang, "07-download");
    Wait(() => pack.State != ModelPack.Status.Downloading, 1800);
    if (pack.State != ModelPack.Status.Ready) throw new InvalidOperationException($"model pack: {pack.State} {pack.Error}");
    Console.WriteLine("book models installed");
  }
  else
  {
    Console.WriteLine("the book models are already installed in the data folder: no 06-models, 07-download");
  }
  Pump(300);

  // a new conversion: the setup form
  var books = Find<BooksView>(w);
  var pdf = Path.Combine(repo, "samples/book/test_book.pdf");
  typeof(BooksView).GetMethod("Setup", BindingFlags.NonPublic | BindingFlags.Instance)!.Invoke(books, [pdf, 6]);
  Pump(300);
  Find<TextBox>(books).Text = S.Fa ? "گلستان" : "Golestan";
  Shot(w, lang, "08-setup");
  Click(ButtonOf(books, "book_start"));
  var conversion = Conversions.Instance.All[0];
  Wait(() => conversion.Done >= 2);
  Shot(w, lang, "09-running");
  Wait(() => conversion.State is Conversion.Status.Done or Conversion.Status.Failed, 1800);
  Pump(300);
  Shot(w, lang, "10-done");

  // Help and about
  Tabs(w).SelectedIndex = 2;
  Pump(300);
  Shot(w, lang, "11-help");
  var about = Find<AboutView>(w);
  Pump(300);
  about.ScrollToEnd();
  Pump(300);
  Shot(w, lang, "12-about");
  w.Close();
}
