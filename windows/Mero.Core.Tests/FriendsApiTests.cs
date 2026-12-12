using System.Net;
using System.Text;
using Mero.Core.Friends;
using Xunit;

namespace Mero.Core.Tests;

public class FriendsApiTests
{
    sealed class Stub(params (HttpStatusCode Code, string Body)[] replies) : HttpMessageHandler
    {
        public readonly List<string> Bodies = [];
        private int _i;
        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage r, CancellationToken ct)
        {
            Bodies.Add(r.Content == null ? "" : await r.Content.ReadAsStringAsync(ct));
            var (code, body) = replies[Math.Min(_i++, replies.Length - 1)];
            return new HttpResponseMessage(code) { Content = new StringContent(body, Encoding.UTF8, "application/json") };
        }
    }

    private static (FriendsApi, Stub) Api(params (HttpStatusCode, string)[] replies)
    {
        var stub = new Stub(replies);
        return (new FriendsApi(new HttpClient(stub) { BaseAddress = new Uri("https://example.test") }), stub);
    }

    [Fact] public async Task OverviewReadsFriendsPresenceAndListening()
    {
        const string json = """
        {"now":1000,"me":{"code":"K7pQ2xMa","name":"Ann","username":null,"share":true},
         "friends":[{"id":2,"name":"Riya","username":"riya","sharing":true,"presence":{"video":"dQw4w9WgXcQ","title":"T","artist":"A","thumb":null,"dur":200000,"pos":5000,"playing":true,"at":990}},
                    {"id":3,"name":"Kabir","username":null,"sharing":false,"presence":null}],
         "incoming":[{"id":4,"name":"Ishaan","username":null}],"outgoing":[],"listenAsks":[{"id":3,"name":"Kabir","username":null}],"listeners":[],
         "following":{"id":2,"name":"Riya","username":"riya","state":"on"}}
        """;
        var (api, _) = Api((HttpStatusCode.OK, json));
        var o = await api.Overview("tok");
        Assert.Equal("K7pQ2xMa", o.Me.Code);
        Assert.Equal(2, o.Friends.Count);
        Assert.Equal(5000, o.Friends[0].Presence!.PositionMs);
        Assert.Null(o.Friends[1].Presence);
        Assert.Equal("Ishaan", o.Incoming.Single().Name);
        Assert.Equal(3, o.ListenAsks.Single().Id);
        Assert.True(o.Following!.Accepted);
        Assert.Equal(1, o.LiveCount());
    }

    [Fact] public async Task BareTextTriesUsernameThenCode()
    {
        var (api, stub) = Api((HttpStatusCode.NotFound, "{\"error\":\"unknown\"}"), (HttpStatusCode.OK, "{\"id\":2,\"state\":\"asked\"}"));
        Assert.False(await api.Ask("tok", "kabir123"));
        Assert.Contains("\"username\":\"kabir123\"", stub.Bodies[0]);
        Assert.Contains("\"code\":\"kabir123\"", stub.Bodies[1]);
    }

    [Fact] public async Task ALinkIsAlwaysACodeAndUnknownIsTyped()
    {
        var (api, stub) = Api((HttpStatusCode.NotFound, "{\"error\":\"unknown\"}"));
        await Assert.ThrowsAsync<UnknownFriend>(() => api.Ask("tok", "https://meroapp.pages.dev/f/K7pQ2xMa"));
        Assert.Single(stub.Bodies);
        Assert.Contains("\"code\":\"K7pQ2xMa\"", stub.Bodies[0]);
    }

    [Fact] public async Task AnEndedListenPollIsNull()
    {
        var (api, _) = Api((HttpStatusCode.NotFound, "{\"error\":\"ended\"}"));
        Assert.Null(await api.Poll("tok", 2));
    }

    [Theory]
    [InlineData("https://meroapp.pages.dev/f/K7pQ2xMa", "K7pQ2xMa")]
    [InlineData("mero://f/K7pQ2xMa/", "K7pQ2xMa")]
    [InlineData("K7pQ2xMa", "K7pQ2xMa")]
    [InlineData("https://meroapp.pages.dev/f/short", null)]
    [InlineData("not a code", null)]
    public void FriendLinksParse(string text, string? code) => Assert.Equal(code, FriendLink.Parse(text));
}
