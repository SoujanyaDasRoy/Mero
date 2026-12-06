using YoutubeExplode;
using YoutubeExplode.Videos.Streams;

namespace Mero.Core.Music;

/// <summary>YouTube would not give this song's audio: shown to the person with a Retry, never a silent hang.</summary>
public sealed class ExtractionFailed(string videoId, Exception inner) : Exception($"Couldn't get {videoId} from YouTube", inner)
{
    public string VideoId { get; } = videoId;
}

public sealed record AudioOption(string Container, string Codec, long BitsPerSecond);

/// <summary>Finds a song's audio on YouTube anonymously (YoutubeExplode) and chooses a format the PC can always play.</summary>
public sealed class StreamResolver : IAudioSource
{
    private readonly YoutubeClient _yt = new();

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
        try
        {
            var manifest = await _yt.Videos.Streams.GetManifestAsync(videoId, ct);
            var streams = manifest.GetAudioOnlyStreams().ToList();
            var chosen = ChooseFormat(streams.Select(s => new AudioOption(s.Container.Name, s.AudioCodec, s.Bitrate.BitsPerSecond)));
            if (chosen == null) throw new InvalidOperationException("No AAC stream");
            var info = streams.First(s => s.Container.Name == chosen.Container && s.Bitrate.BitsPerSecond == chosen.BitsPerSecond);
            return await _yt.Videos.Streams.GetAsync(info, ct);
        }
        catch (Exception e) when (e is not OperationCanceledException)
        {
            throw new ExtractionFailed(videoId, e);
        }
    }
}
