using System.Runtime.InteropServices;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.Win32;

namespace Mero.App;

public static class Program
{
    private const uint WmCopyData = 0x004A;
    private static Mutex? _single;

    /// <summary>A mero://g/CODE link, or an audio file ("Open with Mero"), this launch was started with, opened once the window is up.</summary>
    public static string? StartupLink { get; private set; }

    [StructLayout(LayoutKind.Sequential)] private struct CopyData { public IntPtr Id; public int Size; public IntPtr Data; }
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern IntPtr FindWindow(string? cls, string title);
    [DllImport("user32.dll")] private static extern bool ShowWindow(IntPtr h, int cmd);
    [DllImport("user32.dll")] private static extern bool SetForegroundWindow(IntPtr h);
    [DllImport("user32.dll")] private static extern IntPtr SendMessage(IntPtr h, uint msg, IntPtr w, ref CopyData data);

    [STAThread]
    private static void Main(string[] args)
    {
        Velopack.VelopackApp.Build() // installer/updater hooks run and exit here; a normal launch carries on
            .OnAfterInstallFastCallback(_ => RegisterLinks())
            .OnAfterUpdateFastCallback(_ => RegisterLinks())
            .OnBeforeUninstallFastCallback(_ => UnregisterLinks())
            .Run();
        StartupLink = args.FirstOrDefault(a => a.StartsWith("mero:", StringComparison.OrdinalIgnoreCase) || File.Exists(a) && Mero.Core.Data.LocalSongs.IsAudioFile(a));

        // One Mero at a time: a second launch brings the first one forward (and hands it the link, if any).
        _single = new Mutex(true, "Mero-single-instance", out var first);
        if (!first)
        {
            var other = FindWindow(null, "Mero");
            if (other != IntPtr.Zero)
            {
                ShowWindow(other, 5);
                SetForegroundWindow(other);
                if (StartupLink != null) SendLink(other, StartupLink);
            }
            return;
        }

        WinRT.ComWrappersSupport.InitializeComWrappers();
        Application.Start(_ =>
        {
            SynchronizationContext.SetSynchronizationContext(new DispatcherQueueSynchronizationContext(DispatcherQueue.GetForCurrentThread()));
            new App();
        });
    }

    private static void SendLink(IntPtr window, string link)
    {
        var p = Marshal.StringToHGlobalUni(link);
        try
        {
            var data = new CopyData { Id = 1, Size = (link.Length + 1) * 2, Data = p };
            SendMessage(window, WmCopyData, IntPtr.Zero, ref data);
        }
        finally { Marshal.FreeHGlobal(p); }
    }

    /// <summary>The link text another Mero sent with WM_COPYDATA (lParam), or null.</summary>
    public static string? ReadLink(IntPtr lParam)
    {
        var data = Marshal.PtrToStructure<CopyData>(lParam);
        return data.Id == 1 && data.Data != IntPtr.Zero ? Marshal.PtrToStringUni(data.Data) : null;
    }

    /// <summary>mero:// opens this app. Points at the stub next to "current" so it survives updates.</summary>
    private static void RegisterLinks()
    {
        var exe = Path.Combine(Directory.GetParent(AppContext.BaseDirectory.TrimEnd(Path.DirectorySeparatorChar))!.FullName, "Mero.exe");
        using var key = Registry.CurrentUser.CreateSubKey(@"Software\Classes\mero");
        key.SetValue("", "URL:Mero");
        key.SetValue("URL Protocol", "");
        using var cmd = key.CreateSubKey(@"shell\open\command");
        cmd.SetValue("", $"\"{exe}\" \"%1\"");
    }

    private static void UnregisterLinks() => Registry.CurrentUser.DeleteSubKeyTree(@"Software\Classes\mero", false);
}
