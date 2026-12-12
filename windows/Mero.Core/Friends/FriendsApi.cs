using System.Net.Http.Json;
using System.Text.Json;
using System.Text.Json.Nodes;
using Mero.Core.Sync;

namespace Mero.Core.Friends;

public sealed record Person(long Id, string Name, string? Username);
public sealed record Friend(long Id, string Name, string? Username, bool Sharing, Presence? Presence);
public sealed record Me(string Code, string? Name, string? Username, bool Share);
public sealed record Following(Person Host, bool Accepted);
public sealed record FriendsOverview(
    long Now, Me Me, IReadOnlyList<Friend> Friends, IReadOnlyList<Person> Incoming, IReadOnlyList<Person> Outgoing,
    IReadOnlyList<Person> ListenAsks, IReadOnlyList<Person> Listeners, Following? Following)
{
    public int LiveCount(long withinMs = ListenAlong.StaleAfterMs) =>
        Friends.Count(f => f.Presence is { Playing: true } p && Now - p.At < withinMs);
}

/// <summary>No account has that friend code or username.</summary>
public sealed class UnknownFriend() : Exception("No one on Mero has that username or friend link");
/// <summary>That friend doesn't share what they play, so there is nothing to listen along to.</summary>
public sealed class FriendPrivate() : Exception("They keep what they play private");
public sealed class FriendSelf() : Exception("That's your own friend link");

/// <summary>The share site's friends, presence and Listen Along routes. Every call needs this device's Mero ID token.</summary>
public sealed class FriendsApi(HttpClient http)
{
    public async Task<FriendsOverview> Overview(string token, CancellationToken ct = default)
    {
        var o = (await Send(HttpMethod.Get, "/api/friends", token, null, ct))!;
        static Person P(JsonNode? n) => new(n!["id"]!.GetValue<long>(), n["name"]!.GetValue<string>(), n["username"]?.GetValue<string>());
        static List<Person> L(JsonNode? a) => a?.AsArray().Select(P).ToList() ?? [];
        var me = o["me"]!;
        var following = o["following"] is JsonObject f ? new Following(P(f), f["state"]!.GetValue<string>() == "on") : null;
        return new FriendsOverview(
            o["now"]!.GetValue<long>(),
            new Me(me["code"]!.GetValue<string>(), me["name"]?.GetValue<string>(), me["username"]?.GetValue<string>(), me["share"]!.GetValue<bool>()),
            o["friends"]!.AsArray().Select(n => new Friend(n!["id"]!.GetValue<long>(), n["name"]!.GetValue<string>(), n["username"]?.GetValue<string>(),
                n["sharing"]!.GetValue<bool>(), ReadPresence(n["presence"]))).ToList(),
            L(o["incoming"]), L(o["outgoing"]), L(o["listenAsks"]), L(o["listeners"]), following);
    }

    public static Presence? ReadPresence(JsonNode? p) => p is not JsonObject o ? null : new Presence(
        o["video"]!.GetValue<string>(), o["title"]?.GetValue<string>() ?? "", o["artist"]?.GetValue<string>() ?? "", o["thumb"]?.GetValue<string>(),
        o["dur"]?.GetValue<long>() ?? 0, o["pos"]?.GetValue<long>() ?? 0, o["playing"]?.GetValue<bool>() ?? false, o["at"]?.GetValue<long>() ?? 0);

    public Task SetMe(string token, string? name = null, bool? share = null, CancellationToken ct = default)
    {
        var body = new JsonObject();
        if (name != null) body["name"] = name;
        if (share != null) body["share"] = share;
        return Send(HttpMethod.Put, "/api/friends/me", token, body, ct);
    }

    /// <summary>Asks by friend code (from a link) or username. True when that made a friendship (they had asked first).</summary>
    public async Task<bool> Ask(string token, string codeOrUsername, CancellationToken ct = default)
    {
        var text = codeOrUsername.Trim().TrimStart('@');
        // A link is a code. Bare text could be either: a username first, then the same text as a code.
        var attempts = FriendLink.Parse(text) is { } fromLink && text.Contains('/')
            ? [new JsonObject { ["code"] = fromLink }]
            : new List<JsonObject> { new() { ["username"] = text }, new() { ["code"] = text } };
        for (var i = 0; ; i++)
        {
            try { return (await Send(HttpMethod.Post, "/api/friends", token, attempts[i], ct))?["state"]?.GetValue<string>() == "friends"; }
            catch (UnknownFriend) when (i + 1 < attempts.Count) { }
        }
    }

