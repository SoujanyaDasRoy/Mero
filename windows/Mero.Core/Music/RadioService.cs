using Mero.Core.Data;

namespace Mero.Core.Music;

/// <summary>"More like this", reordered for this listener: the phone's RadioRepository.</summary>
public sealed class RadioService(InnerTubeClient yt)
{
    private const int OtherSeeds = 3, MixSeeds = 5;
    /// <summary>The song playing now counts about as much as three favourites at full strength.</summary>
    public const double CurrentWeight = 3.0;
    private static readonly TimeSpan CacheFor = TimeSpan.FromMinutes(20);

    private readonly Dictionary<string, (DateTime At, List<Song> Songs)> _cache = [];

    private async Task<List<Song>> Raw(string videoId, CancellationToken ct)
    {
        lock (_cache)
            if (_cache.TryGetValue(videoId, out var hit) && DateTime.UtcNow - hit.At < CacheFor) return hit.Songs;
        var songs = (await yt.Radio(videoId, ct: ct)).Songs.Where(s => s.Id != videoId).DistinctBy(s => s.Id).ToList();
        lock (_cache) _cache[videoId] = (DateTime.UtcNow, songs);
        return songs;
    }

    private async Task<List<(double, List<Song>)>> TasteRadios(IEnumerable<Seed> seeds, CancellationToken ct)
    {
        var list = seeds.ToList();
        if (list.Count == 0) return [];
        var top = list.Max(s => s.Weight);
        var tasks = list.Select(async s =>
        {
            try { return ((double, List<Song>)?)(s.Weight / top, await Raw(s.Song.Id, ct)); }
            catch (Exception e) when (e is HttpRequestException or TaskCanceledException or System.Text.Json.JsonException or InvalidOperationException) { return null; }
        });
        return (await Task.WhenAll(tasks)).Where(r => r != null).Select(r => r!.Value).ToList();
    }

    /// <summary>Tracks to continue with after <paramref name="videoId"/>, pulled toward what the listener loves.</summary>
    public async Task<List<Song>> RadioFor(string videoId, Taste taste, CancellationToken ct = default)
    {
        var current = await Raw(videoId, ct);
        var others = await TasteRadios(taste.Seeds.Where(s => s.Song.Id != videoId).Take(OtherSeeds), ct);
        return Recommender.BlendRadios([(CurrentWeight, current), .. others], taste, new HashSet<string> { videoId });
    }

    /// <summary>A queue made only from taste, for "Your Mix", where nothing is playing yet.</summary>
    public async Task<List<Song>> MixFor(Taste taste, CancellationToken ct = default) =>
        Recommender.BlendRadios(await TasteRadios(taste.Seeds.Take(MixSeeds), ct), taste);
}
