using System.Buffers.Binary;
using System.Text;
using Mero.Core.Music;
using Xunit;

namespace Mero.Core.Tests;

public class Mp4FixTests
{
    private static byte[] Box(string type, params byte[][] children)
    {
        var body = children.SelectMany(c => c).ToArray();
        var b = new byte[8 + body.Length];
        BinaryPrimitives.WriteUInt32BigEndian(b, (uint)b.Length);
        Encoding.ASCII.GetBytes(type).CopyTo(b, 4);
        body.CopyTo(b, 8);
        return b;
    }

    private static byte[] Mp4(bool withEdits) => Box("ftyp", new byte[16])
        .Concat(Box("moov",
            Box("mvhd", new byte[100]),
            Box("trak", Box("tkhd", new byte[84]), withEdits ? Box("edts", Box("elst", new byte[20])) : [], Box("mdia", new byte[50])),
            Box("udta", new byte[10])))
        .Concat(Box("sidx", new byte[40]))
        .Concat(Box("moof", new byte[30])).Concat(Box("mdat", new byte[200])).ToArray();

    private static List<string> Types(byte[] f, int from, int to)
    {
        var l = new List<string>();
        for (var at = from; at < to;)
        {
            var size = (int)BinaryPrimitives.ReadUInt32BigEndian(f.AsSpan(at));
            l.Add(Encoding.ASCII.GetString(f, at + 4, 4));
            at += size;
        }
        return l;
    }

    [Fact] public void TheEditListGoesAndEveryParentSizeStillAddsUp()
    {
        var before = Mp4(true);
        var after = Mp4Fix.StripEditLists(before);
        Assert.Equal(before.Length - 36, after.Length);
        Assert.Equal(Mp4(false), after); // exactly the file that never had one
        Assert.Equal(["ftyp", "moov", "sidx", "moof", "mdat"], Types(after, 0, after.Length));
    }

    [Fact] public void AFileWithoutOneIsReturnedUntouched()
    {
        var f = Mp4(false);
        Assert.Same(f, Mp4Fix.StripEditLists(f));
    }

    [Fact] public void GarbageIsReturnedUntouched()
    {
        var f = new byte[] { 1, 2, 3 };
        Assert.Same(f, Mp4Fix.StripEditLists(f));
        var weird = new byte[40];
        Assert.Same(weird, Mp4Fix.StripEditLists(weird));
    }

    [Fact] public void ARealYouTubeFileWithAnEditListIsFixed()
    {
        // The first 1,115 bytes of a real "official audio" file (ftyp, moov with edts, sidx).
        var f = File.ReadAllBytes(Path.Combine(AppContext.BaseDirectory, "Fixtures", "edit-list-head.mp4"));
        var fixedFile = Mp4Fix.StripEditLists(f);
        Assert.Equal(f.Length - 36, fixedFile.Length);
        Assert.DoesNotContain("edts", Encoding.ASCII.GetString(fixedFile));
        Assert.Equal(["ftyp", "moov", "sidx"], Types(fixedFile, 0, fixedFile.Length));
    }
}
