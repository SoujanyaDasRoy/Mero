using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

/// <summary>The real YouTube, anonymously. Runs only when MERO_YT=1 (it needs the network and is slow-ish).</summary>
public sealed class LiveYouTubeTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "mero-yt-" + Guid.NewGuid().ToString("N"));
    public void Dispose() { try { Directory.Delete(_dir, true); } catch (IOException) { } }

    [Fact] public async Task SearchRadioPagesAndAudioWorkAgainstTheRealService()
    {
        if (Environment.GetEnvironmentVariable("MERO_YT") != "1") return;
        var yt = InnerTubeClient.Create();

        var songs = await yt.Search("coldplay yellow", SearchResultType.Song);
        Assert.Contains(songs, s => s.Song!.Title == "Yellow");
        var yellow = songs.First(s => s.Song!.Title == "Yellow").Song!;
        Assert.True(yellow.DurationSec > 200);

        Assert.NotEmpty((await yt.Suggest("cold")).Queries);
        Assert.True((await yt.Radio(yellow.Id)).Songs.Count > 5);
        Assert.NotEmpty((await yt.Search("coldplay", SearchResultType.Artist)));
        Assert.NotEmpty((await yt.Search("parachutes", SearchResultType.Album)));
        Assert.NotEmpty((await yt.Search("coldplay", SearchResultType.Playlist)));

        var artist = (await yt.Search("coldplay", SearchResultType.Artist))[0];
        Assert.NotEmpty((await yt.Artist(artist.Id)).TopSongs);
        var album = (await yt.Search("parachutes coldplay", SearchResultType.Album))[0];
        Assert.NotEmpty((await yt.Album(album.Id)).Songs);
        Assert.NotEmpty((await yt.Home()).Shelves);

        var cache = new AudioCache(_dir, new StreamResolver());
        var path = await cache.Get(yellow.Id);
        Assert.True(new FileInfo(path).Length > 1_000_000);
    }
}
