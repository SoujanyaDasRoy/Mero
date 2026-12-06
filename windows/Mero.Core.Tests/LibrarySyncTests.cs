using Mero.Core.Crypto;
using Mero.Core.Data;
using Mero.Core.Sync;
using Xunit;

namespace Mero.Core.Tests;

/// <summary>The share site's Mero ID routes, held in memory: newest blob per slot, numbered, sessions by token.</summary>
sealed class FakeSite : IMeroIdApi
{
    public sealed class Acct(string proof)
    {
        public string Proof = proof;
        public Dictionary<string, (long Seq, OutItem Item)> Items = [];
        public long Head;
        public string? Username, Wrapped, Auth;
    }

    public List<Acct> Accounts = [];
    public Dictionary<string, Acct> Sessions = []; // token hash -> account
    public bool Offline;
    public int DayLeft = int.MaxValue;
    public int Writes;

    private Acct Of(string token) => Sessions.GetValueOrDefault(SyncCrypto.TokenHash(token)) ?? throw new LoggedOut();
    private void Guard() { if (Offline) throw new IOException("offline"); }

    public Task<string?> SignUp(string proof, string sessionHash, string name, bool existing = false, CancellationToken ct = default)
    {
        Guard();
        var a = Accounts.FirstOrDefault(x => x.Proof == proof);
        if (a == null && existing) throw new UnknownCode();
        if (a == null) Accounts.Add(a = new Acct(proof));
        Sessions[sessionHash] = a;
        return Task.FromResult(a.Username);
    }

    public Task<string> Login(string username, string auth, string sessionHash, string name, CancellationToken ct = default)
    {
        Guard();
        var a = Accounts.FirstOrDefault(x => x.Username == username) ?? throw new WrongPin(null);
        if (a.Auth != auth) throw new WrongPin(9);
        Sessions[sessionHash] = a;
        return Task.FromResult(a.Wrapped!);
    }

    public Task SetPin(string proof, string username, string auth, string wrapped, CancellationToken ct = default)
    {
        Guard();
        var a = Accounts.FirstOrDefault(x => x.Proof == proof) ?? throw new WrongPin(null);
        if (Accounts.Any(x => x != a && x.Username == username)) throw new UsernameTaken();
        (a.Username, a.Auth, a.Wrapped) = (username, auth, wrapped);
        return Task.CompletedTask;
    }

    public Task<Me> Me(string token, CancellationToken ct = default) { Guard(); var a = Of(token); return Task.FromResult(new Me(a.Username, Sessions.Where(s => s.Value == a).Select((s, i) => new Session(i, "device", 0, false)).ToList())); }
    public Task LogOut(string token, long sessionId, CancellationToken ct = default) { Guard(); Of(token); return Task.CompletedTask; }
    public Task LogOutOthers(string token, CancellationToken ct = default) { Guard(); Of(token); return Task.CompletedTask; }

    public Task Delete(string token, CancellationToken ct = default)
    {
        Guard();
        var a = Of(token);
        Accounts.Remove(a);
        foreach (var k in Sessions.Where(s => s.Value == a).Select(s => s.Key).ToList()) Sessions.Remove(k);
        return Task.CompletedTask;
    }

    public Task<ItemPage> Items(string token, long since, CancellationToken ct = default)
    {
        Guard();
        var a = Of(token);
        var items = a.Items.Values.Where(i => i.Seq > since).OrderBy(i => i.Seq).Take(1000).Select(i => new RemoteItem(i.Seq, i.Item.Blob)).ToList();
        return Task.FromResult(new ItemPage(a.Head, items));
    }

    public Task<long> Put(string token, IReadOnlyList<OutItem> items, CancellationToken ct = default)
    {
        Guard();
        var a = Of(token);
        if (items.Count > DayLeft) throw new Quota(0);
        DayLeft -= items.Count;
        foreach (var i in items)
        {
            if (a.Items.TryGetValue(i.Slot, out var cur) && cur.Item.Op == i.Op) continue;
            a.Items[i.Slot] = (++a.Head, i);
            Writes++;
        }
        return Task.FromResult(a.Head);
    }

    public Task<LoginRequestMade> CreateLoginRequest(string publicKey, string tokenHash, string name, CancellationToken ct = default) =>
        Task.FromResult(new LoginRequestMade("ABCD2345", 0));
    public Task<LoginApproved?> LoginResult(string token, string code, CancellationToken ct = default) => Task.FromResult<LoginApproved?>(null);
}

