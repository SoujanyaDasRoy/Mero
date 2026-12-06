using Mero.Core.Data;

namespace Mero.Core.Groups;

/// <summary>A group seen from its link before joining.</summary>
public sealed record GroupPreview(string Name, IReadOnlyList<string> SongIds, bool HasCover);

/// <summary>
/// Keeps group playlists the same on every member's device. Edits wait in the outbox until the share site accepts them; a
/// sync sends them, fetches everyone else's steps and merges. A failed sync changes nothing: it is only "not up to date yet".
/// </summary>
public sealed class GroupSync(Library library, IGroupApi api, Func<IReadOnlyList<string>, Task<IReadOnlyList<Song>>> resolve, Func<string, byte[], string?> saveCover)
{
    private readonly Dictionary<string, SemaphoreSlim> _locks = [];
    private readonly HashSet<string> _failed = [];

    /// <summary>Group playlists whose last sync failed.</summary>
    public IReadOnlyCollection<string> Failed { get { lock (_failed) return [.. _failed]; } }

    /// <summary>Raised with (playlist name, songs that arrived from friends) after a sync that brought any.</summary>
    public event Action<string, int>? Arrived;

    private SemaphoreSlim LockFor(string id)
    {
        lock (_locks) return _locks.TryGetValue(id, out var l) ? l : _locks[id] = new SemaphoreSlim(1, 1);
    }

    /// <summary>False for a step the site could never accept; those are dropped rather than left to block the outbox.</summary>
    internal static bool IsSendable(OutboxStep s) => s.Kind switch
    {
        "add" or "remove" => !string.IsNullOrWhiteSpace(s.Value),
        "rename" => !string.IsNullOrWhiteSpace(s.Value) && s.Value.Trim().Length <= HttpGroupApi.MaxName,
        _ => false,
    };

    /// <summary>Turns a playlist into a group playlist; the link to send friends.</summary>
    public async Task<string> MakeGroup(string playlistId, CancellationToken ct = default)
    {
        var gate = LockFor(playlistId);
        await gate.WaitAsync(ct);
        try
        {
            var playlist = library.GetPlaylist(playlistId) ?? throw new InvalidOperationException("No such playlist");
            if (playlist.GroupCode is { } existing) return HttpGroupApi.Link(existing);
            var uploaded = library.PlaylistSongIds(playlistId);
            if (uploaded.Count == 0) throw new InvalidOperationException("Add a song first");
            var name = playlist.Name.Trim();
            var (code, head) = await api.Create(name[..Math.Min(name.Length, HttpGroupApi.MaxName)], uploaded, null, ct);
            // Edits made while the group was being created had no group to go to: queue the difference now.
            library.Db.Tx(() =>
            {
                library.SetGroup(playlistId, code, head);
                var now = library.PlaylistSongIds(playlistId);
                foreach (var id in now.Except(uploaded)) library.QueueStep(playlistId, "add", id);
                foreach (var id in uploaded.Except(now)) library.QueueStep(playlistId, "remove", id);
            });
            return HttpGroupApi.Link(code);
        }
        finally { gate.Release(); }
    }

    /// <summary>What a group link holds, without joining it.</summary>
    public async Task<GroupPreview> Preview(string code, CancellationToken ct = default)
    {
        var pages = await FetchAll(code, 0, ct);
        return new GroupPreview(pages[0].Name, GroupMerge.Merge([], pages.SelectMany(p => p.Steps), []).SongIds, pages[0].HasCover);
    }

    /// <summary>Joins the group behind the code; the local playlist's id (the existing one if already joined).</summary>
    public async Task<string> Join(string code, CancellationToken ct = default)
    {
        if (library.PlaylistByGroup(code) is { } have) return have.Id;
        var pages = await FetchAll(code, 0, ct);
        var id = library.CreatePlaylist(pages[0].Name);
        try
        {
            await Apply(id, code, pages, ct);
            if (pages[0].HasCover) await DownloadCover(id, code, ct);
        }
        catch
        {
            library.DeletePlaylist(id);
            throw;
        }
        return id;
    }

