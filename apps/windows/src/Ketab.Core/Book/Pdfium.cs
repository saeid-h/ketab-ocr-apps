// SPDX-License-Identifier: Apache-2.0
// Page rendering follows iw4p/ketab-ocr src/ketab_ocr/book/source.py (Apache-2.0, https://github.com/iw4p/ketab-ocr),
// which renders with pypdfium2; here PDFium is called directly (bblanchon/pdfium-binaries, Apache-2.0 / BSD).
// Modified: ported from Python to C#. See NOTICE in the repository root.
using System.Runtime.InteropServices;
using OpenCvSharp;

namespace Ketab.Core.Book;

/// <summary>A PDF opened with PDFium, the engine the reference renders with (through pypdfium2). PDFium is not thread
/// safe: every call goes through one lock.</summary>
public sealed partial class PdfDocument : IDisposable
{
  public const double Dpi = 200.0;
  public const double MaxSide = 2200.0;
  private const int BitmapBgr = 2;  // FPDFBitmap_BGR
  private const int Annotations = 0x01;  // FPDF_ANNOT: pypdfium2 draws annotations by default

  private static readonly object Lock = new();
  private static bool _initialised;

  private readonly FileStream _file;
  private readonly GetBlockFn _getBlock;  // kept alive while PDFium may call it
  private readonly IntPtr _access;
  private IntPtr _doc;

  [UnmanagedFunctionPointer(CallingConvention.Cdecl)]
  private delegate int GetBlockFn(IntPtr param, CULong position, IntPtr buffer, CULong size);

  [StructLayout(LayoutKind.Sequential)]
  private struct FileAccess
  {
    public CULong Length;
    public IntPtr GetBlock;
    public IntPtr Param;
  }

  public PdfDocument(string path)
  {
    _file = new FileStream(path, FileMode.Open, System.IO.FileAccess.Read, FileShare.Read);
    _getBlock = ReadBlock;
    _access = Marshal.AllocHGlobal(Marshal.SizeOf<FileAccess>());
    Marshal.StructureToPtr(new FileAccess
    {
      Length = new CULong((nuint)_file.Length), GetBlock = Marshal.GetFunctionPointerForDelegate(_getBlock), Param = IntPtr.Zero,
    }, _access, false);
    lock (Lock)
    {
      if (!_initialised)
      {
        FPDF_InitLibrary();
        _initialised = true;
      }
      _doc = FPDF_LoadCustomDocument(_access, null);
      if (_doc == IntPtr.Zero)
      {
        var error = FPDF_GetLastError();
        Dispose();
        throw new InvalidDataException(error == 4 ? "the PDF has a password" : $"not a PDF PDFium can read (error {error})");
      }
      PageCount = FPDF_GetPageCount(_doc);
    }
  }

  public int PageCount { get; }

  private int ReadBlock(IntPtr param, CULong position, IntPtr buffer, CULong size)
  {
    try
    {
      var n = (int)size.Value;
      var data = new byte[n];
      _file.Position = (long)position.Value;
      _file.ReadExactly(data, 0, n);
      Marshal.Copy(data, 0, buffer, n);
      return 1;
    }
    catch (Exception)
    {
      return 0;
    }
  }

  /// <summary>The page's size in PDF points.</summary>
  public (double Width, double Height) PageSize(int index)
  {
    lock (Lock)
    {
      var page = FPDF_LoadPage(_doc, index);
      if (page == IntPtr.Zero) throw new InvalidDataException($"page {index + 1} can't be read");
      try
      {
        return (FPDF_GetPageWidthF(page), FPDF_GetPageHeightF(page));
      }
      finally
      {
        FPDF_ClosePage(page);
      }
    }
  }

  /// <summary>Pixels per PDF point for a page of this size (points): 200 dpi, the long side at most 2200 pixels.</summary>
  public static double Scale(double width, double height) => Math.Min(Dpi / 72, MaxSide / Math.Max(width, height));

