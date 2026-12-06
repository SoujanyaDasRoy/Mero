using Mero.Core.Sync;

namespace Mero.App;

/// <summary>Playlist covers as small JPEG files next to the library.</summary>
public sealed class FileCovers(string directory) : ICoverStore
{
    private const int MaxBytes = 190_000;

    public byte[]? ForUpload(string? path)
    {
        if (path == null || !File.Exists(path)) return null;
        var info = new FileInfo(path);
        return info.Length <= MaxBytes ? File.ReadAllBytes(path) : null; // ponytail: bigger pictures are left out until the PC can make covers
    }

    // A new file name each time, so the picture on screen never keeps showing the old one from the image cache.
    public string? Save(string playlistId, byte[] jpeg)
    {
        Directory.CreateDirectory(directory);
        Delete(playlistId);
        var path = Path.Combine(directory, $"{Safe(playlistId)}-{DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()}.jpg");
        File.WriteAllBytes(path, jpeg);
        return path;
    }

    public void Delete(string playlistId)
    {
        if (!Directory.Exists(directory)) return;
        foreach (var f in Directory.EnumerateFiles(directory, Safe(playlistId) + "-*.jpg"))
            try { File.Delete(f); } catch (IOException) { }
    }

    private static string Safe(string id) => string.Concat(id.Select(c => Path.GetInvalidFileNameChars().Contains(c) ? '_' : c));
}
