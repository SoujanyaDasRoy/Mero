using Mero.Core.Crypto;
using Mero.Core.Data;
using Mero.Core.Sync;
using Xunit;

namespace Mero.Core.Tests;

/// <summary>
/// The C# client against a real share site (local `wrangler pages dev`, or live). Runs only when MERO_SITE is set,
/// e.g. MERO_SITE=http://127.0.0.1:8788. Deletes what it makes.
/// </summary>
public sealed class LiveSiteTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "mero-live-" + Guid.NewGuid().ToString("N"));
    private readonly List<Db> _dbs = [];

    public void Dispose() { foreach (var d in _dbs) d.Dispose(); try { Directory.Delete(_dir, true); } catch (IOException) { } }

    private (Library Lib, MeroIdStore Store, MeroId Id, LibrarySync Sync) Device(string name, string site)
    {
        var db = Db.InMemory(); _dbs.Add(db);
        var lib = new Library(db);
        var store = new MeroIdStore(Path.Combine(_dir, name + ".json"), new PlainBox());
        var api = new HttpMeroIdApi(new HttpClient { BaseAddress = new Uri(site) });
        var sync = new LibrarySync(lib, api, new LibraryState(lib, new NoCovers(), () => store.DeviceId), store);
        return (lib, store, new MeroId(api, store, lib, sync, () => name), sync);
    }

    [Fact] public async Task TwoDevicesShareALibraryThroughTheRealSite()
    {
        var site = Environment.GetEnvironmentVariable("MERO_SITE");
        if (string.IsNullOrEmpty(site)) return; // nothing to talk to: see the class comment

        var a = Device("A PC", site);
        var song = new Song("dQw4w9WgXcQ", "Song ünïcode ✓", "Artist", "Album", 213, "https://i.ytimg.com/x.jpg");
        a.Lib.SaveSongs([song]);
        a.Lib.ToggleLiked(song);
        var pl = a.Lib.CreatePlaylist("Live test");
        a.Lib.AddToPlaylist(pl, song);
        a.Lib.SetString("accent", "peach");
        await a.Id.EnsureAndSync();

        var b = Device("B PC", site);
        await b.Id.LogInWithRecoveryCode(a.Id.RecoveryCode()!);
        Assert.Equal("dQw4w9WgXcQ", Assert.Single(b.Lib.LikedNow()).Song.Id);
        Assert.Equal("Song ünïcode ✓", b.Lib.GetSong("dQw4w9WgXcQ")!.Title);
        Assert.Equal(["dQw4w9WgXcQ"], b.Lib.PlaylistSongs(pl).Select(s => s.Id));
        Assert.Equal("peach", b.Lib.GetString("accent", ""));

        var user = "mero.live." + Guid.NewGuid().ToString("N")[..8];
        await a.Id.SetCredentials(user, "123456");
        var c = Device("C PC", site);
        await c.Id.LogIn(user, "123456");
        Assert.Single(c.Lib.LikedNow());
        await Assert.ThrowsAsync<WrongPin>(() => Device("D PC", site).Id.LogIn(user, "000000"));

        var api = new HttpMeroIdApi(new HttpClient { BaseAddress = new Uri(site) });
        var pc = SyncCrypto.LoginKeys.Generate();
        var token = SyncCrypto.NewToken();
        var req = await api.CreateLoginRequest(pc.PublicKey, SyncCrypto.TokenHash(token), "Live PC");
        Assert.Equal(8, req.Code.Length);
        Assert.Null(await api.LoginResult(token, req.Code)); // waiting for a phone

        var me = await a.Id.Me();
        Assert.Equal(user, me.Username);
        Assert.True(me.Sessions.Count >= 3);

        await a.Id.TurnOff();
        await Assert.ThrowsAnyAsync<LoggedOut>(() => b.Id.Me());
    }
}