  /// <summary>
  /// The page as pypdfium2 renders it for ketab-ocr (<c>page.render(scale=scale)</c>): a BGR image of
  /// ceil(size x scale) pixels, filled white, the page stretched over it, annotations drawn. With the scale.
  /// </summary>
  public (Mat Image, double Scale) Render(int index)
  {
    lock (Lock)
    {
      var page = FPDF_LoadPage(_doc, index);
      if (page == IntPtr.Zero) throw new InvalidDataException($"page {index + 1} can't be read");
      try
      {
        double w = FPDF_GetPageWidthF(page), h = FPDF_GetPageHeightF(page);
        var scale = Scale(w, h);
        var bw = (int)Math.Ceiling(w * scale);
        var bh = (int)Math.Ceiling(h * scale);
        var bitmap = FPDFBitmap_CreateEx(bw, bh, BitmapBgr, IntPtr.Zero, 0);
        if (bitmap == IntPtr.Zero) throw new OutOfMemoryException($"no memory for a {bw}x{bh} page");
        try
        {
          FPDFBitmap_FillRect(bitmap, 0, 0, bw, bh, 0xFFFFFFFF);
          FPDF_RenderPageBitmap(bitmap, page, 0, 0, bw, bh, 0, Annotations);
          var stride = FPDFBitmap_GetStride(bitmap);
          using var view = Mat.FromPixelData(bh, bw, MatType.CV_8UC3, FPDFBitmap_GetBuffer(bitmap), stride);
          return (view.Clone(), scale);
        }
        finally
        {
          FPDFBitmap_Destroy(bitmap);
        }
      }
      finally
      {
        FPDF_ClosePage(page);
      }
    }
  }

  public void Dispose()
  {
    lock (Lock)
    {
      if (_doc != IntPtr.Zero) FPDF_CloseDocument(_doc);
      _doc = IntPtr.Zero;
    }
    Marshal.FreeHGlobal(_access);
    _file.Dispose();
  }

  /// <summary>"1-5,8,10-12" -> [1, 2, 3, 4, 5, 8, 10, 11, 12] (1-based); null when the text is not a page range.</summary>
  public static List<int>? ParseRange(string spec)
  {
    var output = new List<int>();
    foreach (var raw in spec.Split([',', '،']))
    {
      var part = Geo.ToAscii(raw.Trim());
      if (part.Length == 0) continue;
      var bounds = part.Split('-').Select(s => s.Trim()).ToArray();
      if (bounds.Length > 2 || !int.TryParse(bounds[0], out var a)) return null;
      var b = a;
      if (bounds.Length == 2 && !int.TryParse(bounds[1], out b)) return null;
      if (a < 1 || b < a) return null;
      output.AddRange(Enumerable.Range(a, b - a + 1));
    }
    return output.Count > 0 ? output : null;
  }

  private const string Lib = "pdfium";

  [LibraryImport(Lib)] private static partial void FPDF_InitLibrary();
  [LibraryImport(Lib)] private static partial IntPtr FPDF_LoadCustomDocument(IntPtr access, [MarshalAs(UnmanagedType.LPUTF8Str)] string? password);
  [LibraryImport(Lib)] private static partial uint FPDF_GetLastError();
  [LibraryImport(Lib)] private static partial int FPDF_GetPageCount(IntPtr doc);
  [LibraryImport(Lib)] private static partial IntPtr FPDF_LoadPage(IntPtr doc, int index);
  [LibraryImport(Lib)] private static partial float FPDF_GetPageWidthF(IntPtr page);
  [LibraryImport(Lib)] private static partial float FPDF_GetPageHeightF(IntPtr page);
  [LibraryImport(Lib)] private static partial void FPDF_ClosePage(IntPtr page);
  [LibraryImport(Lib)] private static partial void FPDF_CloseDocument(IntPtr doc);
  [LibraryImport(Lib)] private static partial IntPtr FPDFBitmap_CreateEx(int width, int height, int format, IntPtr firstScan, int stride);
  [LibraryImport(Lib)] private static partial int FPDFBitmap_FillRect(IntPtr bitmap, int left, int top, int width, int height, uint color);
  [LibraryImport(Lib)] private static partial void FPDF_RenderPageBitmap(IntPtr bitmap, IntPtr page, int x, int y, int w, int h, int rotate, int flags);
  [LibraryImport(Lib)] private static partial IntPtr FPDFBitmap_GetBuffer(IntPtr bitmap);
  [LibraryImport(Lib)] private static partial int FPDFBitmap_GetStride(IntPtr bitmap);
  [LibraryImport(Lib)] private static partial void FPDFBitmap_Destroy(IntPtr bitmap);
}
