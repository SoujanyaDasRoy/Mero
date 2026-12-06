using Windows.Graphics.Imaging;
using Windows.Storage.Pickers;
using Windows.Storage.Streams;
using WinRT.Interop;

namespace Mero.App;

/// <summary>Choose a picture for a playlist: cropped square and squeezed under the size sync allows (190 KB).</summary>
public static class CoverPicker
{
    private const int MaxBytes = 190_000;

    /// <summary>The chosen picture as a small square JPEG, or null if the person cancelled or the file is not a picture.</summary>
    public static async Task<byte[]?> Pick()
    {
        var picker = new FileOpenPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(MainWindow.Main));
        foreach (var ext in new[] { ".jpg", ".jpeg", ".png", ".webp", ".bmp" }) picker.FileTypeFilter.Add(ext);
        var file = await picker.PickSingleFileAsync();
        if (file == null) return null;
        try
        {
            using var input = await file.OpenReadAsync();
            var decoder = await BitmapDecoder.CreateAsync(input);
            double w = decoder.OrientedPixelWidth, h = decoder.OrientedPixelHeight;
            foreach (var side in new[] { 1024u, 800u, 600u, 400u, 256u })
            {
                var scale = side / Math.Min(w, h);
                var sw = (uint)Math.Round(w * scale);
                var sh = (uint)Math.Round(h * scale);
                var transform = new BitmapTransform
                {
                    ScaledWidth = sw, ScaledHeight = sh, InterpolationMode = BitmapInterpolationMode.Fant,
                    Bounds = new BitmapBounds { X = (sw - side) / 2, Y = (sh - side) / 2, Width = side, Height = side },
                };
                using var bitmap = await decoder.GetSoftwareBitmapAsync(BitmapPixelFormat.Bgra8, BitmapAlphaMode.Ignore, transform,
                    ExifOrientationMode.RespectExifOrientation, ColorManagementMode.DoNotColorManage);
                foreach (var quality in new[] { 0.9f, 0.8f, 0.65f, 0.5f })
                {
                    var jpeg = await Encode(bitmap, quality);
                    if (jpeg.Length <= MaxBytes) return jpeg;
                }
            }
        }
        catch (Exception e) when (e is System.Runtime.InteropServices.COMException or IOException or ArgumentException) { }
        return null;
    }

    private static async Task<byte[]> Encode(SoftwareBitmap bitmap, float quality)
    {
        using var stream = new InMemoryRandomAccessStream();
        var options = new BitmapPropertySet { ["ImageQuality"] = new BitmapTypedValue(quality, Windows.Foundation.PropertyType.Single) };
        var encoder = await BitmapEncoder.CreateAsync(BitmapEncoder.JpegEncoderId, stream, options);
        encoder.SetSoftwareBitmap(bitmap);
        await encoder.FlushAsync();
        var bytes = new byte[stream.Size];
        stream.Seek(0);
        using var reader = new DataReader(stream);
        await reader.LoadAsync((uint)stream.Size);
        reader.ReadBytes(bytes);
        return bytes;
    }
}
