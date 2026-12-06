using Mero.Core.Crypto;
using Xunit;

namespace Mero.Core.Tests;

public class SyncCryptoTests
{
    const string R = "ABCDEFGHJKLMNPQRSTUVWXYZ";

    [Fact] public void ProofMatchesVector() =>
        Assert.Equal("qkrRdOPVXUixDae-7fgNurQSPRTgfmZ2QVhJ2fiE3DY", SyncCrypto.Keys(R).Proof);

    [Fact] public void SlotMatchesVector() =>
        Assert.Equal("tuajHreRB8fWpD-Z71XY4O", SyncCrypto.Keys(R).Slot("like", "dQw4w9WgXcQ"));

    [Fact] public void PinAuthMatchesVector() =>
        Assert.Equal("oHlZLOW73pr5wlQwCChtjHV47EZK-kagUuALN07ug2I", SyncCrypto.PinKeys("123456", "sou.jan").Auth);

    [Fact] public void PinAuthIgnoresUsernameCase() =>
        Assert.Equal(SyncCrypto.PinKeys("123456", "sou.jan").Auth, SyncCrypto.PinKeys("123456", " Sou.Jan ").Auth);

    [Fact] public void CheckMatchesVector() =>
        Assert.Equal("3023", SyncCrypto.Check("B" + new string('A', 86)));

    [Fact] public void TokenHashMatchesVector() =>
        Assert.Equal("9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08", SyncCrypto.TokenHash("test"));

    [Fact] public void SealThenOpenRoundTrips()
    {
        var k = SyncCrypto.Keys(R);
        var blob = k.Seal("{\"k\":\"like\"}");
        Assert.Equal("{\"k\":\"like\"}", k.Open(blob));
        Assert.NotEqual(blob, k.Seal("{\"k\":\"like\"}")); // fresh nonce each time
    }

    [Fact] public void OpenWithAnotherCodeFails()
    {
        var blob = SyncCrypto.Keys(R).Seal("x");
        Assert.Null(SyncCrypto.Keys("ZZZZZZZZZZZZZZZZZZZZZZZZ").OpenOrNull(blob));
    }

    [Fact] public void PinWrapRoundTripsAndWrongPinFails()
    {
        var wrapped = SyncCrypto.PinKeys("123456", "sou.jan").Wrap(R);
        Assert.Equal(R, SyncCrypto.PinKeys("123456", "sou.jan").Unwrap(wrapped));
        Assert.ThrowsAny<Exception>(() => SyncCrypto.PinKeys("654321", "sou.jan").Unwrap(wrapped));
    }

    [Fact] public void RecoveryCodeIsTwentyFourAlphabetCharacters()
    {
        var code = SyncCrypto.NewRecoveryCode();
        Assert.Equal(24, code.Length);
        Assert.All(code, c => Assert.Contains(c, SyncCrypto.Alphabet));
        Assert.NotEqual(code, SyncCrypto.NewRecoveryCode());
    }

    [Fact] public void PublicKeyIsEightySevenCharactersStartingWithB()
    {
        var pub = SyncCrypto.LoginKeys.Generate().PublicKey;
        Assert.Equal(87, pub.Length);
        Assert.StartsWith("B", pub);
    }

    [Fact] public void PhoneSealedCodeOpensOnlyOnTheComputerThatAsked()
    {
        var pc = SyncCrypto.LoginKeys.Generate();
        var sealedCode = SyncCrypto.SealTo(pc.PublicKey, R);
        Assert.Equal(R, pc.Open(sealedCode));
        Assert.ThrowsAny<Exception>(() => SyncCrypto.LoginKeys.Generate().Open(sealedCode));
    }

    [Fact] public void TokenIsFortyThreeCharacters() => Assert.Equal(43, SyncCrypto.NewToken().Length);
}
