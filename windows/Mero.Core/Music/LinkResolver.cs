using Mero.Core.Data;
using YoutubeExplode;

namespace Mero.Core.Music;

/// <summary>Turns a pasted YouTube address into a song. A link reaches anything YouTube can play, not only what YouTube Music lists as a song, so a video with no Music entry is shown under its own title and channel.</summary>
public sealed class LinkResolver(InnerTubeClient yt, YoutubeClient? youtube = null)
{
    private readonly YoutubeClient _youtube = youtube ?? new YoutubeClient();

    public async Task<Song> Video(string videoId, CancellationToken ct = default)
    {
        try
        {
            if ((await yt.Radio(videoId, null, ct)).Songs.FirstOrDefault(s => s.Id == videoId) is { } known) return known;
        }
        catch (Exception e) when (e is HttpRequestException or System.Text.Json.JsonException or InvalidOperationException) { } // the video itself may still be playable
        try
        {
            var v = await _youtube.Videos.GetAsync(videoId, ct);
            return new Song(videoId, v.Title, v.Author.ChannelTitle.Replace(" - Topic", ""), "", (int)(v.Duration?.TotalSeconds ?? 0),
                v.Thumbnails.OrderBy(t => t.Resolution.Area).LastOrDefault()?.Url);
        }
        catch (Exception e) when (e is not OperationCanceledException)
        {
            throw new InvalidOperationException("That video can't be played", e);
        }
    }
}
