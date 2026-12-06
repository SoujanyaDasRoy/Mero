using Mero.Core.Sync;

namespace Mero.App;

/// <summary>When the library syncs: at start, every few minutes while open, and shortly after a local change.</summary>
public sealed class SyncScheduler(LibrarySync sync)
{
    private static readonly TimeSpan Every = TimeSpan.FromMinutes(5), AfterChange = TimeSpan.FromSeconds(45);
    private CancellationTokenSource? _pending;
    private bool _running;

    /// <summary>Raised on the UI thread after each attempt, success or not.</summary>
    public event Action? Done;

    public Exception? LastFailure { get; private set; }
    public bool Running => _running;

    public void Start(Microsoft.UI.Dispatching.DispatcherQueue ui)
    {
        _ui = ui;
        _timer = new DispatcherTimerWrap(ui, Every, () => _ = Run());
        Services.LibraryChanged += OnLocalChange;
        _ = Run();
    }

    private Microsoft.UI.Dispatching.DispatcherQueue _ui = null!;
    private DispatcherTimerWrap? _timer;

    private void OnLocalChange()
    {
        if (_running || Services.IsQuiet || Services.IdStore.Account() == null) return;
        _pending?.Cancel();
        var cts = _pending = new CancellationTokenSource();
        _ = Task.Delay(AfterChange, cts.Token).ContinueWith(t =>
        {
            if (!t.IsCanceled) _ui.TryEnqueue(() => _ = Run());
        }, TaskScheduler.Default);
    }

    public async Task Run()
    {
        if (_running || Services.IdStore.Account() == null) return;
        _running = true;
        Done?.Invoke();
        try
        {
            LastFailure = await sync.Sync();
            // What other devices changed (and the accent or theme they chose) shows up without restarting.
            MainWindow.ApplyTheme();
            Services.NotifyLibraryChanged(quiet: true);
        }
        finally
        {
            _running = false;
            Done?.Invoke();
        }
    }
}
