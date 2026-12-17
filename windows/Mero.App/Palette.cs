using System.Runtime.InteropServices.WindowsRuntime;
using Mero.Core.Music;
using Windows.Graphics.Imaging;
using Windows.Storage.Streams;
using Windows.UI;

namespace Mero.App;

/// <summary>The colour a cover is mostly made of, so a page can pick up the tint of what it is showing.</summary>
public static class Palette
{
    private static readonly HttpClient Http = new();

    /// <summary>Average of a 24x24 copy of the cover, weighted toward saturated mid-tones so black borders and white glare do not win. Null if the picture can't be fetched or read.</summary>
    public static async Task<Color?> Dominant(string? url)
    {
        if (Artwork.At(url, 64) is not { } u) return null;
        try
        {
            var bytes = await Http.GetByteArrayAsync(u);
            using var ms = new InMemoryRandomAccessStream();
            await ms.WriteAsync(bytes.AsBuffer());
            ms.Seek(0);
            var dec = await BitmapDecoder.CreateAsync(ms);
            var data = await dec.GetPixelDataAsync(BitmapPixelFormat.Bgra8, BitmapAlphaMode.Ignore,
                new BitmapTransform { ScaledWidth = 24, ScaledHeight = 24 }, ExifOrientationMode.IgnoreExifOrientation, ColorManagementMode.DoNotColorManage);
            var p = data.DetachPixelData();
            double r = 0, g = 0, b = 0, w = 0;
            for (var i = 0; i + 3 < p.Length; i += 4)
            {
                double pb = p[i], pg = p[i + 1], pr = p[i + 2];
                var max = Math.Max(pr, Math.Max(pg, pb)); var min = Math.Min(pr, Math.Min(pg, pb));
                var sat = max == 0 ? 0 : (max - min) / max;
                var weight = sat * sat + 0.02;
                if (max < 40 || max > 235) weight *= 0.2;
                r += pr * weight; g += pg * weight; b += pb * weight; w += weight;
            }
            return w == 0 ? null : Color.FromArgb(255, (byte)(r / w), (byte)(g / w), (byte)(b / w));
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Runtime.InteropServices.COMException or ArgumentException) { return null; }
    }
}
