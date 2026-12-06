using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using Mero.Core.Crypto;

namespace Mero.Core.Sync;

/// <summary>Locks a small secret to this device and user.</summary>
public interface ISecretBox
{
    string Seal(string plain);
    string Open(string sealedText);
}

/// <summary>Windows' own per-user data protection (DPAPI): the Windows counterpart of the phone's Keystore box.</summary>
public sealed class DpapiBox : ISecretBox
{
    public string Seal(string plain) =>
        SyncCrypto.B64(ProtectedData.Protect(Encoding.UTF8.GetBytes(plain), null, DataProtectionScope.CurrentUser));

    public string Open(string sealedText) =>
        Encoding.UTF8.GetString(ProtectedData.Unprotect(SyncCrypto.UnB64(sealedText), null, DataProtectionScope.CurrentUser));
}

/// <summary>What this device holds of its Mero ID.</summary>
public sealed record Account(string RecoveryCode, string Token, string? Username);

public enum SyncState { Never, On, Off }

/// <summary>
/// This device's Mero ID: a small JSON file kept out of any backup. The recovery code and session token are
/// sealed with <see cref="ISecretBox"/>.
/// </summary>
public sealed class MeroIdStore(string path, ISecretBox box)
{
    private readonly object _gate = new();
    private JsonObject? _data;

    private JsonObject Data => _data ??= Load();

    private JsonObject Load()
    {
        try { return JsonNode.Parse(File.ReadAllText(path))?.AsObject() ?? []; }
        catch (Exception e) when (e is IOException or System.Text.Json.JsonException) { return []; }
    }

    private void Set(string key, JsonNode? value)
    {
        lock (_gate)
        {
            Data[key] = value;
            Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(path))!);
            File.WriteAllText(path, Data.ToJsonString());
        }
    }

    private string? Str(string key) { lock (_gate) return Data[key]?.GetValue<string>(); }
    private long Num(string key) { lock (_gate) return Data[key]?.GetValue<long>() ?? 0; }

    public SyncState State
    {
        get => Enum.TryParse<SyncState>(Str("state"), out var s) ? s : SyncState.Never;
        set => Set("state", value.ToString());
    }

    public Account? Account()
    {
        var r = Str("recovery");
        var t = Str("token");
        if (r == null || t == null) return null;
        try { return new Account(box.Open(r), box.Open(t), Str("username")); }
        catch (Exception e) when (e is CryptographicException or FormatException) { return null; }
    }

    public void Save(Account account)
    {
        Set("recovery", box.Seal(account.RecoveryCode));
        Set("token", box.Seal(account.Token));
        Set("username", account.Username);
        Set("state", SyncState.On.ToString());
    }

    public void SetUsername(string? name) => Set("username", name);

    public void Forget()
    {
        Set("recovery", null);
        Set("token", null);
        Set("username", null);
        Set("since", 0);
    }

    public string DeviceId
    {
        get
        {
            if (Str("device") is { } d) return d;
            var id = SyncCrypto.NewDeviceId();
            Set("device", id);
            return id;
        }
    }

    public long Since { get => Num("since"); set => Set("since", value); }
    public long LastSynced { get => Num("synced"); set => Set("synced", value); }

    /// <summary>Shown in Settings: why the last sync didn't finish, or null.</summary>
    public string? LastError { get => Str("error"); set => Set("error", value); }

    public bool Noticed { get => Num("noticed") == 1; set => Set("noticed", value ? 1 : 0); }
}
