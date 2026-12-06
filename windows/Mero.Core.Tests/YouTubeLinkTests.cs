using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

public class YouTubeLinkTests
{
    private const string Id = "dQw4w9WgXcQ";

    [Theory]
    [InlineData("https://www.youtube.com/watch?v=dQw4w9WgXcQ")]
    [InlineData("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=abc123")]
    [InlineData("https://youtu.be/dQw4w9WgXcQ?si=xyz&t=42")]
    [InlineData("youtu.be/dQw4w9WgXcQ")]
    [InlineData("https://youtube.com/shorts/dQw4w9WgXcQ")]
    [InlineData("https://www.youtube.com/embed/dQw4w9WgXcQ")]
    [InlineData("  https://meroapp.pages.dev/s/dQw4w9WgXcQ  ")]
    [InlineData("https://soujanyadasroy.github.io/song/?v=dQw4w9WgXcQ")]
    public void VideoLinksGiveTheVideoId(string link) => Assert.Equal(new YouTubeLink(Id, null), YouTubeLink.Parse(link));

    [Fact] public void AVideoInsideAPlaylistKeepsBoth() =>
        Assert.Equal(new YouTubeLink(Id, "RDAMVMdQw4w9WgXcQ"), YouTubeLink.Parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ"));

    [Fact] public void APlaylistAlone() =>
        Assert.Equal(new YouTubeLink(null, "PLabc123"), YouTubeLink.Parse("https://www.youtube.com/playlist?list=PLabc123"));

    [Theory]
    [InlineData("tera mera rishta")]
    [InlineData("https://example.com/watch?v=dQw4w9WgXcQ")]
    [InlineData("https://www.youtube.com/")]
    [InlineData("https://www.youtube.com/watch?v=short")]
    [InlineData("")]
    [InlineData("youtube")]
    public void OrdinaryTextIsNotALink(string text) => Assert.Null(YouTubeLink.Parse(text));
}
