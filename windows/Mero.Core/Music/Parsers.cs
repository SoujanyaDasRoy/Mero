using System.Text.Json.Nodes;
using Mero.Core.Data;

namespace Mero.Core.Music;

/// <summary>Reads YouTube Music's responses into Mero's own types. Everything here is pure: JSON in, values out.</summary>
public static class Parsers
{
    // --- songs ---

    /// <summary>A list row that is a song (search, album, playlist, artist's top songs). Null if it has no video id.</summary>
    public static Song? SongFromListItem(JsonNode item, string? fallbackArtist = null, string? fallbackAlbum = null, string? fallbackThumb = null)
    {
        var flex = item.At("flexColumns").Items().Select(c => c.At("musicResponsiveListItemFlexColumnRenderer", "text")).ToList();
        var id = item.At("playlistItemData", "videoId").Str()
            ?? item.Find("watchEndpoint").Select(w => w.At("videoId").Str()).FirstOrDefault(v => v != null);
        if (id == null || flex.Count == 0) return null;
        var title = flex[0].Text();
        var meta = flex.Skip(1).SelectMany(c => c.Runs()).ToList();
        var artists = meta.Where(r => r.PageType() is "MUSIC_PAGE_TYPE_ARTIST" or "MUSIC_PAGE_TYPE_USER_CHANNEL").Select(r => r.At("text").Str()!).ToList();
        var album = meta.FirstOrDefault(r => r.PageType() == "MUSIC_PAGE_TYPE_ALBUM")?.At("text").Str();
        var clock = item.At("fixedColumns", 0, "musicResponsiveListItemFixedColumnRenderer", "text").Text();
        if (!Nav.IsClock(clock)) clock = meta.Select(r => r.At("text").Str() ?? "").LastOrDefault(Nav.IsClock) ?? "";
        var thumb = item.At("thumbnail", "musicThumbnailRenderer", "thumbnail").BestThumbnail() ?? fallbackThumb;
        return new Song(
            id, title,
            artists.Count > 0 ? string.Join(", ", artists) : fallbackArtist ?? FirstPlainRun(meta),
            album ?? fallbackAlbum ?? "",
            clock == "" ? 0 : Nav.ClockSeconds(clock),
            thumb);
    }

    private static string FirstPlainRun(List<JsonNode> runs) =>
        runs.Select(r => r.At("text").Str() ?? "").FirstOrDefault(t => t.Trim() is not ("" or "•") && !Nav.IsClock(t)) ?? "";

    /// <summary>A row of a radio / up-next queue.</summary>
    private static Song? SongFromPanel(JsonNode panel)
    {
        var id = panel.At("videoId").Str();
        if (id == null) return null;
        var by = panel.At("longBylineText").Runs().ToList();
        var artists = by.Where(r => r.PageType() is "MUSIC_PAGE_TYPE_ARTIST" or "MUSIC_PAGE_TYPE_USER_CHANNEL").Select(r => r.At("text").Str()!).ToList();
        var album = by.FirstOrDefault(r => r.PageType() == "MUSIC_PAGE_TYPE_ALBUM")?.At("text").Str();
        var clock = panel.At("lengthText").Text();
        return new Song(
            id, panel.At("title").Text(),
            artists.Count > 0 ? string.Join(", ", artists) : FirstPlainRun(by),
            album ?? "", Nav.IsClock(clock) ? Nav.ClockSeconds(clock) : 0,
            panel.At("thumbnail").BestThumbnail());
    }

    // --- search ---

    public static List<SearchItem> SearchResults(JsonNode response, SearchResultType type)
    {
        var rows = response.Find("musicShelfRenderer").SelectMany(s => s.At("contents").Items())
            .Select(c => c.At("musicResponsiveListItemRenderer")).Where(r => r != null);
        return rows.Select(r => ItemFromListRow(r!, type)).Where(i => i != null).Select(i => i!).ToList();
    }

