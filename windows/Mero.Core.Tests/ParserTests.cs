using System.Text.Json.Nodes;
using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

public class ParserTests
{
    private static JsonNode Fixture(string name) => JsonNode.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Fixtures", name)))!;

    [Fact] public void SongSearchGivesSongsWithArtistAlbumAndDuration()
    {
        var items = Parsers.SearchResults(Fixture("search-songs.json"), SearchResultType.Song);
        Assert.NotEmpty(items);
        var first = items[0].Song!;
        Assert.Equal("9qnqYL0eNNI", first.Id);
        Assert.Equal("Yellow", first.Title);
        Assert.Equal("Coldplay", first.Artist);
        Assert.Equal("Parachutes", first.Album);
        Assert.InRange(first.DurationSec, 260, 280);
        Assert.StartsWith("https://", first.ThumbnailUrl);
        Assert.All(items, i => Assert.False(string.IsNullOrEmpty(i.Song!.Title)));
    }

    [Fact] public void SongRowSubtitleShowsArtistAndClock() =>
        Assert.Matches(@"^Coldplay · \d+:\d{2}$", Parsers.SearchResults(Fixture("search-songs.json"), SearchResultType.Song)[0].Subtitle);

    [Fact] public void RadioGivesPlayableSongsAndAContinuation()
    {
        var radio = Parsers.Radio(Fixture("next-radio.json"));
        Assert.True(radio.Songs.Count >= 5);
        var scientist = radio.Songs.First(s => s.Id == "gm-Y9idMMQ4");
        Assert.Equal("The Scientist", scientist.Title);
        Assert.Equal("Coldplay", scientist.Artist);
        Assert.Equal("A Rush of Blood to the Head", scientist.Album);
        Assert.Equal(310, scientist.DurationSec);
        Assert.NotNull(radio.Continuation);
    }

    [Fact] public void ArtistPageHasNameTopSongsAndShelves()
    {
        var a = Parsers.Artist("UCIaFw5VBEK8qaW6nRpx_qnw", Fixture("browse-artist.json"));
        Assert.Equal("Coldplay", a.Name);
        Assert.Contains("British rock band", a.Description);
        Assert.NotEmpty(a.TopSongs);
        Assert.All(a.TopSongs, s => Assert.Contains("Coldplay", s.Artist));
        var albums = a.Shelves.First(s => s.Title == "Albums");
        Assert.All(albums.Items, i => Assert.Equal(SearchResultType.Album, i.Type));
        Assert.StartsWith("MPREb_", albums.Items[0].Id);
    }

    [Fact] public void AlbumPageTracksCarryTheAlbumArtistAndTitle()
    {
        var album = Parsers.Collection("MPREb_oBucXyijinj", Fixture("browse-album.json"));
        Assert.Equal("Parachutes", album.Title);
        Assert.Contains("Coldplay", album.Subtitle);
        Assert.NotEmpty(album.Songs);
        Assert.All(album.Songs, s => { Assert.Equal("Coldplay", s.Artist); Assert.Equal("Parachutes", s.Album); Assert.True(s.DurationSec > 0); });
        Assert.Contains(album.Songs, s => s.Id == "yWeuUwpEQfs" && s.Title == "Don't Panic" && s.DurationSec == 137);
    }

    [Fact] public void PlaylistPageHasItsSongsInOrder()
    {
        var pl = Parsers.Collection("RDCLAK5uy_mvVkrLZoWvAImblfAn-BPxrIYPP6r18tQ", Fixture("browse-playlist.json"));
        Assert.Equal("Presenting Coldplay", pl.Title);
        Assert.True(pl.Songs.Count >= 2);
        Assert.Equal("Let Somebody Go (Lyric Video)", pl.Songs[1].Title);
        Assert.Equal("EptPhiK_q0E", pl.Songs[1].Id);
        Assert.Equal(242, pl.Songs[1].DurationSec);
    }

    [Fact] public void HomeFindsTheTokenForTheNextPageOfShelves()
    {
        var page = System.Text.Json.Nodes.JsonNode.Parse("{\"continuationContents\":{\"sectionListContinuation\":{\"contents\":[],\"continuations\":[{\"nextContinuationData\":{\"continuation\":\"TOKEN1\"}}]}}}")!;
        Assert.Equal("TOKEN1", Parsers.HomeContinuation(page));
        Assert.Null(Parsers.HomeContinuation(System.Text.Json.Nodes.JsonNode.Parse("{}")!));
    }

    [Fact] public void HomeGivesTitledShelvesOfOpenableItems()
    {
        var home = Parsers.Home(Fixture("browse-home.json"));
        Assert.NotEmpty(home.Shelves);
        Assert.Contains(home.Shelves, s => s.Title == "Trending community playlists");
        Assert.All(home.Shelves.SelectMany(s => s.Items), i => Assert.False(string.IsNullOrEmpty(i.Id)));
    }

    [Fact] public void SuggestionsAreTheQueriesWithoutMarkup() =>
        Assert.Contains("coldplay", Parsers.SuggestionsFrom(Fixture("suggestions.json")).Queries);

    [Theory]
    [InlineData("VLPL123", "PL123")]
    [InlineData("MPREb_x", "MPREb_x")]
    public void PlaylistIdDropsTheVlPrefix(string browse, string id) => Assert.Equal(id, Parsers.PlaylistId(browse));

    [Theory]
    [InlineData("4:30", 270)]
    [InlineData("1:02:03", 3723)]
    [InlineData("0:09", 9)]
    public void ClockParses(string clock, int seconds) => Assert.Equal(seconds, Nav.ClockSeconds(clock));

    [Fact] public void ArtworkAsksForTheSizeWanted()
    {
        Assert.Equal("https://yt3.googleusercontent.com/abc=w512-h512-l90-rj", Artwork.At("https://yt3.googleusercontent.com/abc=w60-h60-l90-rj", 512));
        Assert.Equal("https://i.ytimg.com/vi/x/hqdefault.jpg", Artwork.At("https://i.ytimg.com/vi/x/hqdefault.jpg", 512));
        Assert.Null(Artwork.At(null, 512));
    }
}
