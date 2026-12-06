using System.Buffers.Binary;

namespace Mero.Core.Music;

/// <summary>
/// Windows' Media Foundation cannot read some YouTube audio files: those whose track carries an edit list
/// (`edts`, the encoder-delay trim "official audio" tracks have) decode to nothing and report an empty song.
/// Dropping the edit list makes them play; the only effect is about 36 ms of encoder priming no ear can hear.
/// </summary>
public static class Mp4Fix
{
    /// <summary>The file with every track's `edts` box removed, or the same array if there is none. Sizes of the parents are fixed.</summary>
    public static byte[] StripEditLists(byte[] file)
    {
        var moov = Find(file, 0, file.Length, "moov");
        if (moov == null) return file;
        var removed = new List<(int Start, int Size)>();
        var (moovStart, moovEnd) = moov.Value;
        var traks = new List<(int Start, int End)>();
        for (var at = moovStart + 8; at < moovEnd;)
        {
            var (size, type) = Header(file, at);
            if (size < 8) return file;
            if (type == "trak") traks.Add((at, at + size));
            at += size;
        }
        foreach (var (start, end) in traks)
            if (Find(file, start + 8, end, "edts") is { } edts) removed.Add((edts.Start, edts.End - edts.Start));
        if (removed.Count == 0) return file;

        var total = removed.Sum(r => r.Size);
        var result = new byte[file.Length - total];
        var read = 0;
        var write = 0;
        foreach (var (start, size) in removed.OrderBy(r => r.Start))
        {
            Array.Copy(file, read, result, write, start - read);
            write += start - read;
            read = start + size;
        }
        Array.Copy(file, read, result, write, file.Length - read);

        // The containers around each removed box shrink by its size (their sizes sit at their own start, which comes first).
        foreach (var (start, end) in traks)
        {
            var inside = removed.Where(r => r.Start > start && r.Start < end).Sum(r => r.Size);
            if (inside > 0) Shrink(result, start - removedBefore(start), inside);
        }
        Shrink(result, moovStart - removedBefore(moovStart), total);
        return result;

        int removedBefore(int position) => removed.Where(r => r.Start < position).Sum(r => r.Size);
    }

    private static void Shrink(byte[] file, int boxStart, int by)
    {
        var size = BinaryPrimitives.ReadUInt32BigEndian(file.AsSpan(boxStart));
        BinaryPrimitives.WriteUInt32BigEndian(file.AsSpan(boxStart), size - (uint)by);
    }

    private static (int Size, string Type) Header(byte[] file, int at) =>
        ((int)BinaryPrimitives.ReadUInt32BigEndian(file.AsSpan(at)), System.Text.Encoding.ASCII.GetString(file, at + 4, 4));

    private static (int Start, int End)? Find(byte[] file, int from, int to, string type)
    {
        for (var at = from; at + 8 <= to;)
        {
            var (size, t) = Header(file, at);
            if (size < 8 || at + size > to) return null;
            if (t == type) return (at, at + size);
            at += size;
        }
        return null;
    }
}
