using System.Diagnostics;
using System.Security.Cryptography;
using System.Text.RegularExpressions;

namespace Mero.Core.Music;

/// <summary>
/// Fetches a song with yt-dlp, for when YouTube refuses the quicker way (the phone does the same). The official yt-dlp.exe is
/// fetched on first need, checked against its published SHA-256, and updates itself when a song fails: YouTube changes more
/// often than Mero ships. Always anonymous: no cookies, no account, none of the person's own yt-dlp settings.
/// </summary>
public sealed partial class YtDlp(string toolsDirectory) : IAudioSource
{
    private const string Release = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/";
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(5) };
    private static readonly TimeSpan UpdateEvery = TimeSpan.FromHours(6);
    private readonly SemaphoreSlim _setup = new(1, 1);
    private DateTime _updated = DateTime.MinValue;

    private string Exe => Path.Combine(toolsDirectory, "yt-dlp.exe");

    /// <summary>The id goes on a command line, so only the exact shape of a YouTube id is let through.</summary>
    public static bool IsVideoId(string id) => VideoId().IsMatch(id);

    [GeneratedRegex(@"\A[A-Za-z0-9_-]{11}\z")] private static partial Regex VideoId();

    public async Task<Stream> Open(string videoId, CancellationToken ct)
    {
        if (!IsVideoId(videoId)) throw new ArgumentException("Not a YouTube video id", nameof(videoId));
        await Ensure(ct);
        var file = Path.Combine(Path.GetTempPath(), $"mero-{Guid.NewGuid():N}.m4a");
        try
        {
            // ".part" files and ffmpeg fix-ups off: the file is whole when yt-dlp exits 0, and the same on every PC
            string[] args = ["--ignore-config", "--no-playlist", "--no-part", "--fixup", "never", "--quiet", "--no-warnings",
                "-f", "bestaudio[ext=m4a]", "-o", file, "--", "https://music.youtube.com/watch?v=" + videoId];
            var (code, error) = await Run(args, ct);
            if (code != 0 && await Update(ct)) (code, error) = await Run(args, ct);
            if (code != 0) throw new InvalidOperationException("yt-dlp: " + error.Trim());
            return new FileStream(file, FileMode.Open, FileAccess.Read, FileShare.Read, 1 << 16, FileOptions.Asynchronous | FileOptions.DeleteOnClose);
        }
        catch
        {
            try { File.Delete(file); } catch (IOException) { }
            throw;
        }
    }

    private async Task Ensure(CancellationToken ct)
    {
        if (File.Exists(Exe)) return;
        await _setup.WaitAsync(ct);
        try
        {
            if (File.Exists(Exe)) return;
            Directory.CreateDirectory(toolsDirectory);
            var bytes = await Http.GetByteArrayAsync(Release + "yt-dlp.exe", ct);
            var sums = await Http.GetStringAsync(Release + "SHA2-256SUMS", ct);
            var want = sums.Split('\n').Select(l => l.Split(' ', StringSplitOptions.RemoveEmptyEntries)).FirstOrDefault(p => p.Length == 2 && p[1].Trim() == "yt-dlp.exe")?[0];
            if (!Convert.ToHexString(SHA256.HashData(bytes)).Equals(want, StringComparison.OrdinalIgnoreCase)) throw new InvalidOperationException("yt-dlp.exe did not match its checksum");
            await File.WriteAllBytesAsync(Exe + ".new", bytes, ct);
            File.Move(Exe + ".new", Exe, overwrite: true);
            _updated = DateTime.UtcNow;
        }
        finally { _setup.Release(); }
    }

    /// <summary>True when yt-dlp was checked for an update just now, so the song is worth one more try.</summary>
    private async Task<bool> Update(CancellationToken ct)
    {
        if (DateTime.UtcNow - _updated < UpdateEvery) return false;
        _updated = DateTime.UtcNow;
        return (await Run(["--ignore-config", "-U"], ct)).Code == 0;
    }

    private async Task<(int Code, string Error)> Run(string[] args, CancellationToken ct)
    {
        using var p = new Process { StartInfo = new ProcessStartInfo(Exe, args) { CreateNoWindow = true, UseShellExecute = false, RedirectStandardError = true, RedirectStandardOutput = true } };
        p.Start();
        try
        {
            var error = p.StandardError.ReadToEndAsync(ct);
            await p.StandardOutput.ReadToEndAsync(ct);
            await p.WaitForExitAsync(ct);
            return (p.ExitCode, await error);
        }
        catch (OperationCanceledException)
        {
            try { p.Kill(entireProcessTree: true); await p.WaitForExitAsync(CancellationToken.None); } catch (InvalidOperationException) { }
            throw;
        }
    }
}