    private static SearchItem? ItemFromListRow(JsonNode row, SearchResultType type)
    {
        if (type == SearchResultType.Song)
        {
            var s = SongFromListItem(row);
            if (s == null) return null;
            var sub = s.DurationSec > 0 ? $"{s.Artist} · {Clock(s.DurationSec)}" : s.Artist;
            return new SearchItem(SearchResultType.Song, s.Id, s.Title, sub, s.ThumbnailUrl, s);
        }
        var browseId = row.At("navigationEndpoint", "browseEndpoint", "browseId").Str();
        if (browseId == null) return null;
        var flex = row.At("flexColumns").Items().Select(c => c.At("musicResponsiveListItemFlexColumnRenderer", "text")).ToList();
        var parts = flex.Skip(1).SelectMany(c => c.Runs()).Select(r => r.At("text").Str() ?? "")
            .Where(t => t.Trim() is not ("" or "•")).ToList();
        // The first part names the kind ("Album", "Artist", "Playlist"); the screen already knows it.
        if (parts.Count > 0 && parts[0] is "Album" or "Artist" or "Playlist" or "Single" or "EP") parts.RemoveAt(0);
        return new SearchItem(type, PlaylistId(browseId), flex[0].Text(), string.Join(" · ", parts),
            row.At("thumbnail", "musicThumbnailRenderer", "thumbnail").BestThumbnail());
    }

    /// <summary>A playlist's browse id is its id with "VL" in front.</summary>
    public static string PlaylistId(string browseId) => browseId.StartsWith("VL", StringComparison.Ordinal) ? browseId[2..] : browseId;

    public static Suggestions SuggestionsFrom(JsonNode response) => new(
        response.Find("searchSuggestionRenderer")
            .Select(s => s.At("suggestion").Text()).Where(t => t != "").Distinct().ToList());

    // --- radio ---

    public static RadioPage Radio(JsonNode response)
    {
        var panel = response.Find("playlistPanelRenderer").FirstOrDefault()
            ?? response.Find("playlistPanelContinuation").FirstOrDefault();
        var songs = panel.At("contents").Items()
            .Select(c => c.At("playlistPanelVideoRenderer") ?? c.At("playlistPanelVideoWrapperRenderer", "primaryRenderer", "playlistPanelVideoRenderer"))
            .Where(p => p != null).Select(p => SongFromPanel(p!)).Where(s => s != null).Select(s => s!).ToList();
        var next = panel.At("continuations", 0, "nextRadioContinuationData", "continuation").Str();
        return new RadioPage(songs, next);
    }

    // --- artist ---

    public static ArtistPage Artist(string id, JsonNode response)
    {
        var header = response.At("header", "musicImmersiveHeaderRenderer") ?? response.At("header", "musicVisualHeaderRenderer");
        var name = header.At("title").Text();
        var thumb = header.At("thumbnail", "musicThumbnailRenderer", "thumbnail").BestThumbnail();
        var topSongs = new List<Song>();
        var shelves = new List<Shelf>();
        foreach (var section in response.At("contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content", "sectionListRenderer", "contents").Items())
        {
            if (section.At("musicShelfRenderer") is { } shelf)
            {
                topSongs.AddRange(shelf.At("contents").Items().Select(c => SongFromListItem(c.At("musicResponsiveListItemRenderer") ?? c, name, null, thumb)).Where(s => s != null).Select(s => s!));
            }
            else if (section.At("musicCarouselShelfRenderer") is { } carousel)
            {
                var items = carousel.At("contents").Items().Select(TwoRowItem).Where(i => i != null).Select(i => i!).ToList();
                var title = carousel.At("header", "musicCarouselShelfBasicHeaderRenderer", "title").Text();
                if (items.Count > 0 && title != "") shelves.Add(new Shelf(title, items));
            }
        }
        return new ArtistPage(
            id, name, header.At("description").Text() is { Length: > 0 } d ? d : null,
            header.At("subscriptionButton", "subscribeButtonRenderer", "subscriberCountText").Text() is { Length: > 0 } sc ? sc : null,
            thumb, topSongs, shelves);
    }

