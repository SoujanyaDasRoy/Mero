namespace Mero.Core.Music;

/// <summary>Where a song's audio comes from: a fresh stream for a video id (never a stored URL).</summary>
public interface IAudioSource
{
    Task<Stream> Open(string videoId, CancellationToken ct);
}

/// <summary>
/// Songs downloaded once and played from disk, named by video id (CLAUDE.md 5: the key is the id, never a URL).
/// A song is whole or absent: it is written under a temporary name and renamed when complete.
/// ponytail: a song starts after its whole file arrives (about 300 ms for a 3.5 MB song); progressive playback
/// only if long tracks are noticed.
/// </summary>
public sealed class AudioCache(string directory, IAudioSource source, long maxBytes = 1L << 30, string? pinnedDirectory = null, Func<string, string?>? localPath = null)
{
    private readonly SemaphoreSlim _gate = new(1, 1);

    public string PathFor(string videoId) => Path.Combine(directory, SafeName(videoId) + ".m4a");

    public bool Has(string videoId) => localPath?.Invoke(videoId) != null || File.Exists(PathFor(videoId)) || IsPinned(videoId);

    // --- downloads: a kept copy that trimming never touches ---

    private string? PinnedPath(string videoId) => pinnedDirectory == null ? null : Path.Combine(pinnedDirectory, SafeName(videoId) + ".m4a");

    public bool IsPinned(string videoId) => PinnedPath(videoId) is { } p && File.Exists(p);

    /// <summary>Keeps the song for offline play: downloads it if needed, then copies it out of the cache.</summary>
    public async Task Pin(string videoId, CancellationToken ct = default)
    {
        if (pinnedDirectory == null || IsPinned(videoId)) return;
        var from = await Get(videoId, ct);
        Directory.CreateDirectory(pinnedDirectory);
        var to = PinnedPath(videoId)!;
        var temp = to + ".part";
        File.Copy(from, temp, overwrite: true);
        File.Move(temp, to, overwrite: true);
    }

    public void Unpin(string videoId)
    {
        if (PinnedPath(videoId) is { } p) try { File.Delete(p); } catch (IOException) { }
    }

    public async Task<string> Get(string videoId, CancellationToken ct = default)
    {
        if (localPath?.Invoke(videoId) is { } mine) return File.Exists(mine) ? mine : throw new FileNotFoundException("That file is not there any more", mine);
        if (PinnedPath(videoId) is { } kept && File.Exists(kept)) return kept;
        var path = PathFor(videoId);
        if (File.Exists(path))
        {
            File.SetLastAccessTimeUtc(path, DateTime.UtcNow);
            return path;
        }
        await _gate.WaitAsync(ct);
        try
        {
            if (File.Exists(path)) return path;
            Directory.CreateDirectory(directory);
            var temp = path + "." + Guid.NewGuid().ToString("N")[..8] + ".part";
            try
            {
                await using (var net = await source.Open(videoId, ct))
                await using (var file = File.Create(temp))
                    await net.CopyToAsync(file, ct);
                // Some tracks carry an edit list Media Foundation cannot play; see Mp4Fix.
                var bytes = await File.ReadAllBytesAsync(temp, ct);
                var playable = Mp4Fix.StripEditLists(bytes);
                if (!ReferenceEquals(bytes, playable)) await File.WriteAllBytesAsync(temp, playable, ct);
                File.Move(temp, path, overwrite: true);
            }
            catch
            {
                try { File.Delete(temp); } catch (IOException) { }
                throw;
            }
            Trim(path);
            return path;
        }
        finally { _gate.Release(); }
    }

    /// <summary>Deletes the least recently played songs while the folder is over its limit; never the one just fetched.</summary>
    private void Trim(string keep)
    {
        var files = new DirectoryInfo(directory).GetFiles("*.m4a").OrderBy(f => f.LastAccessTimeUtc).ToList();
        var total = files.Sum(f => f.Length);
        foreach (var f in files)
        {
            if (total <= maxBytes) break;
            if (f.FullName == Path.GetFullPath(keep)) continue;
            total -= f.Length;
            try { f.Delete(); } catch (IOException) { }
        }
    }

    private static string SafeName(string id) => new(id.Where(c => char.IsLetterOrDigit(c) || c is '-' or '_').ToArray());
}
