using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

public sealed class AudioCacheTests : IDisposable
{
    private readonly string _dir = Path.Combine(Path.GetTempPath(), "mero-cache-" + Guid.NewGuid().ToString("N"));
    public void Dispose() { try { Directory.Delete(_dir, true); } catch (IOException) { } }

    sealed class FakeSource(Func<string, Stream> open) : IAudioSource
    {
        public int Opens;
        public Task<Stream> Open(string videoId, CancellationToken ct) { Opens++; return Task.FromResult(open(videoId)); }
    }

    private static MemoryStream Bytes(int n) => new(new byte[n]);

    [Fact] public async Task ASecondRequestForTheSameSongDoesNotDownloadAgain()
    {
        var src = new FakeSource(_ => Bytes(100));
        var cache = new AudioCache(_dir, src);
        var a = await cache.Get("abc");
        var b = await cache.Get("abc");
        Assert.Equal(a, b);
        Assert.Equal(1, src.Opens);
        Assert.True(cache.Has("abc"));
        Assert.EndsWith("abc.m4a", a); // keyed by video id, not by a URL
    }

    [Fact] public async Task ADownloadedSongPlaysFromItsKeptCopyAndSurvivesTheCacheBeingCleared()
    {
        var src = new FakeSource(_ => Bytes(100));
        var kept = Path.Combine(_dir, "kept");
        var cache = new AudioCache(Path.Combine(_dir, "cache"), src, pinnedDirectory: kept);
        await cache.Pin("abc");
        Assert.True(cache.IsPinned("abc"));
        Directory.Delete(Path.Combine(_dir, "cache"), true); // the cache is only a cache
        var path = await cache.Get("abc");
        Assert.StartsWith(kept, path);
        Assert.Equal(1, src.Opens);
        cache.Unpin("abc");
        Assert.False(cache.IsPinned("abc"));
    }

    [Fact] public async Task TrimmingNeverDeletesAKeptSong()
    {
        var src = new FakeSource(_ => Bytes(600));
        var cache = new AudioCache(Path.Combine(_dir, "cache"), src, maxBytes: 700, pinnedDirectory: Path.Combine(_dir, "kept"));
        await cache.Pin("keep");
        await cache.Get("a"); await cache.Get("b"); await cache.Get("c");
        Assert.True(cache.IsPinned("keep"));
    }

    sealed class Broken : Stream
    {
        public override bool CanRead => true; public override bool CanSeek => false; public override bool CanWrite => false;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => 0; set => throw new NotSupportedException(); }
        public override int Read(byte[] buffer, int offset, int count) => throw new IOException("connection lost");
        public override void Flush() { }
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    [Fact] public async Task AFailedDownloadLeavesNoHalfFileToBePlayed()
    {
        var cache = new AudioCache(_dir, new FakeSource(_ => new Broken()));
        await Assert.ThrowsAsync<IOException>(() => cache.Get("abc"));
        Assert.False(cache.Has("abc"));
        Assert.Empty(Directory.GetFiles(_dir));
    }

    [Fact] public async Task GoingOverTheLimitDeletesTheLeastRecentlyPlayedSongs()
    {
        var cache = new AudioCache(_dir, new FakeSource(_ => Bytes(400)), maxBytes: 1000);
        await cache.Get("a"); File.SetLastAccessTimeUtc(cache.PathFor("a"), DateTime.UtcNow.AddHours(-3));
        await cache.Get("b"); File.SetLastAccessTimeUtc(cache.PathFor("b"), DateTime.UtcNow.AddHours(-2));
        await cache.Get("c"); // 1200 bytes > 1000: the oldest goes
        Assert.False(cache.Has("a"));
        Assert.True(cache.Has("b"));
        Assert.True(cache.Has("c"));
    }

    [Fact] public async Task ARefusalIsTriedTheOtherWayAndThenAgain()
    {
        var first = new FakeSource(_ => throw new HttpRequestException("403"));
        var tries = 0;
        var second = new FakeSource(_ => ++tries < 2 ? throw new HttpRequestException("403") : Bytes(7));
        await using var got = await new StreamResolver(first, second).Open("abc", default);
        Assert.Equal((7, 2, 2), (got.Length, first.Opens, second.Opens));
    }

    [Fact] public async Task WhenEveryWayIsRefusedItIsAnExtractionFailure() =>
        Assert.Equal("abc", (await Assert.ThrowsAsync<ExtractionFailed>(() => new StreamResolver(new FakeSource(_ => throw new HttpRequestException("403"))).Open("abc", default))).VideoId);

    [Fact] public async Task MovingOnToAnotherSongStopsTheTries()
    {
        using var cts = new CancellationTokenSource();
        var src = new FakeSource(_ => { cts.Cancel(); throw new OperationCanceledException(cts.Token); });
        await Assert.ThrowsAsync<OperationCanceledException>(() => new StreamResolver(src, src).Open("abc", cts.Token));
        Assert.Equal(1, src.Opens);
    }

    [Fact] public async Task ASongIdCannotEscapeTheFolder()
    {
        var cache = new AudioCache(_dir, new FakeSource(_ => Bytes(10)));
        var path = await cache.Get("../../evil");
        Assert.Equal(Path.GetFullPath(_dir), Path.GetDirectoryName(Path.GetFullPath(path)));
    }
}

public class FormatChoiceTests
{
    [Fact] public void PrefersTheBestAacOverAHigherOpus() =>
        Assert.Equal(128_000, StreamResolver.ChooseFormat([new("webm", "opus", 160_000), new("mp4", "mp4a.40.2", 128_000), new("mp4", "mp4a.40.5", 48_000)])!.BitsPerSecond);

    [Fact] public void OpusOnlyIsRefusedByDefaultAndTakenWhenAllowed()
    {
        AudioOption[] opusOnly = [new("webm", "opus", 133_000), new("webm", "opus", 64_000)];
        Assert.Null(StreamResolver.ChooseFormat(opusOnly));
        Assert.Equal(133_000, StreamResolver.ChooseFormat(opusOnly, allowOpus: true)!.BitsPerSecond);
    }

    [Theory]
    [InlineData("dQw4w9WgXcQ", true)] [InlineData("-_abcDEF123", true)]
    [InlineData("", false)] [InlineData("--exec=calc", false)] [InlineData("../../evil1", false)] [InlineData("dQw4w9WgXcQ\n", false)]
    public void OnlyARealVideoIdReachesTheCommandLine(string id, bool ok) => Assert.Equal(ok, YtDlp.IsVideoId(id));

    [Fact] public void NothingPlayableIsNull() => Assert.Null(StreamResolver.ChooseFormat([], allowOpus: true));
}
