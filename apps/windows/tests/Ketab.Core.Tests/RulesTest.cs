using Ketab.Core.Book;

namespace Ketab.Core.Tests;

/// <summary>The reading order of side-by-side lines: ketab-ocr 1.8.1's own cases (tests/book/test_rules.py).</summary>
public class RulesTest
{
  private static List<int> Order(double[][] boxes, string[] texts, params int[] code) =>
    Rules.Run(boxes, texts, 1000, 1400, code.ToDictionary(i => i, _ => Role.Code), []).Order;

  [Fact]
  public void HalvesOnOneRowReadRightFirst()
  {
    double[][] boxes =
    [
      [100, 100, 900, 124], [550, 151, 850, 175], [150, 150, 450, 174], [100, 200, 900, 224],
    ];
    string[] texts = ["سطر اول نثر", "نیمهٔ راست", "نیمهٔ چپ", "سطر بعد"];
    Assert.Equal([0, 1, 2, 3], Order(boxes, texts));
  }

  [Fact]
  public void TwoColumnsUnderASpanningLine()
  {
    double[][] boxes =
    [
      [100, 100, 900, 124], [550, 151, 900, 175], [100, 150, 450, 174], [550, 201, 900, 225],
      [100, 200, 450, 224], [550, 251, 900, 275], [100, 250, 450, 274], [550, 301, 900, 325],
      [100, 300, 450, 324], [550, 351, 900, 375], [100, 350, 450, 374], [550, 401, 900, 425],
      [100, 400, 450, 424], [550, 451, 900, 475], [100, 450, 450, 474],
    ];
    string[] texts = ["عنوان سرتاسری", "این کتاب", "در سال", "چاپ شد و", "به دست", "خوانندگان", "رسید که", "و بعد", "از آن", "نیز", "بارها", "دوباره", "به چاپ", "رسید تا", "امروز"];
    Assert.Equal([0, 1, 3, 5, 7, 9, 11, 13, 2, 4, 6, 8, 10, 12, 14], Order(boxes, texts));
  }

  [Fact]
  public void CodeKeepsItsOrder()
  {
    double[][] boxes =
    [
      [100, 100, 900, 124], [100, 150, 400, 174], [600, 151, 900, 175], [100, 200, 900, 224],
    ];
    string[] texts = ["سطر اول نثر", "x = load(path)", "# cached", "سطر بعد"];
    Assert.Equal([0, 1, 2, 3], Order(boxes, texts, 1, 2));
  }

  [Fact]
  public void LatinRowKeepsItsOrder()
  {
    double[][] boxes =
    [
      [100, 100, 900, 124], [100, 150, 400, 174], [600, 151, 900, 175], [100, 200, 900, 224],
    ];
    string[] texts = ["سطر اول نثر", "Golestan,", "Saadi", "سطر بعد"];
    Assert.Equal([0, 1, 2, 3], Order(boxes, texts));
  }

  [Fact]
  public void LabelBesideAFormula()
  {
    double[][] boxes =
    [
      [100, 100, 900, 124], [100, 150, 400, 174], [600, 151, 900, 175], [100, 200, 900, 224],
    ];
    string[] texts = ["سطر اول نثر", "2*2 = 4", "مثال :", "سطر بعد"];
    Assert.Equal([0, 2, 1, 3], Order(boxes, texts));
  }

  [Fact]
  public void EquationNumber()
  {
    double[][] boxes =
    [
      [100, 100, 900, 124], [100, 150, 400, 174], [600, 151, 900, 175], [100, 200, 900, 224],
    ];
    string[] texts = ["سطر اول نثر", "E = mc2", "(۵-۳)", "سطر بعد"];
    Assert.Equal([0, 2, 1, 3], Order(boxes, texts));
  }
}
