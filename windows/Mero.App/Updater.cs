using Velopack;
using Velopack.Sources;

namespace Mero.App;

/// <summary>Updates from this repo's GitHub releases (the "win" channel, so the phone's APK releases are ignored).</summary>
public static class Updater
{
    private static readonly UpdateManager Manager = new(
        new GithubSource("https://github.com/SoujanyaDasRoy/Mero", null, false),
        new UpdateOptions { ExplicitChannel = "win" });

    /// <summary>False when running from a build folder rather than an installed copy; nothing to update then.</summary>
    public static bool Installed => Manager.IsInstalled;

    public static string Version => Manager.CurrentVersion?.ToString() ?? "development build";

    /// <summary>The newer version's text, or null when up to date.</summary>
    public static async Task<string?> CheckAsync()
    {
        var info = await Manager.CheckForUpdatesAsync();
        if (info == null) return null;
        await Manager.DownloadUpdatesAsync(info);
        _pending = info;
        return info.TargetFullRelease.Version.ToString();
    }

    private static UpdateInfo? _pending;

    public static void ApplyAndRestart()
    {
        if (_pending != null) Manager.ApplyUpdatesAndRestart(_pending.TargetFullRelease);
    }
}
