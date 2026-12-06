using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace Mero.Core.Sync;

/// <summary>
/// One thing in the synced library: a kind, the key that names it, and its value as compact JSON text
/// (null = deleted). Format: docs/sync-format.md §3.
/// </summary>
public sealed record SyncItem(string Kind, string Key, string? Value)
{
    private string? _hash;

    /// <summary>Local bookkeeping only: compares the library with the baseline the site last agreed on.</summary>
    public string Hash => _hash ??= HashOf(Kind, Key, Value);

    public string Json(long at)
    {
        using var ms = new MemoryStream();
        using (var w = new Utf8JsonWriter(ms))
        {
            w.WriteStartObject();
            w.WriteString("k", Kind);
            w.WriteString("key", Key);
            w.WritePropertyName("v");
            if (Value == null) w.WriteNullValue(); else w.WriteRawValue(Value);
            w.WriteNumber("at", at);
            w.WriteEndObject();
        }
        return Encoding.UTF8.GetString(ms.ToArray());
    }

    public static string HashOf(string kind, string key, string? value) =>
        Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes($"{kind}\n{key}\n{value ?? "null"}"))).ToLowerInvariant();

    public static SyncItem? Parse(string json)
    {
        try
        {
            var o = JsonNode.Parse(json)?.AsObject();
            var kind = o?["k"]?.GetValue<string>();
            var key = o?["key"]?.GetValue<string>();
            if (kind == null || key == null) return null;
            // Re-serialised compactly so the same content always has the same text, whoever wrote it.
            return new SyncItem(kind, key, o!["v"]?.ToJsonString());
        }
        catch (Exception e) when (e is JsonException or InvalidOperationException or FormatException)
        {
            return null;
        }
    }
}
