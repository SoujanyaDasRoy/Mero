using System.Net;
using System.Net.Http.Json;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace Mero.Core.Sync;

/// <summary>The site no longer knows this device's session: logged out elsewhere, or the Mero ID was deleted.</summary>
public sealed class LoggedOut() : Exception("This device was logged out of the Mero ID");
public sealed class WrongPin(int? left) : Exception("Wrong username or PIN") { public int? Left { get; } = left; }
public sealed class Locked(long retryAt) : Exception("Too many wrong tries") { public long RetryAt { get; } = retryAt; }
public sealed class UsernameTaken() : Exception("That username is taken");
/// <summary>The day's sync allowance is used up; the rest goes tomorrow.</summary>
public sealed class Quota(long retryAt) : Exception("Copying continues tomorrow") { public long RetryAt { get; } = retryAt; }
/// <summary>No Mero ID has the recovery code that was typed (a log-in, not a sign-up).</summary>
public sealed class UnknownCode() : Exception("No Mero ID has that recovery code");
public sealed class Gone() : Exception("That code has expired or was already used");
public sealed class SiteBusy(string message) : Exception(message);

public sealed record Session(long Id, string Name, long Seen, bool Current);
public sealed record Me(string? Username, IReadOnlyList<Session> Sessions);
public sealed record RemoteItem(long Seq, string Blob);
public sealed record ItemPage(long Head, IReadOnlyList<RemoteItem> Items);
public sealed record OutItem(string Slot, string Op, string Blob);
public sealed record LoginRequestMade(string Code, long Expires);
public sealed record LoginApproved(string Sealed, string? Username);

/// <summary>The Mero ID and library routes of the share site (docs/sync-format.md §7). Failures are typed exceptions.</summary>
public interface IMeroIdApi
{
    /// <summary>Makes a Mero ID, or with <paramref name="existing"/> only joins one: an unknown code is <see cref="UnknownCode"/>, never a new ID.</summary>
    Task<string?> SignUp(string proof, string sessionHash, string name, bool existing = false, CancellationToken ct = default);
    Task<string> Login(string username, string auth, string sessionHash, string name, CancellationToken ct = default);
    Task SetPin(string proof, string username, string auth, string wrapped, CancellationToken ct = default);
    Task<Me> Me(string token, CancellationToken ct = default);
    Task LogOut(string token, long sessionId, CancellationToken ct = default);
    Task LogOutOthers(string token, CancellationToken ct = default);
    Task Delete(string token, CancellationToken ct = default);
    Task<ItemPage> Items(string token, long since, CancellationToken ct = default);
    Task<long> Put(string token, IReadOnlyList<OutItem> items, CancellationToken ct = default);
    /// <summary>This computer asks to be let in; the phone approves.</summary>
    Task<LoginRequestMade> CreateLoginRequest(string publicKey, string tokenHash, string name, CancellationToken ct = default);
    /// <summary>Null while the phone has not approved yet.</summary>
    Task<LoginApproved?> LoginResult(string token, string code, CancellationToken ct = default);
}

public sealed class HttpMeroIdApi(HttpClient http) : IMeroIdApi
{
    public static readonly Uri Site = new("https://meroapp.pages.dev");

    public static HttpMeroIdApi Create() => new(new HttpClient { BaseAddress = Site, Timeout = TimeSpan.FromSeconds(30) });

    public async Task<string?> SignUp(string proof, string sessionHash, string name, bool existing = false, CancellationToken ct = default) =>
        (await Send(HttpMethod.Post, "/api/id", null, new { proof, session = sessionHash, name, existing }, ct))?["username"]?.GetValue<string>();

    public async Task<string> Login(string username, string auth, string sessionHash, string name, CancellationToken ct = default) =>
        (await Send(HttpMethod.Post, "/api/id/login", null, new { username, auth, session = sessionHash, name }, ct))!["wrapped"]!.GetValue<string>();

    public Task SetPin(string proof, string username, string auth, string wrapped, CancellationToken ct = default) =>
        Send(HttpMethod.Post, "/api/id/pin", null, new { proof, username, auth, wrapped }, ct);

