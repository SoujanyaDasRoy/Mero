using Mero.Core.Data;

namespace Mero.Core.Playback;

public enum RepeatMode { Off, All, One }

/// <summary>
/// The songs to play and where we are in them. Everything played stays behind the current song, so Previous goes
/// back through what was actually heard, whether it came from a playlist, the library, search or radio
/// (the same rule as the phone's PlayHistory.kt). Shuffle changes the order of play, not the list.
/// </summary>
public sealed class PlayQueue
{
    /// <summary>How many already-played songs stay reachable with Previous.</summary>
    public const int MaxHistory = 50;

    /// <summary>Previous restarts the song instead of going back once it has played this long.</summary>
    public const long RestartAfterMs = 3_000;

    public enum Step { Moved, Restart, End }

    private readonly List<Song> _items = [];
    private List<int> _order = [];   // play order: indices into _items
    private int _pos = -1;           // position in _order
    private readonly Random _random = new();

    public event Action? Changed;

    public IReadOnlyList<Song> Items => _items;
    public int Index => _pos < 0 ? -1 : _order[_pos];
    public Song? Current => Index < 0 ? null : _items[Index];
    public bool Shuffle { get; private set; }
    public RepeatMode Repeat { get; set; }

    /// <summary>
    /// The queue for starting <paramref name="context"/> at <paramref name="start"/> while keeping what was
    /// <paramref name="played"/> before it. Songs before the tapped one in a list were never played and are left
    /// out; the song playing now counts as played, unless it is the one being tapped again.
    /// </summary>
    public static (List<T> Items, int StartIndex) QueueWithHistory<T>(IReadOnlyList<T> played, IReadOnlyList<T> context, int start, Func<T, object?> key)
    {
        var from = Math.Clamp(start, 0, context.Count - 1);
        var tapped = key(context[from]);
        var past = played.ToList();
        while (past.Count > 0 && Equals(key(past[^1]), tapped)) past.RemoveAt(past.Count - 1);
        if (past.Count > MaxHistory) past = past[^MaxHistory..];
        return ([.. past, .. context.Skip(from)], past.Count);
    }

    /// <summary>Starts <paramref name="context"/> at <paramref name="start"/>, keeping what was played unless shuffle is on.</summary>
    public void Start(IReadOnlyList<Song> context, int start)
    {
        if (context.Count == 0) return;
        var played = Shuffle || Index < 0 ? [] : _items.Take(Index + 1).ToList();
        var (items, startIndex) = QueueWithHistory(played, context, start, s => s.Id);
        _items.Clear();
        _items.AddRange(items);
        Reorder(startIndex);
        Changed?.Invoke();
    }

    /// <summary>Puts a saved queue back with <paramref name="index"/> current, in list order (shuffle is off after a restart).</summary>
    public void Restore(IReadOnlyList<Song> items, int index)
    {
        if (items.Count == 0) return;
        _items.Clear();
        _items.AddRange(items);
        Shuffle = false;
        Reorder(Math.Clamp(index, 0, items.Count - 1));
        Changed?.Invoke();
    }

    private void Reorder(int current)
    {
        if (Shuffle)
        {
            var rest = Enumerable.Range(0, _items.Count).Where(i => i != current).OrderBy(_ => _random.Next()).ToList();
            _order = [current, .. rest];
            _pos = 0;
        }
        else
        {
            _order = [.. Enumerable.Range(0, _items.Count)];
            _pos = _items.Count == 0 ? -1 : current;
        }
    }

    public void SetShuffle(bool on)
    {
        if (on == Shuffle) return;
        Shuffle = on;
        if (_items.Count > 0) Reorder(Index);
        Changed?.Invoke();
    }

    /// <summary>The next song, or the same one again for repeat-one when a song ends by itself.</summary>
    public Step Advance(bool auto)
    {
        if (_pos < 0) return Step.End;
        if (auto && Repeat == RepeatMode.One) return Step.Restart;
        if (_pos + 1 < _order.Count) _pos++;
        else if (Repeat == RepeatMode.All) _pos = 0;
        else return Step.End;
        Changed?.Invoke();
        return Step.Moved;
    }

    /// <summary>The song that plays after this one (for warming its audio), or null at the end.</summary>
    public Song? PeekNext() => _pos >= 0 && _pos + 1 < _order.Count ? _items[_order[_pos + 1]] : null;

    public Step Previous(long positionMs)
    {
        if (_pos < 0 || positionMs > RestartAfterMs) return Step.Restart;
        if (_pos > 0) _pos--;
        else if (Repeat == RepeatMode.All) _pos = _order.Count - 1;
        else return Step.Restart;
        Changed?.Invoke();
        return Step.Moved;
    }

    public void JumpTo(int itemIndex)
    {
        var p = _order.IndexOf(itemIndex);
        if (p < 0) return;
        _pos = p;
        Changed?.Invoke();
    }

    /// <summary>Plays <paramref name="song"/> right after the current one.</summary>
    public void PlayNext(Song song)
    {
        var at = _pos < 0 ? 0 : Index + 1;
        _items.Insert(at, song);
        _order = [.. _order.Select(i => i >= at ? i + 1 : i)];
        _order.Insert(_pos < 0 ? 0 : _pos + 1, at);
        if (_pos < 0) _pos = 0;
        Changed?.Invoke();
    }

    /// <summary>Appends without disturbing what is playing.</summary>
    public void Add(IEnumerable<Song> songs)
    {
        foreach (var s in songs)
        {
            _items.Add(s);
            _order.Add(_items.Count - 1);
        }
        if (_pos < 0 && _items.Count > 0) _pos = 0;
        Changed?.Invoke();
    }

    /// <summary>Removes item <paramref name="itemIndex"/>; true when it was the current song (whatever is now current should play).</summary>
    public bool RemoveAt(int itemIndex)
    {
        if (itemIndex < 0 || itemIndex >= _items.Count) return false;
        var wasCurrent = itemIndex == Index;
        var p = _order.IndexOf(itemIndex);
        _items.RemoveAt(itemIndex);
        _order.RemoveAt(p);
        _order = [.. _order.Select(i => i > itemIndex ? i - 1 : i)];
        if (p < _pos) _pos--;
        if (_order.Count == 0) _pos = -1;
        else if (_pos >= _order.Count) _pos = _order.Count - 1;
        Changed?.Invoke();
        return wasCurrent;
    }

    /// <summary>Moves item <paramref name="from"/> to <paramref name="to"/> in the list; what is current stays current.</summary>
    public void Move(int from, int to)
    {
        if (from == to || from < 0 || to < 0 || from >= _items.Count || to >= _items.Count) return;
        var moved = _items[from];
        _items.RemoveAt(from);
        _items.Insert(to, moved);
        int Map(int i) => i == from ? to : from < to ? (i > from && i <= to ? i - 1 : i) : (i >= to && i < from ? i + 1 : i);
        _order = [.. _order.Select(Map)];
        Changed?.Invoke();
    }

    public void Clear()
    {
        _items.Clear();
        _order = [];
        _pos = -1;
        Changed?.Invoke();
    }
}
