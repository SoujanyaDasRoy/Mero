using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;

namespace Mero.App;

public static class Program
{
    [STAThread]
    private static void Main()
    {
        Velopack.VelopackApp.Build().Run(); // installer/updater hooks run and exit here; a normal launch carries on
        WinRT.ComWrappersSupport.InitializeComWrappers();
        Application.Start(_ =>
        {
            SynchronizationContext.SetSynchronizationContext(new DispatcherQueueSynchronizationContext(DispatcherQueue.GetForCurrentThread()));
            new App();
        });
    }
}
