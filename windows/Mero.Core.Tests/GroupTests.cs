using Mero.Core.Data;
using Mero.Core.Groups;
using Xunit;

namespace Mero.Core.Tests;

public class GroupMergeTests
{
    private static GroupStep Add(long seq, string id) => new(seq, "add", id);
    private static GroupStep Remove(long seq, string id) => new(seq, "remove", id);

    [Fact] public void AddsAppendInSeqOrder()
    {
        var m = GroupMerge.Merge([], [Add(1, "a"), Add(2, "b")], []);
        Assert.Equal(["a", "b"], m.SongIds);
        Assert.Equal(2, m.Added);
    }

    [Fact] public void LastStepPerSongWins()
    {
        Assert.Equal(["a"], GroupMerge.Merge(["a"], [Remove(5, "a"), Add(6, "a")], []).SongIds);
        Assert.Empty(GroupMerge.Merge(["a"], [Add(5, "a"), Remove(6, "a")], []).SongIds);
    }

    [Fact] public void LocalOrderIsKeptAndNewSongsGoToTheEnd()
    {
        var m = GroupMerge.Merge(["c", "a", "b"], [Add(9, "d"), Add(10, "a")], []);
        Assert.Equal(["c", "a", "b", "d"], m.SongIds);
        Assert.Equal(1, m.Added);
    }

    [Fact] public void ARemovedSongReAddedGoesToTheEnd() =>
        Assert.Equal(["b", "a"], GroupMerge.Merge(["a", "b"], [Remove(3, "a"), Add(4, "a")], []).SongIds);

    [Fact] public void PendingStepsApplyOnTopOfFetchedOnes() =>
        Assert.Equal(["b", "c"], GroupMerge.Merge(["a"], [Add(2, "b")], [new("remove", "a"), new("add", "c")]).SongIds);

    [Fact] public void DuplicateStepsAreHarmless() =>
        Assert.Equal(["a"], GroupMerge.Merge([], [Add(1, "a"), Add(1, "a")], []).SongIds);

    [Fact] public void RenameTakesTheLastNameAndCoverIsFlagged()
    {
        var m = GroupMerge.Merge([], [new(1, "rename", "X"), new(2, "cover", null), new(3, "rename", "Y")], []);
        Assert.Equal("Y", m.Name);
        Assert.True(m.CoverChanged);
    }

    [Fact] public void NoRenameAndNoCoverLeaveBothAlone()
    {
        var m = GroupMerge.Merge(["a"], [Add(1, "b")], []);
        Assert.Null(m.Name);
        Assert.False(m.CoverChanged);
    }

    [Fact] public void TenThousandAddsMergeQuickly()
    {
        var steps = Enumerable.Range(1, 10_000).Select(i => Add(i, "id" + i)).ToList();
        var t = System.Diagnostics.Stopwatch.StartNew();
        Assert.Equal(10_000, GroupMerge.Merge([], steps, []).SongIds.Count);
        Assert.True(t.ElapsedMilliseconds < 1000);
    }
}

public class GroupSyncTests : IDisposable
{
    /// <summary>A group on the share site held in memory: one ordered log, op ids deduplicated, pages of 1,000.</summary>
    private sealed class FakeGroupApi : IGroupApi
    {
        public readonly Dictionary<string, List<GroupStep>> Logs = [];
        public readonly Dictionary<string, string> Names = [];
        public readonly Dictionary<string, byte[]> Covers = [];
        private readonly Dictionary<string, HashSet<string>> _seen = [];
        public bool FailSteps, LoseNextSendReply;
        public Action? OnCreate;
        public readonly HashSet<string> Rejected = [];
        private int _next;

        public void Append(string code, string kind, string? value, string? opId = null)
        {
            opId ??= "srv-" + _next++;
            if (!(_seen.TryGetValue(code, out var set) ? set : _seen[code] = []).Add(opId)) return;
            var log = Logs[code];
            log.Add(new((log.Count == 0 ? 0 : log[^1].Seq) + 1, kind, value));
            if (kind == "rename" && value != null) Names[code] = value;
        }

        public Task<(string Code, long Head)> Create(string name, IReadOnlyList<string> ids, byte[]? cover, CancellationToken ct = default)
        {
            OnCreate?.Invoke(); OnCreate = null;
            if (name.Length > 80) throw new GroupRejected();
            var code = $"CODE{_next++:0000}";
            Logs[code] = []; Names[code] = name;
            foreach (var id in ids) Append(code, "add", id);
            return Task.FromResult((code, (long)Logs[code].Count));
        }

