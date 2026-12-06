using System.Text;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace Mero.Core.Music;

/// <summary>Small helpers for reading YouTube Music's deeply nested, often-missing JSON without exceptions.</summary>
internal static partial class Nav
{
    public static JsonNode? At(this JsonNode? node, params object[] path)
    {
        foreach (var p in path)
        {
            node = p switch
            {
                string key when node is JsonObject o => o[key],
                int i when node is JsonArray a && i >= 0 && i < a.Count => a[i],
                _ => null,
            };
            if (node == null) return null;
        }
        return node;
    }

    public static string? Str(this JsonNode? node) => node is JsonValue v && v.TryGetValue<string>(out var s) ? s : null;

    public static IEnumerable<JsonNode> Items(this JsonNode? node) =>
        node is JsonArray a ? a.Where(x => x != null).Select(x => x!) : [];

    /// <summary>The text of a "runs" holder: {"runs":[{"text":"a"},{"text":"b"}]} → "ab".</summary>
    public static string Text(this JsonNode? holder)
    {
        var sb = new StringBuilder();
        foreach (var r in holder.At("runs").Items()) sb.Append(r.At("text").Str());
        return sb.ToString();
    }

    public static IEnumerable<JsonNode> Runs(this JsonNode? holder) => holder.At("runs").Items();

    public static string? BrowseId(this JsonNode? run) => run.At("navigationEndpoint", "browseEndpoint", "browseId").Str();

    public static string? PageType(this JsonNode? run) =>
        run.At("navigationEndpoint", "browseEndpoint", "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig", "pageType").Str();

    /// <summary>Every node stored under <paramref name="key"/> anywhere below this one, in document order.</summary>
    public static IEnumerable<JsonNode> Find(this JsonNode? node, string key)
    {
        switch (node)
        {
            case JsonObject o:
                foreach (var (k, v) in o)
                {
                    if (v == null) continue;
                    if (k == key) yield return v;
                    foreach (var inner in v.Find(key)) yield return inner;
                }
                break;
            case JsonArray a:
                foreach (var v in a)
                    foreach (var inner in v.Find(key)) yield return inner;
                break;
        }
    }

    /// <summary>The biggest thumbnail in a {"thumbnails":[…]} holder.</summary>
    public static string? BestThumbnail(this JsonNode? holder) =>
        holder.At("thumbnails").Items().LastOrDefault().At("url").Str();

    [GeneratedRegex(@"^\d+(:\d{2}){1,2}$")]
    private static partial Regex ClockRegex();

    public static bool IsClock(string text) => ClockRegex().IsMatch(text.Trim());

    /// <summary>"4:30" or "1:02:03" → seconds.</summary>
    public static int ClockSeconds(string text)
    {
        var total = 0;
        foreach (var part in text.Trim().Split(':')) total = total * 60 + int.Parse(part);
        return total;
    }
}

/// <summary>Cover-art URLs at the size a screen wants.</summary>
public static partial class Artwork
{
    [GeneratedRegex(@"=w\d+-h\d+[^/]*$")]
    private static partial Regex SizedRegex();

    /// <summary>Googleusercontent art carries its size in the URL ("=w60-h60-l90-rj"); ask for a square of <paramref name="px"/>.</summary>
    public static string? At(string? url, int px) =>
        url == null ? null : SizedRegex().Replace(url, $"=w{px}-h{px}-l90-rj");
}
