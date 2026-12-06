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

    [Fact] public void NothingPlayableIsNull() => Assert.Null(StreamResolver.ChooseFormat([], allowOpus: true));
}