        public Task<GroupPage> Steps(string code, long since, CancellationToken ct = default)
        {
            if (FailSteps) throw new IOException("offline");
            if (!Logs.TryGetValue(code, out var log)) throw new GroupGone();
            var after = log.Where(s => s.Seq > since).ToList();
            return Task.FromResult(new GroupPage(Names[code], Covers.ContainsKey(code), log.Count == 0 ? 0 : log[^1].Seq, after.Take(1000).ToList(), after.Count > 1000));
        }

        public Task<long> Send(string code, IReadOnlyList<OutboxStep> steps, CancellationToken ct = default)
        {
            if (!Logs.ContainsKey(code)) throw new GroupGone();
            if (steps.Any(s => s.Value != null && Rejected.Contains(s.Value))) throw new GroupRejected();
            foreach (var s in steps) Append(code, s.Kind, s.Value, s.OpId);
            if (LoseNextSendReply) { LoseNextSendReply = false; throw new IOException("reply lost"); }
            return Task.FromResult(Logs[code][^1].Seq);
        }

        public Task<byte[]?> Cover(string code, CancellationToken ct = default) => Task.FromResult(Covers.GetValueOrDefault(code));
    }

    private readonly Db _db = Db.InMemory();
    private readonly Library _lib;
    private readonly FakeGroupApi _api = new();
    private readonly GroupSync _sync;
    private readonly HashSet<string> _unresolvable = [];
    private Action? _duringResolve;

    public GroupSyncTests()
    {
        _lib = new Library(_db);
        _sync = new GroupSync(_lib, _api, ids =>
        {
            _duringResolve?.Invoke(); _duringResolve = null;
            return Task.FromResult<IReadOnlyList<Song>>(ids.Where(i => !_unresolvable.Contains(i)).Select(S).ToList());
        }, (id, bytes) => "covers/" + id);
    }

    public void Dispose() => _db.Dispose();

    private static Song S(string id) => new(id, "Title " + id, "Artist", "", 100, null);
    private List<string> Ids(string playlist) => _lib.PlaylistSongIds(playlist);
    private List<string> Log(string code) => _api.Logs[code].Select(s => $"{s.Kind} {s.Value}").ToList();

    private async Task<(string Id, string Code)> GroupWith(params string[] songs)
    {
        var id = _lib.CreatePlaylist("Road trip");
        foreach (var s in songs) _lib.AddToPlaylist(id, S(s));
        await _sync.MakeGroup(id);
        return (id, _lib.GetPlaylist(id)!.GroupCode!);
    }

    [Fact] public async Task MakingAGroupUploadsTheSongsAndRecordsTheCode()
    {
        var id = _lib.CreatePlaylist("Road trip");
        _lib.AddToPlaylist(id, S("a")); _lib.AddToPlaylist(id, S("b"));
        var link = await _sync.MakeGroup(id);
        var p = _lib.GetPlaylist(id)!;
        Assert.Equal($"https://meroapp.pages.dev/g/{p.GroupCode}", link);
        Assert.Equal(["add a", "add b"], Log(p.GroupCode!));
        Assert.Equal(2, p.GroupSeq);
        Assert.Empty(_lib.Outbox(id));
    }

    [Fact] public async Task AnEditToAGroupPlaylistIsQueuedAndSent()
    {
        var (id, code) = await GroupWith("a", "b");
        _lib.AddToPlaylist(id, S("c"));
        Assert.Equal(["add"], _lib.Outbox(id).Select(o => o.Kind));
        await _sync.Sync(id);
        Assert.Equal("add c", Log(code)[^1]);
        Assert.Empty(_lib.Outbox(id));
        Assert.Equal(["a", "b", "c"], Ids(id));
    }

    [Fact] public async Task ARemovalAndARenameAreQueuedToo()
    {
        var (id, code) = await GroupWith("a", "b");
        _lib.RemoveFromPlaylist(id, "a");
        _lib.RenamePlaylist(id, "Night drive");
        await _sync.Sync(id);
        Assert.Equal(["remove a", "rename Night drive"], Log(code).TakeLast(2));
    }

    [Fact] public void EditsToOrdinaryPlaylistsQueueNothing()
    {
        var id = _lib.CreatePlaylist("Mine");
        _lib.AddToPlaylist(id, S("a")); _lib.RemoveFromPlaylist(id, "a"); _lib.RenamePlaylist(id, "Still mine");
        Assert.Empty(_lib.Outbox(id));
    }

