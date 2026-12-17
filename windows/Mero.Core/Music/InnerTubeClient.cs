using System.Globalization;
using System.Net.Http.Json;
using System.Text.Json.Nodes;

namespace Mero.Core.Music;

/// <summary>
/// YouTube Music's anonymous web API (WEB_REMIX): no sign-in, no cookies, no account of any kind (CLAUDE.md 1).
/// Only the calls the screens need. Parsing lives in <see cref="Parsers"/> so it can be tested on saved responses.
/// </summary>
public sealed class InnerTubeClient(HttpClient http)
{
    private const string ApiKey = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30";
    private const string ClientVersion = "1.20220606.03.00";
    private static readonly TimeSpan HedgeAfter = TimeSpan.FromSeconds(2.5);
    private const string UserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/74.0.3729.157 Safari/537.36";

    private static readonly Dictionary<SearchResultType, string> Filters = new()
    {
        [SearchResultType.Song] = "EgWKAQIIAWoKEAkQBRAKEAMQBA==",
        [SearchResultType.Album] = "EgWKAQIYAWoKEAkQChAFEAMQBA==",
        [SearchResultType.Artist] = "EgWKAQIgAWoKEAkQChAFEAMQBA==",
        [SearchResultType.Playlist] = "EgeKAQQoADgBagwQDhAKEAMQBRAJEAQ=",
    };

    public static InnerTubeClient Create()
    {
        var http = new HttpClient { BaseAddress = new Uri("https://music.youtube.com/youtubei/v1/"), Timeout = TimeSpan.FromSeconds(20) };
        return new InnerTubeClient(http);
    }

    private static string Region
    {
        get
        {
            try { return RegionInfo.CurrentRegion.TwoLetterISORegionName; } catch (ArgumentException) { return "US"; }
        }
    }

    private async Task<JsonNode> Post(string endpoint, JsonObject body, CancellationToken ct, string query = "")
    {
        body["context"] = new JsonObject
        {
            ["client"] = new JsonObject { ["clientName"] = "WEB_REMIX", ["clientVersion"] = ClientVersion, ["gl"] = Region, ["hl"] = "en" },
        };
        async Task<string> Once(CancellationToken token)
        {
            using var req = new HttpRequestMessage(HttpMethod.Post, $"{endpoint}?key={ApiKey}&prettyPrint=false{query}") { Content = JsonContent.Create(body) };
            req.Headers.TryAddWithoutValidation("User-Agent", UserAgent);
            req.Headers.TryAddWithoutValidation("Referer", "https://music.youtube.com/");
            req.Headers.TryAddWithoutValidation("x-origin", "https://music.youtube.com");
            req.Headers.TryAddWithoutValidation("X-Goog-Api-Format-Version", "1");
            req.Headers.TryAddWithoutValidation("X-YouTube-Client-Name", "WEB_REMIX");
            req.Headers.TryAddWithoutValidation("X-YouTube-Client-Version", ClientVersion);
            using var res = await http.SendAsync(req, token);
            res.EnsureSuccessStatusCode();
            return await res.Content.ReadAsStringAsync(token);
        }

        // Most answers take under a second but some connections stall for ten. These calls only read, so a second try is harmless:
        // after HedgeAfter ask again and take whichever answers first.
        using var both = CancellationTokenSource.CreateLinkedTokenSource(ct);
        var first = Once(both.Token);
        string json;
        if (await Task.WhenAny(first, Task.Delay(HedgeAfter, ct)) == first) json = await first;
        else
        {
            var second = Once(both.Token);
            var winner = await Task.WhenAny(first, second);
            json = await (winner.IsFaulted ? (winner == first ? second : first) : winner);
        }
        both.Cancel(); // let the slower one go
        return JsonNode.Parse(json) ?? throw new HttpRequestException("Empty answer from YouTube Music");
    }

    public async Task<List<SearchItem>> Search(string query, SearchResultType type, CancellationToken ct = default) =>
        Parsers.SearchResults(await Post("search", new JsonObject { ["query"] = query, ["params"] = Filters[type] }, ct), type);

    public async Task<Suggestions> Suggest(string input, CancellationToken ct = default) =>
        Parsers.SuggestionsFrom(await Post("music/get_search_suggestions", new JsonObject { ["input"] = input }, ct));

    /// <summary>"What plays after this": YouTube Music's own radio for a song. Pass a page's continuation for more.</summary>
    public async Task<RadioPage> Radio(string videoId, string? continuation = null, CancellationToken ct = default)
    {
        var body = new JsonObject { ["videoId"] = videoId, ["playlistId"] = "RDAMVM" + videoId };
        if (continuation != null) body["continuation"] = continuation;
        return Parsers.Radio(await Post("next", body, ct));
    }

    public async Task<ArtistPage> Artist(string id, CancellationToken ct = default) =>
        Parsers.Artist(id, await Post("browse", new JsonObject { ["browseId"] = id }, ct));

    public async Task<CollectionPage> Album(string browseId, CancellationToken ct = default) =>
        Parsers.Collection(browseId, await Post("browse", new JsonObject { ["browseId"] = browseId }, ct));

    public async Task<CollectionPage> Playlist(string playlistId, CancellationToken ct = default) =>
        Parsers.Collection(playlistId, await Post("browse", new JsonObject { ["browseId"] = "VL" + playlistId }, ct));

    /// <summary>Home shelves: the first page, then up to `extraPages` more that YouTube Music offers (anonymous Home is only one shelf on page one).</summary>
    public async Task<HomePage> Home(int extraPages = 3, CancellationToken ct = default)
    {
        var page = await Post("browse", new JsonObject { ["browseId"] = "FEmusic_home" }, ct);
        var shelves = Parsers.Home(page).Shelves.ToList();
        for (var i = 0; i < extraPages && Parsers.HomeContinuation(page) is { } token; i++)
        {
            try { page = await Post("browse", new JsonObject { ["continuation"] = token }, ct, $"&ctoken={Uri.EscapeDataString(token)}&continuation={Uri.EscapeDataString(token)}&type=next"); }
            catch (HttpRequestException) { break; } // the first page is still worth showing
            shelves.AddRange(Parsers.Home(page).Shelves);
        }
        return new HomePage(shelves);
    }
}