sealed class PlainBox : ISecretBox
{
    public string Seal(string plain) => plain;
    public string Open(string sealedText) => sealedText;
}

sealed class NoCovers : ICoverStore
{
    public byte[]? ForUpload(string? path) => null;
    public string? Save(string playlistId, byte[] jpeg) => null;
    public void Delete(string playlistId) { }
}

public sealed class LibrarySyncTests : IDisposable
{
    private readonly FakeSite _site = new();
    private readonly List<Device> _devices = [];
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "mero-test-" + Guid.NewGuid().ToString("N"));

    private sealed class Device
    {
        public Db Db = Db.InMemory();
        public Library Library;
        public MeroIdStore Store;
        public LibraryState State;
        public LibrarySync Sync;
        public MeroId Id;

        public Device(string name, FakeSite site, string dir)
        {
            Library = new Library(Db);
            Store = new MeroIdStore(Path.Combine(dir, name + ".json"), new PlainBox());
            State = new LibraryState(Library, new NoCovers(), () => Store.DeviceId);
            Sync = new LibrarySync(Library, site, State, Store);
            Id = new MeroId(site, Store, Library, Sync, () => name);
        }

        public List<string> Likes() => Library.LikedNow().Select(l => l.Song.Id).Order().ToList();
        public List<string> PlaylistIds(string pl) => Library.PlaylistSongs(pl).Select(s => s.Id).ToList();
    }

    private Device NewDevice(string name) { var d = new Device(name, _site, _dir); _devices.Add(d); return d; }
    public void Dispose() { foreach (var d in _devices) d.Db.Dispose(); try { Directory.Delete(_dir, true); } catch (IOException) { } }

    private static Song S(string id) => new(id, "Title " + id, "Artist", "Album", 100, null);

    private static async Task Ok(Task<Exception?> sync) => Assert.Null(await sync);

    [Fact] public async Task AnUpdatedDeviceMakesItsMeroIdByItselfAndCopiesItsLibraryIn()
    {
        var a = NewDevice("a");
        a.Library.SaveSongs([S("x"), S("y")]);
        a.Library.ToggleLiked(S("x"));
        var pl = a.Library.CreatePlaylist("Road trip");
        a.Library.AddToPlaylist(pl, S("y"));

        await a.Id.EnsureAndSync();

        Assert.Equal(SyncState.On, a.Store.State);
        Assert.NotNull(a.Store.Account());
        Assert.Single(_site.Accounts);
        Assert.True(_site.Accounts[0].Items.Count >= 3); // a like, the playlist and its song
    }

    [Fact] public async Task ASecondDeviceLoggingInGetsTheWholeLibraryAndUploadsNothingTwice()
    {
        var a = NewDevice("a");
        a.Library.SaveSongs([S("x"), S("y")]);
        a.Library.ToggleLiked(S("x"));
        var pl = a.Library.CreatePlaylist("Road trip");
        a.Library.AddToPlaylist(pl, S("y"));
        a.Library.AddToPlaylist(pl, S("x"));
        await a.Id.EnsureAndSync();

        var b = NewDevice("b");
        await b.Id.LogInWithRecoveryCode(a.Id.RecoveryCode()!);

        Assert.Equal(["x"], b.Likes());
        Assert.Equal(["y", "x"], b.PlaylistIds(pl));
        Assert.Equal("Road trip", b.Library.GetPlaylist(pl)!.Name);
        var writes = _site.Writes;
        await Ok(b.Sync.Sync());
        Assert.Equal(writes, _site.Writes); // nothing is sent twice
    }

    [Fact] public async Task ALikeAnUnlikeAndAPlaylistEditTravelBothWays()
    {
        var a = NewDevice("a"); var b = NewDevice("b");
        a.Library.SaveSongs([S("x"), S("y")]);
        await a.Id.EnsureAndSync();
        await b.Id.LogInWithRecoveryCode(a.Id.RecoveryCode()!);

        a.Library.ToggleLiked(S("x"));
        await Ok(a.Sync.Sync()); await Ok(b.Sync.Sync());
        Assert.Equal(["x"], b.Likes());

        b.Library.ToggleLiked(S("x")); // unlike on b
        await Ok(b.Sync.Sync()); await Ok(a.Sync.Sync());
        Assert.Empty(a.Likes());

        var pl = b.Library.CreatePlaylist("New");
        b.Library.AddToPlaylist(pl, S("y"));
        await Ok(b.Sync.Sync()); await Ok(a.Sync.Sync());
        Assert.Equal(["y"], a.PlaylistIds(pl));
        b.Library.RemoveFromPlaylist(pl, "y");
        await Ok(b.Sync.Sync()); await Ok(a.Sync.Sync());
        Assert.Empty(a.PlaylistIds(pl));
        b.Library.DeletePlaylist(pl);
        await Ok(b.Sync.Sync()); await Ok(a.Sync.Sync());
        Assert.Null(a.Library.GetPlaylist(pl));
    }

    [Fact] public async Task AnEditMadeOnThisDeviceSinceTheLastSyncBeatsTheOthers()
    {
        var a = NewDevice("a"); var b = NewDevice("b");
        a.Library.SaveSongs([S("x")]);
        var pl = a.Library.CreatePlaylist("Old name");
        await a.Id.EnsureAndSync();
        await b.Id.LogInWithRecoveryCode(a.Id.RecoveryCode()!);

        a.Library.RenamePlaylist(pl, "From A");
        await Ok(a.Sync.Sync());
        b.Library.RenamePlaylist(pl, "From B"); // b hasn't synced since
        await Ok(b.Sync.Sync());
        await Ok(a.Sync.Sync());

        Assert.Equal("From B", b.Library.GetPlaylist(pl)!.Name);
        Assert.Equal("From B", a.Library.GetPlaylist(pl)!.Name);
    }

    [Fact] public async Task PlaysFromAnotherDeviceArriveAndTheOwnAreNotCopiedBack()
    {
        var a = NewDevice("a"); var b = NewDevice("b");
        a.Library.SaveSongs([S("x")]);
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        a.Library.InsertPlayEvent(new PlayEvent("x", "artist", now, 90_000, 100_000, "USER_CHOSE", false, true));
        await a.Id.EnsureAndSync();
        await b.Id.LogInWithRecoveryCode(a.Id.RecoveryCode()!);

        var onB = b.Library.LastPlayEvents(10);
        Assert.Single(onB);
        Assert.Equal(a.Store.DeviceId, onB[0].Device);
        await Ok(a.Sync.Sync()); await Ok(b.Sync.Sync());
        Assert.Single(a.Library.LastPlayEvents(10));
        Assert.Single(b.Library.LastPlayEvents(10));
        Assert.Empty(b.State.Snapshot().Where(i => i.Kind == "plays")); // b's own snapshot has no plays of a's
    }

    [Fact] public async Task PreferencesOfTheAccountWinWhenADeviceJoins()
    {
        var a = NewDevice("a"); var b = NewDevice("b");
        a.Library.SetString("accent", "peach");
        await a.Id.EnsureAndSync();
        b.Library.SetString("accent", "violet");
        await b.Id.LogInWithRecoveryCode(a.Id.RecoveryCode()!);
        Assert.Equal("peach", b.Library.GetString("accent", ""));
    }

    [Fact] public async Task OfflineChangesAreSentWhenBackOnline()
    {
        var a = NewDevice("a");
        a.Library.SaveSongs([S("x")]);
        await a.Id.EnsureAndSync();
        a.Library.ToggleLiked(S("x"));
        _site.Offline = true;
        Assert.NotNull(await a.Sync.Sync());
        Assert.Equal("Not synced yet", a.Store.LastError);
        _site.Offline = false;
        await Ok(a.Sync.Sync());
        Assert.Null(a.Store.LastError);
    }

    [Fact] public async Task ALostReplyDoesntMakeTheSameChangeTwice()
    {
        var a = NewDevice("a");
        a.Library.SaveSongs([S("x")]);
        a.Library.ToggleLiked(S("x"));
        await a.Id.EnsureAndSync();
        var writes = _site.Writes;
        // The site had the batch but this device never heard: its baseline is lost, the change goes again.
        a.Library.ClearSyncState();
        await Ok(a.Sync.Sync());
        Assert.Equal(writes, _site.Writes);
    }

    [Fact] public async Task TheDailyAllowanceRunningOutStopsQuietlyAndCarriesOnLater()
    {
        var a = NewDevice("a");
        a.Library.SaveSongs(Enumerable.Range(1, 5).Select(i => S("s" + i)));
        foreach (var i in Enumerable.Range(1, 5)) a.Library.ToggleLiked(S("s" + i));
        _site.DayLeft = 0;
        await a.Id.Ensure();
        Assert.IsType<Quota>(await a.Sync.Sync());
        Assert.Equal("Copying continues tomorrow", a.Store.LastError);
        _site.DayLeft = int.MaxValue;
        await Ok(a.Sync.Sync());
        Assert.Equal(5, _site.Accounts[0].Items.Count);
    }

    [Fact] public async Task LoggedOutElsewhereStopsSyncingAndKeepsTheLibrary()
    {
        var a = NewDevice("a");
        a.Library.SaveSongs([S("x")]);
        a.Library.ToggleLiked(S("x"));
        await a.Id.EnsureAndSync();
        _site.Sessions.Clear();
        Assert.IsType<LoggedOut>(await a.Sync.Sync());
        Assert.Equal(SyncState.Off, a.Store.State);
        Assert.Null(a.Store.Account());
        Assert.Equal(["x"], a.Likes());
    }

    [Fact] public async Task TurningSyncOffDeletesTheSyncedCopyAndNothingOnTheDevice()
    {
        var a = NewDevice("a");
        a.Library.SaveSongs([S("x")]);
        a.Library.ToggleLiked(S("x"));
        await a.Id.EnsureAndSync();
        await a.Id.TurnOff();
        Assert.Empty(_site.Accounts);
        Assert.Equal(SyncState.Off, a.Store.State);
        Assert.Equal(["x"], a.Likes());
        await a.Id.Ensure();
        Assert.Empty(_site.Accounts); // still off after a restart
    }

    [Fact] public async Task ChoosingAUsernameAndPinLetsAnotherDeviceLogInWithThem()
    {
        var a = NewDevice("a"); var b = NewDevice("b");
        a.Library.SaveSongs([S("x")]);
        a.Library.ToggleLiked(S("x"));
        await a.Id.EnsureAndSync();
        await a.Id.SetCredentials("Sou.Jan", "123456");
        await b.Id.LogIn("sou.jan", "123456");
        Assert.Equal(["x"], b.Likes());
        await Assert.ThrowsAsync<WrongPin>(() => b.Id.LogIn("sou.jan", "000000"));
    }

    [Fact] public async Task ADeviceThatAlreadyMadeItsOwnMeroIdJoinsAnotherAndItsOwnIsDeleted()
    {
        var a = NewDevice("a"); var b = NewDevice("b");
        a.Library.SaveSongs([S("x"), S("z")]);
        a.Library.ToggleLiked(S("x"));
        await a.Id.EnsureAndSync();
        b.Library.SaveSongs([S("z")]);
        b.Library.ToggleLiked(S("z"));
        await b.Id.EnsureAndSync();
        Assert.Equal(2, _site.Accounts.Count);

        await b.Id.LogInWithRecoveryCode(a.Id.RecoveryCode()!);

        Assert.Single(_site.Accounts);
        Assert.Equal(["x", "z"], b.Likes());
        await Ok(a.Sync.Sync());
        Assert.Equal(["x", "z"], a.Likes());
    }

    [Fact] public async Task AMistypedRecoveryCodeMakesNoMeroIdAndKeepsTheDevicesOwn()
    {
        var b = NewDevice("b");
        await b.Id.EnsureAndSync();
        var mine = b.Store.Account()!.RecoveryCode;

        await Assert.ThrowsAsync<UnknownCode>(() => b.Id.LogInWithRecoveryCode(SyncCrypto.NewRecoveryCode()));

        Assert.Single(_site.Accounts);
        Assert.Equal(mine, b.Store.Account()!.RecoveryCode);
    }

    [Fact] public async Task MovingKeepsTheOldMeroIdWhileAnotherDeviceIsStillInIt()
    {
        var a = NewDevice("a"); var b = NewDevice("b"); var c = NewDevice("c");
        await a.Id.EnsureAndSync();
        await c.Id.EnsureAndSync();
        await b.Id.LogInWithRecoveryCode(c.Id.RecoveryCode()!); // c's Mero ID now has two devices
        Assert.Equal(2, _site.Accounts.Count);

        await b.Id.LogInWithRecoveryCode(a.Id.RecoveryCode()!);  // b leaves it for a's

        Assert.Equal(2, _site.Accounts.Count); // c is still in its own
        await Ok(c.Sync.Sync());
    }
}
