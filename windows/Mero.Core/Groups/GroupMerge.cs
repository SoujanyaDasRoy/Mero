namespace Mero.Core.Groups;

/// <summary>A step in a group playlist's log on Mero's share site: add, remove, rename or cover.</summary>
public sealed record GroupStep(long Seq, string Kind, string? Value);

/// <summary>A step made on this PC and not yet accepted by the site.</summary>
public sealed record PendingStep(string Kind, string? Value);

/// <summary>A group playlist after merging: the newest name if the steps renamed it (else null), whether to fetch a new cover, how many songs are new here.</summary>
public sealed record Merged(IReadOnlyList<string> SongIds, string? Name, bool CoverChanged, int Added);

public static class GroupMerge
{
    /// <summary>
    /// Applies the site's steps (in seq order), then this PC's pending ones, to the local songs. The newest step about a
    /// song decides whether it is in; songs already here keep this PC's order, new ones go to the end.
    /// </summary>
    public static Merged Merge(IReadOnlyList<string> local, IEnumerable<GroupStep> steps, IEnumerable<PendingStep> pending)
    {
        var set = new HashSet<string>(local);
        var order = new LinkedList<string>(local);
        var nodes = new Dictionary<string, LinkedListNode<string>>();
        for (var n = order.First; n != null; n = n.Next) nodes[n.Value] = n;
        string? name = null;
        var cover = false;
        void Apply(string kind, string? value)
        {
            switch (kind)
            {
                case "add" when value != null:
                    if (set.Add(value)) nodes[value] = order.AddLast(value);
                    break;
                case "remove" when value != null:
                    if (set.Remove(value)) { order.Remove(nodes[value]); nodes.Remove(value); }
                    break;
                case "rename": name = value; break;
                case "cover": cover = true; break;
            }
        }
        foreach (var s in steps) Apply(s.Kind, s.Value);
        foreach (var p in pending) Apply(p.Kind, p.Value);
        var before = local.ToHashSet();
        var ids = order.ToList();
        return new Merged(ids, name, cover, ids.Count(i => !before.Contains(i)));
    }
}
