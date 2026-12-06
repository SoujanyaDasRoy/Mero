using System.Security.Cryptography;
using System.Text;

namespace Mero.Core.Data;

/// <summary>
/// "On this PC": audio files played in place. A local song's id is made from its path, so it is the same song after a
/// re-add; it never leaves this computer (not synced, not counted in taste, no download, no radio).
/// </summary>
public static class LocalSongs
{
    public const string Prefix = "local-";
    public static readonly string[] Extensions = [".mp3", ".m4a", ".aac", ".flac", ".wav", ".ogg", ".opus", ".wma", ".mp4"];

    public static bool IsLocal(string id) => id.StartsWith(Prefix, StringComparison.Ordinal);

    public static bool IsAudioFile(string path) => Extensions.Contains(Path.GetExtension(path), StringComparer.OrdinalIgnoreCase);

    public static string IdFor(string path) =>
        Prefix + Convert.ToHexString(SHA1.HashData(Encoding.UTF8.GetBytes(Path.GetFullPath(path).ToLowerInvariant())))[..16].ToLowerInvariant();

    /// <summary>Audio files in a folder and everything under it, in name order.</summary>
    public static List<string> AudioFilesIn(string folder) =>
        Directory.EnumerateFiles(folder, "*", new EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true })
            .Where(IsAudioFile).Order(StringComparer.OrdinalIgnoreCase).ToList();
}
