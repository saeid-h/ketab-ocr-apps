using System.Diagnostics;
using System.Text;
using System.Text.Json.Nodes;
using Ketab.Core.Book;
using Xunit.Abstractions;
using static Ketab.Core.Book.Geo;

namespace Ketab.Core.Tests.Book;

/// <summary>
/// Book mode against the Python reference (samples/expected/book, written by `uv run scripts/make_golden.py`): every
/// page of samples/book/test_book.pdf analysed and compared line by line (found, text, role, reading order), then the
/// Markdown of the whole book. The same test as the Android port's BookGoldenTest.
/// </summary>
public class BookGoldenTest(ITestOutputHelper output)
{
  private static Page Expected(string name) =>
    Page.FromJson(JsonNode.Parse(File.ReadAllText(Repo.Samples($"expected/book/{name}")))!);

  [Fact]
  public void BookMatchesPython()
  {
    using var models = new BookModels(
      new KetabOcr(Repo.Model("models/v10.onnx"), Repo.Model("book/lines.onnx")),
      new LayoutDetector(Repo.Model("book/layout.onnx")),
      new CoupletModel(Repo.Model("book/couplets.onnx")),
      new EnglishReader(Repo.Model("book/english.onnx")),
      new TableModel(Repo.Model("book/tables.onnx")));
    var dir = Path.Combine(Path.GetTempPath(), "ketab-book-golden-" + Guid.NewGuid().ToString("N"));
    var job = new BookJob(dir, "test_book");
    var report = new StringBuilder();
    int lines = 0, found = 0, sameText = 0, sameRole = 0, orderSteps = 0, sameSteps = 0;
    bool markdownSame;
    using (var pdf = new PdfDocument(Repo.Samples("book/test_book.pdf")))
    {
      var indices = Enumerable.Range(0, pdf.PageCount).ToList();
      foreach (var index in indices)
      {
        var started = Stopwatch.StartNew();
        var page = job.Analyze(models, pdf, index, "samples/book/test_book.pdf");
        var want = Expected($"{page.Name}.json");
        report.Append($"\n{page.Name}: {page.Lines.Count} lines (python {want.Lines.Count}), {started.Elapsed.TotalSeconds:F1} s\n");
        // match each expected line to the found line it overlaps most
        var match = want.Lines.Select(w =>
        {
          if (page.Lines.Count == 0) return (int?)null;
          var best = Enumerable.Range(0, page.Lines.Count).MaxBy(i => Iou(w.Box.D(), page.Lines[i].Box.D()));
          return Iou(w.Box.D(), page.Lines[best].Box.D()) > 0.5 ? best : null;
        }).ToList();
        for (var k = 0; k < want.Lines.Count; k++)
        {
          var w = want.Lines[k];
          lines++;
          if (match[k] is not { } m)
          {
            report.Append($"  missing: {w.Role.Value()} '{w.Text}'\n");
            continue;
          }
          found++;
          var got = page.Lines[m];
          if (got.Text == w.Text) sameText++;
          else report.Append($"  text: '{w.Text}' -> '{got.Text}'\n");
          if (got.Role == w.Role) sameRole++;
          else report.Append($"  role: '{w.Text}' {w.Role.Value()} -> {got.Role.Value()}\n");
        }
        var mapped = want.Order.Select(i => match[i]).OfType<int>().ToList();
        var position = page.Order.Select((i, k) => (i, k)).ToDictionary(x => x.i, x => x.k);
        for (var k = 0; k + 1 < mapped.Count; k++)
        {
          orderSteps++;
          if (position.GetValueOrDefault(mapped[k + 1], -1) == position.GetValueOrDefault(mapped[k], -2) + 1) sameSteps++;
        }
        if (page.Pairs.Count != want.Pairs.Count) report.Append($"  couplets: {want.Pairs.Count} -> {page.Pairs.Count}\n");
        var labels = string.Join(",", page.Assets.Select(a => a.Label));
        var wantLabels = string.Join(",", want.Assets.Select(a => a.Label));
        if (labels != wantLabels) report.Append($"  assets: [{wantLabels}] -> [{labels}]\n");
      }
      var written = job.Write(indices, "گلستان", Enum.GetValues<BookFormat>().ToHashSet(), pdf, Path.Combine(dir, "out"));
      var markdown = File.ReadAllText(written[BookFormat.Markdown]);
      var wantMd = File.ReadAllText(Repo.Samples("expected/book/book.md"));
      var similarity = new SequenceMatcher(wantMd[..Math.Min(4000, wantMd.Length)], markdown[..Math.Min(4000, markdown.Length)]).Ratio();
      report.Append($"\nmarkdown similarity {similarity:F3}; files {string.Join(", ", written.Values.Select(f => $"{Path.GetFileName(f)} {new FileInfo(f).Length}"))}\n");
      markdownSame = markdown == wantMd;
      if (!markdownSame) report.Append($"---- markdown\n{markdown}\n---- expected\n{wantMd}\n");
    }
    report.Insert(0, $"lines {found}/{lines} found, text {sameText}, roles {sameRole}, order steps {sameSteps}/{orderSteps}");
    output.WriteLine(report.ToString());
    Directory.Delete(dir, recursive: true);
    // the same lines, text, roles and order as Python, and the same Markdown; a little room for the reader's text
    Assert.True(found == lines && sameRole == found && sameText >= 0.98 * found && sameSteps == orderSteps && markdownSame, report.ToString());
  }
}