    [Fact] public async Task AFriendsAddArrivesAndIsCounted()
    {
        var (id, code) = await GroupWith("a");
        _api.Append(code, "add", "d");
        Assert.Equal(1, await _sync.Sync(id));
        Assert.Equal(["a", "d"], Ids(id));
        Assert.Equal("Title d", _lib.GetSong("d")!.Title); // details fetched
    }

    [Fact] public async Task SongsFromFriendsAreAnnouncedWithThePlaylistsName()
    {
        var (id, code) = await GroupWith("a");
        var heard = new List<(string, int)>();
        _sync.Arrived += (n, c) => heard.Add((n, c));
        _api.Append(code, "add", "d"); _api.Append(code, "add", "e");
        await _sync.Sync(id); await _sync.Sync(id);
        Assert.Equal([("Road trip", 2)], heard);
    }

    [Fact] public async Task AYouTubeSongAddedWhileASyncIsRunningStaysPut()
    {
        var (id, code) = await GroupWith("a");
        _api.Append(code, "add", "d");
        _duringResolve = () => _lib.AddToPlaylist(id, S("c"));
        await _sync.Sync(id);
        Assert.Contains("c", Ids(id));
        Assert.Equal(["add"], _lib.Outbox(id).Select(o => o.Kind));
    }

    [Fact] public async Task AnEditMadeWhileAGroupIsBeingCreatedIsQueued()
    {
        var id = _lib.CreatePlaylist("Road trip");
        _lib.AddToPlaylist(id, S("a")); _lib.AddToPlaylist(id, S("b"));
        _api.OnCreate = () => { _lib.AddToPlaylist(id, S("c")); _lib.RemoveFromPlaylist(id, "a"); };
        await _sync.MakeGroup(id);
        var code = _lib.GetPlaylist(id)!.GroupCode!;
        await _sync.Sync(id);
        Assert.Equal(["add a", "add b", "add c", "remove a"], Log(code));
        Assert.Equal(["b", "c"], Ids(id));
    }

    [Fact] public async Task ALongNameIsShortenedToFitTheSite()
    {
        var id = _lib.CreatePlaylist(new string('x', 100));
        _lib.AddToPlaylist(id, S("a"));
        await _sync.MakeGroup(id);
        Assert.Equal(80, _api.Names[_lib.GetPlaylist(id)!.GroupCode!].Length);
    }

    [Fact] public async Task AStepTheSiteRejectsIsDroppedAndTheRestStillGo()
    {
        var (id, code) = await GroupWith("a");
        _api.Rejected.Add("badbadbadxx");
        _lib.AddToPlaylist(id, S("badbadbadxx")); _lib.AddToPlaylist(id, S("d"));
        await _sync.Sync(id);
        Assert.Equal("add d", Log(code)[^1]);
        Assert.DoesNotContain("add badbadbadxx", Log(code));
        Assert.Empty(_lib.Outbox(id));
        Assert.DoesNotContain(id, _sync.Failed);
    }

    [Fact] public async Task ResentOutboxStepsAreAppliedOnce()
    {
        var (id, code) = await GroupWith("a");
        _lib.AddToPlaylist(id, S("c"));
        _api.LoseNextSendReply = true;
        await Assert.ThrowsAsync<IOException>(() => _sync.Sync(id));
        await _sync.Sync(id);
        Assert.Single(Log(code), "add c");
        Assert.Equal(["a", "c"], Ids(id));
        Assert.Empty(_lib.Outbox(id));
    }

    [Fact] public async Task AFailedSyncLeavesThePlaylistUntouchedAndReportsFailure()
    {
        var (id, code) = await GroupWith("a");
        _api.Append(code, "add", "d");
        _api.FailSteps = true;
        await Assert.ThrowsAsync<IOException>(() => _sync.Sync(id));
        Assert.Equal(["a"], Ids(id));
        Assert.Contains(id, _sync.Failed);
        _api.FailSteps = false;
        await _sync.Sync(id);
        Assert.Equal(["a", "d"], Ids(id));
        Assert.DoesNotContain(id, _sync.Failed);
    }

