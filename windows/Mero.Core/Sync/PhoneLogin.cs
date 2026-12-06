using Mero.Core.Crypto;

namespace Mero.Core.Sync;

/// <summary>"Log in with your phone": this computer asks, shows a QR, and waits for the phone to seal the recovery code to it.</summary>
public sealed class PhoneLogin
{
    private readonly IMeroIdApi _api;
    private readonly SyncCrypto.LoginKeys _keys;
    private readonly string _token;
    private readonly long _expires;

    private PhoneLogin(IMeroIdApi api, SyncCrypto.LoginKeys keys, string token, string code, long expires)
    {
        _api = api; _keys = keys; _token = token; Code = code; _expires = expires;
        Link = $"{HttpMeroIdApi.Site}login/{code}#{keys.PublicKey}";
        Check = SyncCrypto.Check(keys.PublicKey);
    }

    /// <summary>The eight characters to type on the phone instead of scanning.</summary>
    public string Code { get; }
    /// <summary>What the QR holds: the code and this computer's public key.</summary>
    public string Link { get; }
    /// <summary>Four digits both screens show when the code is typed, so a swapped key is noticed.</summary>
    public string Check { get; }

    public static async Task<PhoneLogin> Start(IMeroIdApi api, string deviceName, CancellationToken ct = default)
    {
        var keys = SyncCrypto.LoginKeys.Generate();
        var token = SyncCrypto.NewToken();
        var made = await api.CreateLoginRequest(keys.PublicKey, SyncCrypto.TokenHash(token), deviceName, ct);
        return new PhoneLogin(api, keys, token, made.Code, made.Expires);
    }

    /// <summary>Polls until the phone approves. Null if the request ran out of time or was cancelled.</summary>
    public async Task<Approved?> Wait(TimeSpan? every = null, Func<long>? clock = null, CancellationToken ct = default)
    {
        var now = clock ?? (() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
        while (!ct.IsCancellationRequested && now() < _expires)
        {
            try
            {
                if (await _api.LoginResult(_token, Code, ct) is { } done)
                    return new Approved(_keys.Open(done.Sealed), _token, done.Username);
            }
            catch (Exception e) when (e is HttpRequestException or TaskCanceledException && !ct.IsCancellationRequested) { /* try again */ }
            try { await Task.Delay(every ?? TimeSpan.FromSeconds(2), ct); } catch (OperationCanceledException) { return null; }
        }
        return null;
    }

    public sealed record Approved(string RecoveryCode, string Token, string? Username);
}
