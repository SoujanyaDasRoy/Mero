using Mero.Core.Crypto;
using Mero.Core.Data;

namespace Mero.Core.Sync;

/// <summary>
/// This device's Mero ID: making it, logging in elsewhere, the PIN, the devices list, "log in with your phone".
/// A device makes its own Mero ID by itself (<see cref="Ensure"/>); a username and PIN are optional.
/// </summary>
public sealed class MeroId(IMeroIdApi api, MeroIdStore store, Library library, LibrarySync sync, Func<string> deviceName)
{
    public Account? Account => store.Account();
    public SyncState State => store.State;

    /// <summary>Makes the Mero ID on first run, unless the person turned sync off. Offline is simply tried again next start.</summary>
    public async Task Ensure(CancellationToken ct = default)
    {
        if (store.State != SyncState.Never) return;
        await Create(SyncCrypto.NewRecoveryCode(), ct);
    }

    private async Task Create(string recoveryCode, CancellationToken ct)
    {
        var token = SyncCrypto.NewToken();
        var username = await api.SignUp(SyncCrypto.Keys(recoveryCode).Proof, SyncCrypto.TokenHash(token), deviceName(), ct);
        store.Save(new Account(recoveryCode, token, username));
    }

    /// <summary>Syncs as soon as the account exists, so the first run is one step.</summary>
    public async Task EnsureAndSync(CancellationToken ct = default)
    {
        await Ensure(ct);
        if (await sync.Sync(ct) is { } e) throw e;
    }

    public Task TurnOn(CancellationToken ct = default)
    {
        if (store.State == SyncState.Off) store.State = SyncState.Never;
        return EnsureAndSync(ct);
    }

    /// <summary>Choose a username and PIN (or password), or change them. Needs only this device's recovery code.</summary>
    public async Task SetCredentials(string username, string pin, CancellationToken ct = default)
    {
        var a = Account ?? throw new LoggedOut();
        var name = username.Trim().ToLowerInvariant();
        var keys = SyncCrypto.PinKeys(pin, name);
        await api.SetPin(SyncCrypto.Keys(a.RecoveryCode).Proof, name, keys.Auth, keys.Wrap(a.RecoveryCode), ct);
        store.SetUsername(name);
    }

    /// <summary>Joins an existing Mero ID with its username and PIN; this device's library is merged into it.</summary>
    public async Task LogIn(string username, string pin, CancellationToken ct = default)
    {
        var name = username.Trim().ToLowerInvariant();
        var keys = SyncCrypto.PinKeys(pin, name);
        var token = SyncCrypto.NewToken();
        var wrapped = await api.Login(name, keys.Auth, SyncCrypto.TokenHash(token), deviceName(), ct);
        string recovery;
        try { recovery = keys.Unwrap(wrapped); }
        catch (System.Security.Cryptography.CryptographicException) { throw new WrongPin(null); }
        await SwitchTo(new Account(recovery, token, name), ct);
    }

    /// <summary>Joins an existing Mero ID with its recovery code.</summary>
    public async Task LogInWithRecoveryCode(string code, CancellationToken ct = default)
    {
        var recovery = code.Trim();
        if (recovery.Length != 24 || !recovery.All(c => SyncCrypto.Alphabet.Contains(c))) throw new WrongPin(null);
        var token = SyncCrypto.NewToken();
        var username = await api.SignUp(SyncCrypto.Keys(recovery).Proof, SyncCrypto.TokenHash(token), deviceName(), ct);
        await SwitchTo(new Account(recovery, token, username), ct);
    }

    /// <summary>Joins the Mero ID a phone sealed to this computer ("Log in with your phone").</summary>
    public async Task LogInApproved(string recoveryCode, string token, string? username, CancellationToken ct = default) =>
        await SwitchTo(new Account(recoveryCode, token, username), ct);

    /// <summary>
    /// Moves this device to another Mero ID. What this device has is merged into it, never replaced; the Mero
    /// ID this device made by itself is deleted (its library lives on in this device and in the new one).
    /// </summary>
    private async Task SwitchTo(Account next, CancellationToken ct)
    {
        var old = store.Account();
        if (old != null && old.RecoveryCode == next.RecoveryCode)
        {
            store.Save(next);
            return;
        }
        store.Save(next);
        store.Since = 0;
        library.ClearSyncState();
        if (old != null) await Quietly(() => api.Delete(old.Token, ct));
        if (await sync.Sync(ct) is { } e) throw e;
    }

    private static async Task Quietly(Func<Task> action)
    {
        try { await action(); } catch (Exception e) when (e is not OperationCanceledException) { }
    }

    public Task<Me> Me(CancellationToken ct = default) => api.Me((Account ?? throw new LoggedOut()).Token, ct);
    public Task LogOutDevice(long sessionId, CancellationToken ct = default) => api.LogOut((Account ?? throw new LoggedOut()).Token, sessionId, ct);
    public Task LogOutOthers(CancellationToken ct = default) => api.LogOutOthers((Account ?? throw new LoggedOut()).Token, ct);

    /// <summary>Deletes the synced copy and every session; this library stays as it is. Sync stays off.</summary>
    public async Task TurnOff(CancellationToken ct = default)
    {
        var a = Account;
        if (a == null) return;
        try { await api.Delete(a.Token, ct); }
        catch (LoggedOut) { }
        store.Forget();
        store.State = SyncState.Off;
        library.ClearSyncState();
    }

    public string? RecoveryCode() => Account?.RecoveryCode;
}