    [Fact] public async Task JoiningPagesThroughMoreThan1000Steps()
    {
        _api.Logs["BIG"] = []; _api.Names["BIG"] = "Big";
        for (var i = 0; i < 1500; i++) _api.Append("BIG", "add", "id" + i);
        var id = await _sync.Join("BIG");
        Assert.Equal(1500, Ids(id).Count);
        Assert.Equal(1500, _lib.GetPlaylist(id)!.GroupSeq);
    }

    [Fact] public async Task APreviewNamesTheGroupAndCountsItsSongsWithoutJoining()
    {
        _api.Logs["P"] = []; _api.Names["P"] = "Party";
        _api.Append("P", "add", "a"); _api.Append("P", "add", "b");
        var p = await _sync.Preview("P");
        Assert.Equal("Party", p.Name);
        Assert.Equal(2, p.SongIds.Count);
        Assert.Empty(_lib.Playlists());
    }

    [Fact] public async Task JoiningAnUnknownCodeFailsWithoutCreatingAPlaylist()
    {
        await Assert.ThrowsAsync<GroupGone>(() => _sync.Join("NOPE"));
        Assert.Empty(_lib.Playlists());
    }

    [Fact] public async Task JoiningTwiceOpensTheSamePlaylist()
    {
        _api.Logs["J"] = []; _api.Names["J"] = "Joined"; _api.Append("J", "add", "a");
        Assert.Equal(await _sync.Join("J"), await _sync.Join("J"));
        Assert.Single(_lib.Playlists());
    }

    [Fact] public async Task ASongThatCannotBeResolvedIsKeptAsUnavailableAndFilledInLater()
    {
        _api.Logs["U"] = []; _api.Names["U"] = "U"; _api.Append("U", "add", "ghost");
        _unresolvable.Add("ghost");
        var id = await _sync.Join("U");
        Assert.Equal(["ghost"], Ids(id));
        Assert.Equal(Library.UnavailableSong, _lib.GetSong("ghost")!.Title);
        _unresolvable.Clear();
        _api.Append("U", "add", "x");
        await _sync.Sync(id);
        Assert.Equal("Title ghost", _lib.GetSong("ghost")!.Title);
    }

    [Fact] public async Task ARenameAndACoverFromAFriendArriveHere()
    {
        var (id, code) = await GroupWith("a");
        _api.Append(code, "rename", "Renamed");
        _api.Covers[code] = [1, 2, 3]; _api.Append(code, "cover", null);
        await _sync.Sync(id);
        var p = _lib.GetPlaylist(id)!;
        Assert.Equal("Renamed", p.Name);
        Assert.Equal("covers/" + id, p.CoverPath);
    }

    [Fact] public async Task LeavingKeepsTheSongsAndStopsSyncing()
    {
        var (id, code) = await GroupWith("a");
        _lib.AddToPlaylist(id, S("c"));
        await _sync.Leave(id);
        _api.Append(code, "add", "d");
        Assert.Equal(0, await _sync.Sync(id));
        Assert.Equal(["a", "c"], Ids(id));
        Assert.Null(_lib.GetPlaylist(id)!.GroupCode);
        Assert.Empty(_lib.Outbox(id));
    }

    [Fact] public void MoreThan999OutboxRowsCanBeClearedAtOnce()
    {
        var id = _lib.CreatePlaylist("Many");
        _lib.SetGroup(id, "X", 0);
        for (var i = 0; i < 1500; i++) _lib.QueueStep(id, "add", "id" + i);
        _lib.DeleteOutbox(_lib.Outbox(id).Select(o => o.OpId));
        Assert.Empty(_lib.Outbox(id));
    }
}

public class GroupLinkTests
{
    [Theory]
    [InlineData("https://meroapp.pages.dev/g/ABCD2345", "ABCD2345")]
    [InlineData("  https://MEROAPP.pages.dev/g/ABCD2345  ", "ABCD2345")]
    [InlineData("https://meroapp.pages.dev/p/ABCD2345", null)]
    [InlineData("http://meroapp.pages.dev/g/ABCD2345", null)]
    [InlineData("https://evil.example/g/ABCD2345", null)]
    [InlineData("https://meroapp.pages.dev/g/short", null)]
    [InlineData("mero://g/ABCD2345", "ABCD2345")]
    [InlineData("mero://p/ABCD2345", null)]
    [InlineData("mero://g/short", null)]
    [InlineData("not a link", null)]
    public void OnlyMerosOwnGroupLinksAreRecognised(string text, string? code) => Assert.Equal(code, GroupLink.Parse(text));
}
