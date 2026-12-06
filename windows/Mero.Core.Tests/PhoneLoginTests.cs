using Mero.Core.Crypto;
using Mero.Core.Sync;
using Xunit;

namespace Mero.Core.Tests;

public class PhoneLoginTests
{
    private sealed class Phone : IMeroIdApi
    {
        public string? PcKey;
        public string? Sealed;
        public int Polls;
        public string? SeenToken;
        public Task<string?> SignUp(string proof, string sessionHash, string name, bool existing = false, CancellationToken ct = default) => throw new NotSupportedException();
        public Task<string> Login(string username, string auth, string sessionHash, string name, CancellationToken ct = default) => throw new NotSupportedException();
        public Task SetPin(string proof, string username, string auth, string wrapped, CancellationToken ct = default) => throw new NotSupportedException();
        public Task<Me> Me(string token, CancellationToken ct = default) => throw new NotSupportedException();
        public Task LogOut(string token, long sessionId, CancellationToken ct = default) => throw new NotSupportedException();
        public Task LogOutOthers(string token, CancellationToken ct = default) => throw new NotSupportedException();
        public Task Delete(string token, CancellationToken ct = default) => throw new NotSupportedException();
        public Task<ItemPage> Items(string token, long since, CancellationToken ct = default) => throw new NotSupportedException();
        public Task<long> Put(string token, IReadOnlyList<OutItem> items, CancellationToken ct = default) => throw new NotSupportedException();
        public Task<LoginRequestMade> CreateLoginRequest(string publicKey, string tokenHash, string name, CancellationToken ct = default)
        {
            PcKey = publicKey;
            return Task.FromResult(new LoginRequestMade("ABCD2345", long.MaxValue));
        }
        public Task<LoginApproved?> LoginResult(string token, string code, CancellationToken ct = default)
        {
            SeenToken = token;
            // the phone approves on the third look
            return Task.FromResult<LoginApproved?>(++Polls < 3 ? null : new LoginApproved(Sealed!, "sou"));
        }
    }

    [Fact] public async Task TheQrCarriesTheCodeAndKeyAndThePhonesSealedCodeComesBackOpened()
    {
        var phone = new Phone();
        var login = await PhoneLogin.Start(phone, "My PC");
        Assert.Equal($"https://meroapp.pages.dev/login/ABCD2345#{phone.PcKey}", login.Link);
        Assert.Equal(SyncCrypto.Check(phone.PcKey!), login.Check);
        phone.Sealed = SyncCrypto.SealTo(phone.PcKey!, "ABCDEFGHJKLMNPQRSTUVWXYZ");
        var done = await login.Wait(TimeSpan.FromMilliseconds(5));
        Assert.Equal("ABCDEFGHJKLMNPQRSTUVWXYZ", done!.RecoveryCode);
        Assert.Equal("sou", done.Username);
        Assert.Equal(done.Token, phone.SeenToken);
        Assert.Equal(3, phone.Polls);
    }

    [Fact] public async Task ARequestThatRunsOutReturnsNull()
    {
        var phone = new Phone();
        var login = await PhoneLogin.Start(phone, "My PC");
        Assert.Null(await login.Wait(TimeSpan.FromMilliseconds(5), clock: () => long.MaxValue));
    }
}
