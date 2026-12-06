using Microsoft.UI.Xaml;

namespace Mero.App;

public partial class App : Application
{
    private Window? _window;
    private Mutex? _single;

    [System.Runtime.InteropServices.DllImport("user32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode)] private static extern IntPtr FindWindow(string? cls, string title);
    [System.Runtime.InteropServices.DllImport("user32.dll")] private static extern bool ShowWindow(IntPtr h, int cmd);
    [System.Runtime.InteropServices.DllImport("user32.dll")] private static extern bool SetForegroundWindow(IntPtr h);

    public App()
    {
        InitializeComponent();
        UnhandledException += (_, e) => Log(e.Exception);
    }

    /// <summary>Anything that kills the app is written next to the library so it can be sent in a bug report.</summary>
    private static void Log(Exception e)
    {
        try
        {
            Directory.CreateDirectory(Services.DataDir);
            File.AppendAllText(Path.Combine(Services.DataDir, "crash.log"), $"{DateTime.Now:u}\n{e}\n\n");
        }
        catch (IOException) { }
    }

    protected override void OnLaunched(LaunchActivatedEventArgs args)
    {
        // One Mero at a time: a second launch just brings the first one forward.
        _single = new Mutex(true, "Mero-single-instance", out var first);
        if (!first)
        {
            var other = FindWindow(null, "Mero");
            if (other != IntPtr.Zero) { ShowWindow(other, 5); SetForegroundWindow(other); }
            Environment.Exit(0);
        }
        try
        {
            Services.Start();
            var mode = Services.Library.GetString("theme_mode", "Dark");
            Theme.Apply(Services.Library.GetString("accent", "amber"), !mode.Equals("Light", StringComparison.OrdinalIgnoreCase));
            _window = new MainWindow();
            _window.Activate();
        }
        catch (Exception e)
        {
            Log(e);
            throw;
        }
    }
}
