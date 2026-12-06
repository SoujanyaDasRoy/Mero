using Mero.Core.Data;
using Mero.Core.Groups;
using Xunit;

namespace Mero.Core.Tests;

/// <summary>Two libraries sharing a playlist through a real share site. Runs only when MERO_SITE is set (a local wrangler pages dev).</summary>
public class LiveGroupTests
{
    private static Song S(string id) => new(id, "Title " + id, "Artist", "", 100, null);

    [Fact] public async Task TwoPcsShareAGroupPlaylistThroughTheRealSite()
    {
        if (Environment.GetEnvironmentVariable("MERO_SITE") is not { Length: > 0 } site) return;
        var api = HttpGroupApi.Create(new Uri(site));
        using var dbA = Db.InMemory(); using var dbB = Db.InMemory();
        var a = new Library(dbA); var b = new Library(dbB);
        GroupSync Make(Library l) => new(l, api, ids => Task.FromResult<IReadOnlyList<Song>>(ids.Select(S).ToList()), (id, bytes) => null);
        var syncA = Make(a); var syncB = Make(b);

        var id = a.CreatePlaylist("Live group");
        a.AddToPlaylist(id, S("dQw4w9WgXcQ")); a.AddToPlaylist(id, S("9bZkp7q19f0"));
        var code = GroupLink.Parse(await syncA.MakeGroup(id))!;

        var joined = await syncB.Join(code);
        Assert.Equal(["dQw4w9WgXcQ", "9bZkp7q19f0"], b.PlaylistSongIds(joined));

        b.AddToPlaylist(joined, S("kJQP7kiw5Fk"));
        a.RemoveFromPlaylist(id, "9bZkp7q19f0");
        await syncB.Sync(joined);
        await syncA.Sync(id);
        await syncB.Sync(joined);
        Assert.Equal(["dQw4w9WgXcQ", "kJQP7kiw5Fk"], a.PlaylistSongIds(id));
        Assert.Equal(["dQw4w9WgXcQ", "kJQP7kiw5Fk"], b.PlaylistSongIds(joined));
    }
}
