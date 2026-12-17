using YoutubeExplode;
using YoutubeExplode.Videos.Streams;

namespace Mero.Core.Music;

/// <summary>YouTube would not give this song's audio: shown to the person with a Retry, never a silent hang.</summary>
public sealed class ExtractionFailed(string videoId, Exception inner) : Exception($"Couldn't get {videoId} from YouTube", inner)
{
    public string VideoId { get; } = videoId;
}

public sealed record AudioOption(string Container, string Codec, long BitsPerSecond);

/// <summary>
/// Finds a song's audio on YouTube anonymously and chooses a format the PC can always play. YouTube refuses some anonymous
/// visitors (a 403 for a song that another gets a moment later), so there are several tries: YoutubeExplode (a second or two) more often than yt-dlp.
/// </summary>
public sealed class StreamResolver(params IAudioSource[] sources) : IAudioSource
{
    private const int Rounds = 2;

    public static StreamResolver Create(string toolsDirectory)
    {
        var quick = new QuickSource();
        return new(quick, quick, quick, new YtDlp(toolsDirectory));
    }

    /// <summary>
    /// The best AAC in an MP4 (Media Foundation always decodes it). Opus/WebM only when <paramref name="allowOpus"/>
    /// and there is no AAC at all. Null when nothing is playable.
    /// </summary>
    public static AudioOption? ChooseFormat(IEnumerable<AudioOption> options, bool allowOpus = false)
    {
        var all = options.ToList();
        var aac = all.Where(o => o.Container.Equals("mp4", StringComparison.OrdinalIgnoreCase)).OrderByDescending(o => o.BitsPerSecond).FirstOrDefault();
        if (aac != null) return aac;
        return allowOpus ? all.OrderByDescending(o => o.BitsPerSecond).FirstOrDefault() : null;
    }

    public async Task<Stream> Open(string videoId, CancellationToken ct)
    {
        Exception? last = null;
        foreach (var source in Enumerable.Repeat(sources, Rounds).SelectMany(x => x))
        {
            try { return await source.Open(videoId, ct); }
            catch (Exception e) when (e is not OperationCanceledException || !ct.IsCancellationRequested) { last = e; }
        }
        throw new ExtractionFailed(videoId, last ?? new InvalidOperationException("No way to fetch songs"));
    }
}

/// <summary>YoutubeExplode. The song is read whole before it is handed over, so a refusal halfway counts as a failure here and the next way is tried.</summary>
public sealed class QuickSource : IAudioSource
{
    /// <summary>Some connections go quiet for a minute or more. Nothing arriving for this long ends the try, and the next one is usually fine.</summary>
    private static readonly TimeSpan Quiet = TimeSpan.FromSeconds(6);

    /// <summary>
    /// Each client is one anonymous visitor to YouTube. One that works goes on working, and one that is refused stays refused, so it
    /// is replaced at once. Keeping a refused one for the life of the app is what stopped all new songs on 2026-12-17.
    /// </summary>
    private YoutubeClient _yt = new();

    public async Task<Stream> Open(string videoId, CancellationToken ct)
    {
        var yt = _yt;
        try { return await OpenAs(yt, videoId, ct); }
        catch when (!ct.IsCancellationRequested)
        {
            Interlocked.CompareExchange(ref _yt, new YoutubeClient(), yt);
            throw;
        }
    }

    private static async Task<Stream> OpenAs(YoutubeClient yt, string videoId, CancellationToken ct)
    {
        using var stall = CancellationTokenSource.CreateLinkedTokenSource(ct);
        stall.CancelAfter(Quiet);
        var manifest = await yt.Videos.Streams.GetManifestAsync(videoId, stall.Token);
        var streams = manifest.GetAudioOnlyStreams().ToList();
        var chosen = StreamResolver.ChooseFormat(streams.Select(s => new AudioOption(s.Container.Name, s.AudioCodec, s.Bitrate.BitsPerSecond)));
        if (chosen == null) throw new InvalidOperationException("No AAC stream");
        var info = streams.First(s => s.Container.Name == chosen.Container && s.Bitrate.BitsPerSecond == chosen.BitsPerSecond);
        // a file, not memory: an hour-long mix is tens of megabytes
        var whole = new FileStream(Path.Combine(Path.GetTempPath(), $"mero-{Guid.NewGuid():N}.m4a"), FileMode.CreateNew, FileAccess.ReadWrite, FileShare.None, 1 << 16, FileOptions.Asynchronous | FileOptions.DeleteOnClose);
        try
        {
            stall.CancelAfter(Quiet);
            await using var net = await yt.Videos.Streams.GetAsync(info, stall.Token);
            var buffer = new byte[1 << 16];
            for (int n; (n = await net.ReadAsync(buffer, stall.Token)) > 0; stall.CancelAfter(Quiet)) await whole.WriteAsync(buffer.AsMemory(0, n), ct);
            whole.Position = 0;
            return whole;
        }
        catch { await whole.DisposeAsync(); throw; }
    }
}
