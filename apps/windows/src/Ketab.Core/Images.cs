using System.Runtime.InteropServices;
using OpenCvSharp;

namespace Ketab.Core;

/// <summary>Moving pixels between OpenCV and plain arrays, and reading image files as the reference does.</summary>
public static class Images
{
  public static Mat FromBytes(byte[] pixels, int height, int width)
  {
    var mat = new Mat(height, width, MatType.CV_8UC1);
    Marshal.Copy(pixels, 0, mat.Data, pixels.Length);
    return mat;
  }

  public static byte[] Bytes(Mat mat)
  {
    using var copy = mat.IsContinuous() ? null : mat.Clone();
    var m = copy ?? mat;
    var output = new byte[m.Rows * m.Cols * m.ElemSize()];
    Marshal.Copy(m.Data, output, 0, output.Length);
    return output;
  }

  public static float[] Floats(Mat mat)
  {
    using var copy = mat.IsContinuous() ? null : mat.Clone();
    var m = copy ?? mat;
    var output = new float[m.Rows * m.Cols];
    Marshal.Copy(m.Data, output, 0, output.Length);
    return output;
  }

  /// <summary>
  /// PIL's <c>convert("L")</c> of an 8-bit BGR or BGRA image: L = (19595 R + 38470 G + 7471 B + 0x8000) >> 16;
  /// alpha is ignored. A one-channel image is returned as it is.
  /// </summary>
  public static Mat ToGray(Mat image)
  {
    if (image.Channels() == 1) return image.Clone();
    var channels = image.Channels();
    var px = Bytes(image);
    var gray = new byte[image.Rows * image.Cols];
    for (var i = 0; i < gray.Length; i++)
    {
      int b = px[i * channels], g = px[i * channels + 1], r = px[i * channels + 2];
      gray[i] = (byte)((19595 * r + 38470 * g + 7471 * b + 0x8000) >> 16);
    }
    return FromBytes(gray, image.Rows, image.Cols);
  }

  /// <summary>
  /// An image file as 8-bit gray, as the reference reads it with PIL. <paramref name="orient"/> turns photos the way
  /// their EXIF orientation says (PIL does not; the tests read the samples without it).
  /// </summary>
  public static Mat ReadGray(string path, bool orient = true)
  {
    var flags = orient ? ImreadModes.Color : ImreadModes.Color | ImreadModes.IgnoreOrientation;
    using var image = Decode(File.ReadAllBytes(path), flags, path);
    return ToGray(image);
  }

  public static Mat ReadGray(byte[] data, bool orient = true)
  {
    var flags = orient ? ImreadModes.Color : ImreadModes.Color | ImreadModes.IgnoreOrientation;
    using var image = Decode(data, flags, "the image");
    return ToGray(image);
  }

  private static Mat Decode(byte[] data, ImreadModes flags, string name)
  {
    var image = Cv2.ImDecode(data, flags);
    if (image.Empty()) throw new InvalidDataException($"{name} is not an image OpenCV can read");
    return image;
  }
}
