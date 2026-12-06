using Mero.Core.Data;

namespace Mero.Core.Sync;

/// <summary>
/// Keeps the library in step with the Mero ID's encrypted copy on the share site. Same algorithm as the phone's
/// LibrarySync.kt: pull and apply what other devices changed (unless this device changed the same thing since
/// the last sync), then push every item whose content differs from the baseline; a thing gone from the library
/// goes as a tombstone. The baseline moves only after the site accepted a batch.
/// </summary>
public sealed class LibrarySync(Library library, IMeroIdApi api, LibraryState state, MeroIdStore store, Func<long>? clock = null)
{
    public const int MaxPushItems = 1000;
    public const int MaxPushChars = 900_000;

    private readonly SemaphoreSlim _lock = new(1, 1);
    private long Now() => clock?.Invoke() ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    /// <summary>Runs a sync; returns the failure instead of throwing, and records it for Settings.</summary>
    public async Task<Exception?> Sync(CancellationToken ct = default)
    {
        await _lock.WaitAsync(ct);
        try
        {
            var account = store.Account();
            if (account == null) return null;
            Exception? failure = null;
            try { await Run(account, ct); }
            catch (Exception e) when (e is not OperationCanceledException) { failure = e; }
            store.LastError = failure switch
            {
                null => null,
                Quota => "Copying continues tomorrow",
                LoggedOut => "This device was logged out",
                _ => "Not synced yet",
            };
            if (failure == null) store.LastSynced = Now();
            if (failure is LoggedOut)
            {
                // Logged out from another device or the Mero ID was deleted: stop, keep the library as it is.
                store.Forget();
                store.State = SyncState.Off;
                library.ClearSyncState();
            }
            return failure;
        }
        finally { _lock.Release(); }
    }

    private async Task Run(Account account, CancellationToken ct)
    {
        var keys = Crypto.SyncCrypto.Keys(account.RecoveryCode);
        var baseline = library.SyncState().ToDictionary(r => r.Slot);
        var changed = new Dictionary<string, SyncRow>(); // only these are written back: the baseline can be thousands of rows
        void SetBase(SyncRow r) { baseline[r.Slot] = r; changed[r.Slot] = r; }
        string SlotOf(SyncItem i) => keys.Slot(i.Kind, i.Key);

        // 1. pull
        var before = state.Snapshot(Now()).ToDictionary(SlotOf);
        var applied = new Dictionary<string, SyncItem>();
        var since = store.Since;
        while (true)
        {
            var page = await api.Items(account.Token, since, ct);
            foreach (var r in page.Items)
            {
                var item = keys.OpenOrNull(r.Blob) is { } json ? SyncItem.Parse(json) : null;
                if (item == null) continue;
                var slot = SlotOf(item);
                if (!state.IsOwn(item))
                {
                    state.Apply(item); // another device's plays: only that device writes them
                    continue;
                }
                var local = before.GetValueOrDefault(slot)?.Hash;
                var known = baseline.GetValueOrDefault(slot)?.Hash;
                var untouched = local == known || (item.Kind == "pref" && known == null);
                if (local == item.Hash) SetBase(new SyncRow(slot, item.Kind, item.Key, item.Hash));
                else if (untouched)
                {
                    state.Apply(item);
                    applied[slot] = item;
                }
            }
            since = page.Items.Count > 0 ? page.Items[^1].Seq : since;
            if (page.Items.Count == 0 || since >= page.Head) break;
        }

        // What the library looks like now, after the remote changes. The baseline for an applied slot is the
        // library's own reading of it, so a value stored slightly differently here is not sent back as an edit.
        var after = state.Snapshot(Now()).ToDictionary(SlotOf);
        foreach (var (slot, item) in applied)
            SetBase(new SyncRow(slot, item.Kind, item.Key, after.TryGetValue(slot, out var a) ? a.Hash : Tombstone(item.Kind, item.Key)));
        library.PutSyncState(changed.Values);
        store.Since = since;

        // 2. push
        var outgoing = new List<(string Slot, SyncItem Item)>();
        foreach (var (slot, item) in after)
            if (baseline.GetValueOrDefault(slot)?.Hash != item.Hash) outgoing.Add((slot, item));
        foreach (var b in baseline.Values)
            if (!after.ContainsKey(b.Slot) && b.Hash != Tombstone(b.Kind, b.Key)) outgoing.Add((b.Slot, new SyncItem(b.Kind, b.Key, null)));

        var batch = new List<(string Slot, SyncItem Item)>();
        var blobs = new List<OutItem>();
        var chars = 0;
        async Task Flush()
        {
            if (blobs.Count == 0) return;
            await api.Put(account.Token, blobs, ct);
            library.PutSyncState(batch.Select(x => new SyncRow(x.Slot, x.Item.Kind, x.Item.Key, x.Item.Hash)));
            batch = []; blobs = []; chars = 0;
        }
        foreach (var (slot, item) in outgoing)
        {
            var blob = keys.Seal(item.Json(Now()));
            if (blobs.Count == MaxPushItems || chars + blob.Length > MaxPushChars) await Flush();
            batch.Add((slot, item));
            // The same content always gets the same op, so a batch resent after a lost reply changes nothing.
            blobs.Add(new OutItem(slot, item.Hash[..32], blob));
            chars += blob.Length + 64;
        }
        await Flush();
    }

    private static string Tombstone(string kind, string key) => SyncItem.HashOf(kind, key, null);
}