    /// <summary>A card in a shelf (album, single, playlist, artist, video). Videos with no album page open as songs.</summary>
    public static SearchItem? TwoRowItem(JsonNode node)
    {
        var r = node.At("musicTwoRowItemRenderer");
        if (r == null) return null;
        var title = r.At("title").Text();
        var sub = string.Join(" · ", r.At("subtitle").Runs().Select(x => x.At("text").Str() ?? "").Where(t => t.Trim() is not ("" or "•")));
        var thumb = r.At("thumbnailRenderer", "musicThumbnailRenderer", "thumbnail").BestThumbnail();
        var watch = r.At("navigationEndpoint", "watchEndpoint");
        if (watch?.At("videoId").Str() is { } videoId)
        {
            var song = new Song(videoId, title, sub, "", 0, thumb);
            return new SearchItem(SearchResultType.Song, videoId, title, sub, thumb, song);
        }
        var browseId = r.At("navigationEndpoint", "browseEndpoint", "browseId").Str();
        if (browseId == null) return null;
        var type = r.At("navigationEndpoint").PageType2() switch
        {
            "MUSIC_PAGE_TYPE_ARTIST" => SearchResultType.Artist,
            "MUSIC_PAGE_TYPE_ALBUM" => SearchResultType.Album,
            "MUSIC_PAGE_TYPE_PLAYLIST" => SearchResultType.Playlist,
            _ => (SearchResultType?)null,
        };
        return type == null ? null : new SearchItem(type.Value, PlaylistId(browseId), title, sub, thumb);
    }

    private static string? PageType2(this JsonNode? endpoint) =>
        endpoint.At("browseEndpoint", "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType").Str();

    // --- album and playlist ---

    public static CollectionPage Collection(string id, JsonNode response)
    {
        var header = response.Find("musicResponsiveHeaderRenderer").FirstOrDefault()
            ?? response.Find("musicDetailHeaderRenderer").FirstOrDefault();
        var title = header.At("title").Text();
        var thumb = header.At("thumbnail", "musicThumbnailRenderer", "thumbnail").BestThumbnail();
        var artist = header.At("straplineTextOne").Text();
        var subtitle = string.Join(" · ", header.At("subtitle").Runs().Select(r => r.At("text").Str() ?? "").Where(t => t.Trim() is not ("" or "•")));
        var album = response.Find("musicShelfRenderer").Any() && header.At("subtitle").Text().StartsWith("Album") ? title : null;
        var rows = (response.Find("musicShelfRenderer").Concat(response.Find("musicPlaylistShelfRenderer")))
            .SelectMany(s => s.At("contents").Items()).Select(c => c.At("musicResponsiveListItemRenderer")).Where(r => r != null);
        var songs = rows.Select(r => SongFromListItem(r!, artist == "" ? null : artist, album, thumb)).Where(s => s != null).Select(s => s!).ToList();
        return new CollectionPage(id, title, artist == "" ? subtitle : $"{artist} · {subtitle}", thumb, songs);
    }

    // --- home ---

    public static HomePage Home(JsonNode response)
    {
        var shelves = new List<Shelf>();
        foreach (var carousel in response.Find("musicCarouselShelfRenderer"))
        {
            var title = carousel.At("header", "musicCarouselShelfBasicHeaderRenderer", "title").Text();
            var items = carousel.At("contents").Items().Select(TwoRowItem).Where(i => i != null).Select(i => i!).ToList();
            if (title != "" && items.Count > 0) shelves.Add(new Shelf(title, items));
        }
        return new HomePage(shelves);
    }

    /// <summary>The token that fetches the next page of Home shelves, or null on the last page.</summary>
    public static string? HomeContinuation(JsonNode response) =>
        response.Find("nextContinuationData").Select(n => n["continuation"]?.GetValue<string>()).FirstOrDefault(c => !string.IsNullOrEmpty(c));

    public static string Clock(int seconds) => seconds >= 3600
        ? $"{seconds / 3600}:{seconds % 3600 / 60:D2}:{seconds % 60:D2}"
        : $"{seconds / 60}:{seconds % 60:D2}";
}
