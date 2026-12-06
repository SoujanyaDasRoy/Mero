using System.Net;
using System.Text;
using Mero.Core.Sync;
using Xunit;

namespace Mero.Core.Tests;

public class MeroIdApiTests
{
    sealed class Stub(HttpStatusCode code, string body) : HttpMessageHandler
    {
        public HttpRequestMessage? Seen;
        public string? SeenBody;
        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            Seen = request;
            SeenBody = request.Content == null ? null : await request.Content.ReadAsStringAsync(ct);
            return new HttpResponseMessage(code) { Content = new StringContent(body, Encoding.UTF8, "application/json") };
        }
    }

    static (HttpMeroIdApi api, Stub stub) Api(HttpStatusCode code, string body)
    {
        var stub = new Stub(code, body);
        return (new HttpMeroIdApi(new HttpClient(stub) { BaseAddress = new Uri("https://example.test") }), stub);
    }

    [Fact] public async Task SignUpSendsProofAndReturnsUsername()
    {
        var (api, stub) = Api(HttpStatusCode.Created, "{\"username\":null}");
        Assert.Null(await api.SignUp("p", "s", "My PC"));
        Assert.Contains("\"existing\":false", stub.SeenBody);
        Assert.Equal("/api/id", stub.Seen!.RequestUri!.AbsolutePath);
        Assert.Contains("\"proof\":\"p\"", stub.SeenBody);
    }

    [Fact] public async Task ItemsSendsBearerAndParsesPage()
    {
        var (api, stub) = Api(HttpStatusCode.OK, "{\"head\":9,\"items\":[{\"seq\":8,\"blob\":\"b1\"},{\"seq\":9,\"blob\":\"b2\"}]}");
        var page = await api.Items("tok", 5);
        Assert.Equal("Bearer tok", stub.Seen!.Headers.Authorization!.ToString());
        Assert.Equal("?since=5", stub.Seen.RequestUri!.Query);
        Assert.Equal(9, page.Head);
        Assert.Equal(["b1", "b2"], page.Items.Select(i => i.Blob));
    }

    [Fact] public async Task PutPostsItemsAndReturnsHead()
    {
        var (api, stub) = Api(HttpStatusCode.OK, "{\"head\":12}");
        Assert.Equal(12, await api.Put("tok", [new OutItem("slot1", "op1", "blob1")]));
        Assert.Contains("\"slot\":\"slot1\"", stub.SeenBody);
        Assert.Contains("\"op\":\"op1\"", stub.SeenBody);
    }

    [Fact] public async Task Unauthorised401IsLoggedOut() =>
        await Assert.ThrowsAsync<LoggedOut>(() => Api(HttpStatusCode.Unauthorized, "{\"error\":\"unauthorised\"}").api.Items("t", 0));

    [Fact] public async Task Wrong401CarriesTriesLeft()
    {
        var e = await Assert.ThrowsAsync<WrongPin>(() => Api(HttpStatusCode.Unauthorized, "{\"error\":\"wrong\",\"left\":7}").api.Login("u", "a", "s", "n"));
        Assert.Equal(7, e.Left);
    }

    [Fact] public async Task Conflict409IsUsernameTaken() =>
        await Assert.ThrowsAsync<UsernameTaken>(() => Api(HttpStatusCode.Conflict, "{}").api.SetPin("p", "u", "a", "w"));

    [Fact] public async Task UnknownRecoveryCodeIsNotAGenericGone() =>
        await Assert.ThrowsAsync<UnknownCode>(() => Api(HttpStatusCode.NotFound, "{\"error\":\"unknown\"}").api.SignUp("p", "s", "PC", existing: true));

    [Fact] public async Task NotFound404IsGone() =>
        await Assert.ThrowsAsync<Gone>(() => Api(HttpStatusCode.NotFound, "{\"error\":\"gone\"}").api.LoginResult("tok", "ABCD2345"));

    [Fact] public async Task Locked429CarriesRetryAt()
    {
        var e = await Assert.ThrowsAsync<Locked>(() => Api((HttpStatusCode)429, "{\"error\":\"locked\",\"retryAt\":123}").api.Login("u", "a", "s", "n"));
        Assert.Equal(123, e.RetryAt);
    }

    [Fact] public async Task Quota429CarriesRetryAt()
    {
        var e = await Assert.ThrowsAsync<Quota>(() => Api((HttpStatusCode)429, "{\"error\":\"quota\",\"retryAt\":456}").api.Put("t", []));
        Assert.Equal(456, e.RetryAt);
    }

    [Fact] public async Task LoginResultWaitingIsNull() =>
        Assert.Null(await Api(HttpStatusCode.OK, "{\"status\":\"waiting\"}").api.LoginResult("tok", "ABCD2345"));

    [Fact] public async Task LoginResultReturnsSealedAndUsername()
    {
        var r = await Api(HttpStatusCode.OK, "{\"sealed\":\"zz\",\"username\":\"sou\"}").api.LoginResult("tok", "ABCD2345");
        Assert.Equal(("zz", "sou"), (r!.Sealed, r.Username));
    }

    [Fact] public async Task MeParsesSessions()
    {
        var me = await Api(HttpStatusCode.OK, "{\"username\":\"sou\",\"sessions\":[{\"id\":1,\"name\":\"Phone\",\"seen\":5,\"current\":false},{\"id\":2,\"name\":\"PC\",\"seen\":6,\"current\":true}]}").api.Me("t");
        Assert.Equal("sou", me.Username);
        Assert.Equal(["Phone", "PC"], me.Sessions.Select(s => s.Name));
        Assert.True(me.Sessions[1].Current);
    }
}
