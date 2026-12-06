using System.Net;
using System.Net.Http.Json;
using System.Text.Json.Nodes;
using Mero.Core.Data;

namespace Mero.Core.Groups;

/// <summary>One page of a group's steps, as the share site returns them.</summary>
public sealed record GroupPage(string Name, bool HasCover, long Head, IReadOnlyList<GroupStep> Steps, bool More);

/// <summary>The share site has no group with that code.</summary>
public sealed class GroupGone() : Exception("That group playlist doesn't exist");

/// <summary>The share site refused what was sent (HTTP 400): sending it again as it is will never work.</summary>
public sealed class GroupRejected() : Exception("Mero's share site refused that change");

public interface IGroupApi
{
    /// <summary>Makes a group from these songs; the code and the newest step's seq.</summary>
    Task<(string Code, long Head)> Create(string name, IReadOnlyList<string> ids, byte[]? cover, CancellationToken ct = default);
    /// <summary>Up to 1,000 steps after <paramref name="since"/>. Throws GroupGone for an unknown code.</summary>
    Task<GroupPage> Steps(string code, long since, CancellationToken ct = default);
    /// <summary>Sends this PC's steps; the group's new head.</summary>
    Task<long> Send(string code, IReadOnlyList<OutboxStep> steps, CancellationToken ct = default);
    Task<byte[]?> Cover(string code, CancellationToken ct = default);
}

public sealed class HttpGroupApi(HttpClient http) : IGroupApi
{
    public const int MaxSteps = 1000, MaxName = 80;
    public static string Link(string code) => $"https://meroapp.pages.dev/g/{code}";

    public static HttpGroupApi Create(Uri? site = null) =>
        new(new HttpClient { BaseAddress = site ?? new Uri("https://meroapp.pages.dev"), Timeout = TimeSpan.FromSeconds(20) });

    public async Task<(string Code, long Head)> Create(string name, IReadOnlyList<string> ids, byte[]? cover, CancellationToken ct = default)
    {
        var body = new JsonObject
        {
            ["name"] = name.Trim()[..Math.Min(name.Trim().Length, MaxName)],
            ["ids"] = new JsonArray(ids.Take(MaxSteps).Select(i => (JsonNode)JsonValue.Create(i)!).ToArray()),
        };
        if (cover != null) body["cover"] = Convert.ToBase64String(cover);
        var reply = await Send(HttpMethod.Post, "/api/g", JsonContent.Create(body), ct);
        var code = reply["code"]!.GetValue<string>();
        var head = reply["head"]!.GetValue<long>();
        var rest = ids.Skip(MaxSteps).Select(id => new OutboxStep(Guid.NewGuid().ToString(), "", "add", id)).ToList();
        if (rest.Count > 0) head = await Send(code, rest, ct);
        return (code, head);
    }

    public async Task<GroupPage> Steps(string code, long since, CancellationToken ct = default)
    {
        var j = await Send(HttpMethod.Get, $"/api/g/{code}?since={since}", null, ct);
        var steps = j["steps"]!.AsArray().Select(s => new GroupStep(s!["seq"]!.GetValue<long>(), s["kind"]!.GetValue<string>(), s["value"]?.GetValue<string>())).ToList();
        return new GroupPage(j["name"]!.GetValue<string>(), j["hasCover"]?.GetValue<bool>() ?? false, j["head"]!.GetValue<long>(), steps, j["more"]?.GetValue<bool>() ?? false);
    }

    public async Task<long> Send(string code, IReadOnlyList<OutboxStep> steps, CancellationToken ct = default)
    {
        long head = 0;
        foreach (var chunk in steps.Chunk(MaxSteps))
        {
            var body = new JsonObject { ["steps"] = new JsonArray(chunk.Select(s => (JsonNode)new JsonObject { ["opId"] = s.OpId, ["kind"] = s.Kind, ["value"] = s.Value }).ToArray()) };
            head = (await Send(HttpMethod.Post, $"/api/g/{code}/steps", JsonContent.Create(body), ct))["head"]!.GetValue<long>();
        }
        return head;
    }

    public async Task<byte[]?> Cover(string code, CancellationToken ct = default)
    {
        try
        {
            using var res = await http.GetAsync($"/c/g/{code}.jpg", ct);
            return res.StatusCode == HttpStatusCode.OK ? await res.Content.ReadAsByteArrayAsync(ct) : null;
        }
        catch (HttpRequestException) { return null; }
    }

    /// <summary>The JSON answer; 404 is GroupGone, 400 is GroupRejected, anything else that is not 200 is an IOException.</summary>
    private async Task<JsonNode> Send(HttpMethod method, string path, HttpContent? content, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(method, path) { Content = content };
        using var res = await http.SendAsync(req, ct);
        return res.StatusCode switch
        {
            HttpStatusCode.OK => JsonNode.Parse(await res.Content.ReadAsStringAsync(ct)) ?? throw new IOException("Empty answer from the share site"),
            HttpStatusCode.NotFound => throw new GroupGone(),
            HttpStatusCode.BadRequest => throw new GroupRejected(),
            HttpStatusCode.TooManyRequests => throw new IOException("Mero's share site is busy; trying again later"),
            _ => throw new IOException($"Share site said {(int)res.StatusCode}"),
        };
    }
}

public static class GroupLink
{
    private static readonly System.Text.RegularExpressions.Regex Code = new("^[A-Za-z0-9]{8}$");

    /// <summary>The group code in https://meroapp.pages.dev/g/&lt;code&gt; or mero://g/&lt;code&gt; (what the site's "Open in Mero" button uses), or null for anything else.</summary>
    public static string? Parse(string text)
    {
        if (!Uri.TryCreate(text.Trim(), UriKind.Absolute, out var uri)) return null;
        string[] parts;
        if (uri.Scheme == "https" && uri.Host.Equals("meroapp.pages.dev", StringComparison.OrdinalIgnoreCase))
            parts = uri.AbsolutePath.Split('/', StringSplitOptions.RemoveEmptyEntries);
        else if (uri.Scheme == "mero") // mero://g/CODE: "g" is the host
            parts = [uri.Host, .. uri.AbsolutePath.Split('/', StringSplitOptions.RemoveEmptyEntries)];
        else return null;
        return parts is ["g", var code] && Code.IsMatch(code) ? code : null;
    }
}
