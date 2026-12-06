using Mero.Core.Sync;
using Xunit;

namespace Mero.Core.Tests;

public class SyncItemTests
{
    [Fact] public void JsonMatchesTheWireShape() =>
        Assert.Equal("{\"k\":\"like\",\"key\":\"abc\",\"v\":{\"t\":\"Song\",\"d\":200},\"at\":42}",
            new SyncItem("like", "abc", "{\"t\":\"Song\",\"d\":200}").Json(42));

    [Fact] public void TombstoneHasNullValue() =>
        Assert.Equal("{\"k\":\"like\",\"key\":\"abc\",\"v\":null,\"at\":7}", new SyncItem("like", "abc", null).Json(7));

    [Fact] public void ParseRoundTripsValueAndKeyWithNewline()
    {
        var item = new SyncItem("pl.song", "pl-1\nvid", "{\"pos\":3}");
        var back = SyncItem.Parse(item.Json(1))!;
        Assert.Equal("pl.song", back.Kind);
        Assert.Equal("pl-1\nvid", back.Key);
        Assert.Equal("{\"pos\":3}", back.Value);
        Assert.Equal(item.Hash, back.Hash);
    }

    [Fact] public void ParseReadsArrayValuesAndNull()
    {
        Assert.Equal("[[\"a\",1]]", SyncItem.Parse("{\"k\":\"plays\",\"key\":\"d\\n1\",\"v\":[[\"a\",1]],\"at\":0}")!.Value);
        Assert.Null(SyncItem.Parse("{\"k\":\"like\",\"key\":\"x\",\"v\":null,\"at\":0}")!.Value);
    }

    [Fact] public void ParseOfGarbageIsNull() => Assert.Null(SyncItem.Parse("not json"));

    [Fact] public void HashDiffersByValueAndKind()
    {
        var a = new SyncItem("like", "x", "{\"d\":1}").Hash;
        Assert.NotEqual(a, new SyncItem("like", "x", "{\"d\":2}").Hash);
        Assert.NotEqual(a, new SyncItem("dl", "x", "{\"d\":1}").Hash);
        Assert.NotEqual(a, new SyncItem("like", "x", null).Hash);
    }

    [Fact] public void HashMatchesThePhoneFormula() =>
        // sha256("like\nx\nnull")
        Assert.Equal(Convert.ToHexString(System.Security.Cryptography.SHA256.HashData("like\nx\nnull"u8)).ToLowerInvariant(),
            new SyncItem("like", "x", null).Hash);
}