    public async Task<Me> Me(string token, CancellationToken ct = default)
    {
        var o = (await Send(HttpMethod.Get, "/api/id", token, null, ct))!;
        var sessions = o["sessions"]!.AsArray().Select(s => new Session(
            s!["id"]!.GetValue<long>(), s["name"]!.GetValue<string>(), s["seen"]!.GetValue<long>(), s["current"]!.GetValue<bool>())).ToList();
        return new Me(o["username"]?.GetValue<string>(), sessions);
    }

    public Task LogOut(string token, long sessionId, CancellationToken ct = default) =>
        Send(HttpMethod.Delete, $"/api/id/sessions/{sessionId}", token, null, ct);

    public Task LogOutOthers(string token, CancellationToken ct = default) =>
        Send(HttpMethod.Delete, "/api/id/sessions", token, null, ct);

    public Task Delete(string token, CancellationToken ct = default) => Send(HttpMethod.Delete, "/api/id", token, null, ct);

    public async Task<ItemPage> Items(string token, long since, CancellationToken ct = default)
    {
        var o = (await Send(HttpMethod.Get, $"/api/lib?since={since}", token, null, ct))!;
        var items = o["items"]!.AsArray().Select(i => new RemoteItem(i!["seq"]!.GetValue<long>(), i["blob"]!.GetValue<string>())).ToList();
        return new ItemPage(o["head"]!.GetValue<long>(), items);
    }

    public async Task<long> Put(string token, IReadOnlyList<OutItem> items, CancellationToken ct = default) =>
        (await Send(HttpMethod.Post, "/api/lib", token,
            new { items = items.Select(i => new { slot = i.Slot, op = i.Op, blob = i.Blob }) }, ct))!["head"]!.GetValue<long>();

    public async Task<LoginRequestMade> CreateLoginRequest(string publicKey, string tokenHash, string name, CancellationToken ct = default)
    {
        var o = (await Send(HttpMethod.Post, "/api/login", null, new { pub = publicKey, token = tokenHash, name }, ct))!;
        return new LoginRequestMade(o["code"]!.GetValue<string>(), o["expires"]!.GetValue<long>());
    }

    public async Task<LoginApproved?> LoginResult(string token, string code, CancellationToken ct = default)
    {
        var o = (await Send(HttpMethod.Get, $"/api/login/{code}/result", token, null, ct))!;
        return o["sealed"] == null ? null : new LoginApproved(o["sealed"]!.GetValue<string>(), o["username"]?.GetValue<string>());
    }

    private async Task<JsonObject?> Send(HttpMethod method, string path, string? token, object? body, CancellationToken ct)
    {
        using var req = new HttpRequestMessage(method, path);
        if (token != null) req.Headers.Authorization = new("Bearer", token);
        if (body != null) req.Content = JsonContent.Create(body);
        using var res = await http.SendAsync(req, ct);
        var text = await res.Content.ReadAsStringAsync(ct);
        JsonObject? json = null;
        try { json = JsonNode.Parse(text) as JsonObject; } catch (JsonException) { }
        var error = json?["error"]?.GetValue<string>();
        var code = (int)res.StatusCode;
        if (code is >= 200 and < 300)
            return json != null || string.IsNullOrWhiteSpace(text) ? json : throw new HttpRequestException("Share site sent something that isn't an answer");
        throw code switch
        {
            401 when error == "unauthorised" => new LoggedOut(),
            401 => new WrongPin(json?["left"]?.GetValue<int>()),
            409 => new UsernameTaken(),
            404 when error == "unknown" => new UnknownCode(),
            404 => new Gone(),
            429 when error == "locked" => new Locked(json!["retryAt"]!.GetValue<long>()),
            429 when error == "quota" => new Quota(json!["retryAt"]!.GetValue<long>()),
            429 => new SiteBusy("Mero's share site is busy; trying again later"),
            _ => new HttpRequestException($"Share site said {code}", null, res.StatusCode),
        };
    }
}
