namespace Mero.Core.Music;

/// <summary>
/// The quick-search palette's local matching (the Raycast feel): every word typed must appear, as a whole-title prefix
/// best, then at a word start, then anywhere, then as letters in order ("lkd" finds "Liked songs"). Ties keep the order
/// given, which callers use for "commands first, then playlists, then songs".
/// </summary>
public static class QuickSearch
{
    /// <summary>0 for no match; higher is better.</summary>
    public static double Score(string query, string title, string? subtitle = null)
    {
        var q = query.Trim().ToLowerInvariant();
        if (q.Length == 0) return 1;
        var t = title.ToLowerInvariant();
        var all = subtitle == null ? t : t + " " + subtitle.ToLowerInvariant();
        if (t.StartsWith(q)) return 100 - Math.Min(50, t.Length - q.Length) * 0.1;
        var words = q.Split(' ', StringSplitOptions.RemoveEmptyEntries);
        if (words.All(w => WordStart(t, w))) return 80;
        if (words.All(w => WordStart(all, w))) return 60;
        if (words.All(all.Contains)) return 40;
        return Subsequence(t, q.Replace(" ", "")) ? 20 : 0;
    }

    private static bool WordStart(string text, string word)
    {
        for (var i = text.IndexOf(word, StringComparison.Ordinal); i >= 0; i = text.IndexOf(word, i + 1, StringComparison.Ordinal))
            if (i == 0 || !char.IsLetterOrDigit(text[i - 1])) return true;
        return false;
    }

    private static bool Subsequence(string text, string letters)
    {
        var j = 0;
        foreach (var c in text) if (j < letters.Length && c == letters[j]) j++;
        return j == letters.Length && letters.Length >= 2;
    }

    /// <summary>The items that match, best first, at most <paramref name="limit"/>; equal scores keep their order.</summary>
    public static List<T> Rank<T>(string query, IEnumerable<T> items, Func<T, string> title, Func<T, string?> subtitle, int limit = 8) =>
        items.Select((it, i) => (It: it, S: Score(query, title(it), subtitle(it)), I: i))
            .Where(x => x.S > 0)
            .OrderByDescending(x => x.S).ThenBy(x => x.I)
            .Take(limit).Select(x => x.It).ToList();
}