    public Task Accept(string token, long id, CancellationToken ct = default) => Send(HttpMethod.Post, $"/api/friends/{id}", token, null, ct);
    public Task Remove(string token, long id, CancellationToken ct = default) => Send(HttpMethod.Delete, $"/api/friends/{id}", token, null, ct);

    /// <summary>Tells friends what plays here; returns how many listen along.</summary>
    public async Task<int> PutPresence(string token, string video, string title, string artist, string? thumb, long durMs, long posMs, bool playing, CancellationToken ct = default)
    {
        var o = await Send(HttpMethod.Put, "/api/presence", token,
            new JsonObject { ["video"] = video, ["title"] = title, ["artist"] = artist, ["thumb"] = thumb, ["dur"] = durMs, ["pos"] = posMs, ["playing"] = playing }, ct);
        return o?["listeners"]?.GetValue<int>() ?? 0;
    }

    public Task StopPresence(string token, CancellationToken ct = default) => Send(HttpMethod.Delete, "/api/presence", token, null, ct);
    public Task AskToListen(string token, long hostId, CancellationToken ct = default) => Send(HttpMethod.Post, $"/api/listen/{hostId}", token, null, ct);
    public Task AllowListen(string token, long followerId, CancellationToken ct = default) => Send(HttpMethod.Post, $"/api/listen/{followerId}/ok", token, null, ct);
    public Task EndListen(string token, long otherId, CancellationToken ct = default) => Send(HttpMethod.Delete, $"/api/listen/{otherId}", token, null, ct);

    /// <summary>The follower's poll: null when it has ended (declined, stopped, or no longer friends).</summary>
    public async Task<(bool Accepted, long Now, Presence? Host)?> Poll(string token, long hostId, CancellationToken ct = default)
    {
        try
        {
            var o = (await Send(HttpMethod.Get, $"/api/listen/{hostId}", token, null, ct))!;
            return (o["state"]!.GetValue<string>() == "on", o["now"]!.GetValue<long>(), ReadPresence(o["presence"]));
        }
        catch (UnknownFriend) { return null; }
    }

    private async Task<JsonObject?> Send(HttpMethod method, string path, string token, JsonObject? body, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(method, path);
        req.Headers.Authorization = new("Bearer", token);
        if (body != null) req.Content = JsonContent.Create(body);
        using var res = await http.SendAsync(req, ct);
        var text = await res.Content.ReadAsStringAsync(ct);
        JsonObject? json = null;
        try { json = JsonNode.Parse(text) as JsonObject; } catch (JsonException) { }
        var code = (int)res.StatusCode;
        // A 200 that isn't JSON (a site page where the route should be) is a failure, not an empty answer.
        if (code is >= 200 and < 300)
            return json != null || string.IsNullOrWhiteSpace(text) ? json : throw new HttpRequestException("Share site sent something that isn't an answer");
        var error = json?["error"]?.GetValue<string>();
        throw code switch
        {
            401 => new LoggedOut(),
            404 => new UnknownFriend(),
            403 => new FriendPrivate(),
            400 when error == "self" => new FriendSelf(),
            429 => new SiteBusy("Mero's share site is busy; try again in a bit"),
            _ => new HttpRequestException($"Share site said {code}", null, res.StatusCode),
        };
    }
}

/// <summary>A friend link: https://meroapp.pages.dev/f/CODE, mero://f/CODE, or the bare 8-letter code.</summary>
public static class FriendLink
{
    private static readonly System.Text.RegularExpressions.Regex Code = new("^[A-Za-z0-9]{8}$");

    public static string For(string code) => "https://meroapp.pages.dev/f/" + code;

    /// <summary>The code in a friend link (web or mero://), or the text itself when it has the shape of a code.</summary>
    public static string? Parse(string text)
    {
        var t = text.Trim().TrimEnd('/');
        var i = t.LastIndexOf("/f/", StringComparison.OrdinalIgnoreCase);
        var candidate = i >= 0 ? t[(i + 3)..] : t;
        return Code.IsMatch(candidate) ? candidate : null;
    }
}