    /// <summary>Sends this PC's edits and takes in everyone else's; how many songs arrived.</summary>
    public async Task<int> Sync(string playlistId, CancellationToken ct = default)
    {
        var gate = LockFor(playlistId);
        await gate.WaitAsync(ct);
        try
        {
            var playlist = library.GetPlaylist(playlistId);
            if (playlist?.GroupCode is not { } code) return 0;
            try
            {
                await Send(code, library.Outbox(playlistId), ct);
                var pages = await FetchAll(code, playlist.GroupSeq, ct);
                var merged = await Apply(playlistId, code, pages, ct);
                if (merged.CoverChanged) await DownloadCover(playlistId, code, ct);
                if (merged.Added > 0) Arrived?.Invoke(merged.Name ?? playlist.Name, merged.Added);
                lock (_failed) _failed.Remove(playlistId);
                return merged.Added;
            }
            catch
            {
                lock (_failed) _failed.Add(playlistId);
                throw;
            }
        }
        finally { gate.Release(); }
    }

    /// <summary>Syncs every group playlist; how many songs arrived in all. One failing group does not stop the others.</summary>
    public async Task<int> SyncAll(CancellationToken ct = default)
    {
        var total = 0;
        foreach (var p in library.GroupPlaylists())
        {
            try { total += await Sync(p.Id, ct); }
            catch (Exception e) when (e is IOException or HttpRequestException or GroupGone or GroupRejected or TaskCanceledException && !ct.IsCancellationRequested) { }
        }
        return total;
    }

    /// <summary>Stops syncing; the songs stay as an ordinary playlist.</summary>
    public async Task Leave(string playlistId)
    {
        var gate = LockFor(playlistId);
        await gate.WaitAsync();
        try
        {
            library.SetGroup(playlistId, null, 0);
            library.DeleteOutboxOf(playlistId);
            lock (_failed) _failed.Remove(playlistId);
        }
        finally { gate.Release(); }
    }

    /// <summary>
    /// Sends the steps and clears them from the outbox. A step the site would refuse is dropped first; if the site still
    /// refuses the batch, the steps go one by one and only the refused one is dropped, so one bad step never stops a playlist
    /// syncing. Any other failure keeps them for next time.
    /// </summary>
    private async Task Send(string code, List<OutboxStep> steps, CancellationToken ct)
    {
        var bad = steps.Where(s => !IsSendable(s)).ToList();
        if (bad.Count > 0) library.DeleteOutbox(bad.Select(s => s.OpId));
        var good = steps.Except(bad).Where(s => s.Kind != "cover").ToList();
        if (good.Count == 0) return;
        try
        {
            await api.Send(code, good, ct);
            library.DeleteOutbox(good.Select(s => s.OpId));
            return;
        }
        catch (GroupRejected) { }
        foreach (var step in good)
        {
            try { await api.Send(code, [step], ct); }
            catch (GroupRejected) { }
            library.DeleteOutbox([step.OpId]);
        }
    }

    private async Task<List<GroupPage>> FetchAll(string code, long since, CancellationToken ct)
    {
        var pages = new List<GroupPage>();
        var from = since;
        GroupPage page;
        do
        {
            page = await api.Steps(code, from, ct);
            pages.Add(page);
            from = page.Steps.Count > 0 ? page.Steps[^1].Seq : from;
        } while (page.More && page.Steps.Count > 0);
        return pages;
    }

    /// <summary>
    /// Fetches details for songs this PC has not got (a network call, first, outside any transaction), then merges and writes
    /// the playlist in one transaction so an edit made meanwhile is never overwritten.
    /// </summary>
    private async Task<Merged> Apply(string playlistId, string code, List<GroupPage> pages, CancellationToken ct)
    {
        var steps = pages.SelectMany(p => p.Steps).ToList();
        var candidates = steps.Where(s => s.Kind == "add" && s.Value != null).Select(s => s.Value!).Concat(library.PlaylistSongIds(playlistId))
            .Distinct().Where(library.SongNeedsDetails).ToList();
        if (candidates.Count > 0)
            foreach (var song in await resolve(candidates)) library.FillPlaceholder(song);

        Merged? merged = null;
        library.Db.Tx(() =>
        {
            var pending = library.Outbox(playlistId).Where(s => s.Kind != "cover").Select(s => new PendingStep(s.Kind, s.Value));
            merged = GroupMerge.Merge(library.PlaylistSongIds(playlistId), steps, pending);
            var seq = steps.Count > 0 ? steps[^1].Seq : library.GetPlaylist(playlistId)?.GroupSeq ?? 0;
            library.ApplyGroupState(playlistId, merged.SongIds, merged.Name, code, seq);
        });
        return merged!;
    }

    private async Task DownloadCover(string playlistId, string code, CancellationToken ct)
    {
        if (await api.Cover(code, ct) is { } bytes && saveCover(playlistId, bytes) is { } path) library.SetPlaylistCover(playlistId, path);
    }
}
