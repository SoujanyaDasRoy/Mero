using System.Text.RegularExpressions;

namespace Mero.Core.Music;

/// <summary>What a pasted YouTube address points at: a video, a playlist, or a video inside one.</summary>
public sealed record YouTubeLink(string? VideoId, string? PlaylistId)
{
    private static readonly Regex VideoIdPattern = new("^[A-Za-z0-9_-]{11}$");
    private static readonly HashSet<string> Hosts = new(StringComparer.OrdinalIgnoreCase)
    {
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "www.youtu.be",
        "youtube-nocookie.com", "www.youtube-nocookie.com",
        "soujanyadasroy.github.io", "meroapp.pages.dev", // Mero's own share links: /song/?v=ID and /s/ID
    };
    private static readonly HashSet<string> IdInPath = ["shorts", "embed", "live", "v", "s"];

    /// <summary>Reads whatever people paste into search (watch, share, Music, Shorts, embed, playlist links, with or without https://). Null when it is not a YouTube address, so ordinary text still searches.</summary>
    public static YouTubeLink? Parse(string input)
    {
        var text = input.Trim();
        if (text.Length == 0 || text.Any(char.IsWhiteSpace)) return null;
        if (!Uri.TryCreate(text.Contains("://") ? text : "https://" + text, UriKind.Absolute, out var uri) || !Hosts.Contains(uri.Host)) return null;
        var query = uri.Query.TrimStart('?').Split('&', StringSplitOptions.RemoveEmptyEntries)
            .Select(p => p.Split('=', 2)).Where(p => p.Length == 2)
            .GroupBy(p => p[0]).ToDictionary(g => g.Key, g => Uri.UnescapeDataString(g.First()[1]));
        var segments = uri.AbsolutePath.Split('/', StringSplitOptions.RemoveEmptyEntries);
        var fromPath = uri.Host.EndsWith("youtu.be", StringComparison.OrdinalIgnoreCase) ? segments.FirstOrDefault()
            : segments.Length >= 2 && IdInPath.Contains(segments[0]) ? segments[1] : null;
        var video = (query.GetValueOrDefault("v") ?? fromPath) is { } v && VideoIdPattern.IsMatch(v) ? v : null;
        var list = query.GetValueOrDefault("list") is { Length: > 0 } l && !string.IsNullOrWhiteSpace(l) ? l : null;
        return video == null && list == null ? null : new YouTubeLink(video, list);
    }
}
