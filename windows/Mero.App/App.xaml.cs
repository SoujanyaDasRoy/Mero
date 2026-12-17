using Microsoft.UI.Xaml;

namespace Mero.App;

public partial class App : Application
{
    private Window? _window;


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
            File.AppendAllText(Path.Combine(Services.DataDir, "crash.log"), $"{DateTime.UtcNow:u}\n{e}\n\n");
        }
        catch (IOException) { }
    }

    protected override void OnLaunched(LaunchActivatedEventArgs args)
    {
        try
        {
            Services.Start();
            var mode = Services.Library.GetString("theme_mode", "Dark");
            Theme.Apply(Services.Library.GetString("accent", "cherry"), !mode.Equals("Light", StringComparison.OrdinalIgnoreCase));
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
