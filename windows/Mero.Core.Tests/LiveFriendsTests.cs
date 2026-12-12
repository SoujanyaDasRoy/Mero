using Mero.Core.Crypto;
using Mero.Core.Friends;
using Mero.Core.Sync;
using Xunit;

namespace Mero.Core.Tests;

/// <summary>Friends and Listen Along, C# client against a real share site. Runs only when MERO_SITE is set. Deletes what it makes.</summary>
public sealed class LiveFriendsTests
{
    private static async Task<string> Account(HttpMeroIdApi ids, string name)
    {
        var token = SyncCrypto.NewToken();
        await ids.SignUp(SyncCrypto.Keys(SyncCrypto.NewRecoveryCode()).Proof, SyncCrypto.TokenHash(token), name);
        return token;
    }

    [Fact] public async Task TwoPeopleBecomeFriendsAndOneListensAlong()
    {
        var site = Environment.GetEnvironmentVariable("MERO_SITE");
        if (string.IsNullOrEmpty(site)) return;
        var http = new HttpClient { BaseAddress = new Uri(site) };
        var ids = new HttpMeroIdApi(http);
        var api = new FriendsApi(http);
        var a = await Account(ids, "A PC");
        var b = await Account(ids, "B phone");
        try
        {
            await api.SetMe(a, name: "Ann");
            var mine = await api.Overview(a);
            Assert.False(await api.Ask(b, FriendLink.For(mine.Me.Code)));
            var incoming = (await api.Overview(a)).Incoming.Single();
            await api.Accept(a, incoming.Id);
            var bView = await api.Overview(b);
            var ann = bView.Friends.Single();
            Assert.Equal("Ann", ann.Name);

            Assert.Equal(0, await api.PutPresence(a, "dQw4w9WgXcQ", "Never", "Rick", null, 213_000, 5_000, true));
            await api.AskToListen(b, ann.Id);
            Assert.False((await api.Poll(b, ann.Id))!.Value.Accepted);
            await api.AllowListen(a, incoming.Id);
            var poll = (await api.Poll(b, ann.Id))!.Value;
            Assert.True(poll.Accepted);
            Assert.Equal(ListenAction.Play, ListenAlong.Next(poll.Host, poll.Now, new MyPlayback(null, 0, false)).Action);
            Assert.Equal(1, await api.PutPresence(a, "dQw4w9WgXcQ", "Never", "Rick", null, 213_000, 9_000, false));

            await api.EndListen(a, incoming.Id);
            Assert.Null(await api.Poll(b, ann.Id));
            await api.Remove(b, ann.Id);
            Assert.Empty((await api.Overview(a)).Friends);
        }
        finally
        {
            await ids.Delete(a);
            await ids.Delete(b);
        }
    }
}
