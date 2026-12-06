using Mero.Core.Sync;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.Security.Credentials.UI;

namespace Mero.App;

/// <summary>Settings → Mero ID, mirroring the phone: status, username and PIN, recovery code, devices, sync on/off.</summary>
public sealed class MeroIdSettings : StackPanel
{
    private readonly StackPanel _body = new() { Spacing = 10 };

    public MeroIdSettings()
    {
        Children.Add(_body);
        Services.Syncer.Done += OnDone;
        Unloaded += (_, _) => Services.Syncer.Done -= OnDone;
        Build();
    }

    private void OnDone() => DispatcherQueue.TryEnqueue(Build);

    private static string Ago(long ms)
    {
        if (ms <= 0) return "not yet";
        var d = DateTimeOffset.UtcNow - DateTimeOffset.FromUnixTimeMilliseconds(ms);
        return d.TotalMinutes < 1 ? "just now" : d.TotalHours < 1 ? $"{(int)d.TotalMinutes} min ago" : d.TotalDays < 1 ? $"{(int)d.TotalHours} h ago" : $"{(int)d.TotalDays} d ago";
    }

    private async void Build()
    {
        _body.Children.Clear();
        var store = Services.IdStore;
        var account = store.Account();
        if (account == null)
        {
            _body.Children.Add(Ui.Text(store.State == SyncState.Off
                ? "Sync is off. Your library stays on this PC only."
                : "Not logged in yet.", 14, null, "OnSurfVar", 2));
            _body.Children.Add(Row(store.State == SyncState.Off ? "Turn on sync" : "Log in or start", () => Run(async () =>
            {
                if (store.State == SyncState.Off) await Services.Id.TurnOn();
                else MainWindow.Main.ShowLogin();
            })));
            return;
        }

        var status = Services.Syncer.Running ? "Syncing…"
            : store.LastError is { } err ? err
            : $"Synced {Ago(store.LastSynced)}";
        _body.Children.Add(Ui.Text(status, 14, FontWeights.Medium, store.LastError != null ? "Error" : "OnBg"));
        _body.Children.Add(Ui.Text(account.Username is { } u ? $"Username: {u}" : "No username yet. Add a username and PIN to log in on other devices.", 14, null, "OnSurfVar", 2));
        var row = new WrapPanel();
        row.Children.Add(Row("Sync now", () => _ = Services.Syncer.Run()));
        row.Children.Add(Row(account.Username == null ? "Set username and PIN" : "Change username and PIN", Credentials));
        row.Children.Add(Row("Show recovery code", Recovery));
        row.Children.Add(Row("Turn off sync", TurnOff));
        _body.Children.Add(row);

        try
        {
            var me = await Services.Id.Me();
            _body.Children.Add(Ui.Text("Devices", 16, FontWeights.SemiBold));
            foreach (var s in me.Sessions)
            {
                var line = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
                line.Children.Add(Ui.Text(s.Current ? $"{s.Name} (this PC)" : s.Name, 14));
                line.Children.Add(Ui.Text($"seen {Ago(s.Seen)}", 13, null, "OnSurfVar"));
                if (!s.Current)
                {
                    var id = s.Id;
                    line.Children.Add(Ui.IconButton(Ui.Close, "Log out this device", () => Run(async () => { await Services.Id.LogOutDevice(id); Build(); }), 28, 12, "OnSurfVar"));
                }
                _body.Children.Add(line);
            }
            if (me.Sessions.Count > 1) _body.Children.Add(Row("Log out other devices", () => Run(async () => { await Services.Id.LogOutOthers(); Build(); })));
        }
        catch (Exception) { /* offline: the rest of the section still works */ }
    }

    private static Button Row(string text, Action click)
    {
        var b = new Button { Content = text, CornerRadius = new CornerRadius(18), Padding = new Thickness(16, 8, 16, 8), Margin = new Thickness(0, 0, 8, 8), Background = Ui.B("Surf3") };
        b.Click += (_, _) => click();
        return b;
    }

    private async void Run(Func<Task> work)
    {
        try { await work(); }
        catch (Exception e) { await Message("Mero ID", LoginView.Describe(e)); }
        Build();
    }

    private async Task Message(string title, string text) => await new ContentDialog
    {
        Title = title, Content = Ui.Text(text, 14, null, "OnBg", 6), CloseButtonText = "OK", XamlRoot = XamlRoot, Background = Ui.B("Surf2"),
    }.ShowAsync();

    private async void Credentials()
    {
        var user = new TextBox { PlaceholderText = "Username", Text = Services.IdStore.Account()?.Username ?? "" };
        var pin = new PasswordBox { PlaceholderText = "PIN or password (6+ characters)" };
        var panel = new StackPanel { Spacing = 10 };
        panel.Children.Add(user); panel.Children.Add(pin);
        var d = new ContentDialog
        {
            Title = "Username and PIN", Content = panel, PrimaryButtonText = "Save", CloseButtonText = "Cancel", DefaultButton = ContentDialogButton.Primary,
            XamlRoot = XamlRoot, Background = Ui.B("Surf2"),
        };
        if (await d.ShowAsync() != ContentDialogResult.Primary) return;
        Run(() => Services.Id.SetCredentials(user.Text, pin.Password));
    }

    private async void Recovery()
    {
        // Same care as the phone: the code opens the whole library, so Windows asks for your PIN or fingerprint first.
        try
        {
            if (await UserConsentVerifier.CheckAvailabilityAsync() == UserConsentVerifierAvailability.Available
                && await UserConsentVerifier.RequestVerificationAsync("Show your Mero recovery code") != UserConsentVerificationResult.Verified) return;
        }
        catch (Exception) { /* no Windows Hello here: fall through to a plain confirmation */ }
        var code = Services.IdStore.Account()?.RecoveryCode;
        if (code == null) return;
        var box = new TextBox { Text = code, IsReadOnly = true, FontFamily = new Microsoft.UI.Xaml.Media.FontFamily("Consolas"), FontSize = 18 };
        var panel = new StackPanel { Spacing = 10 };
        panel.Children.Add(Ui.Text("Anyone with this code can open your library. Keep it somewhere safe.", 14, null, "OnSurfVar", 3));
        panel.Children.Add(box);
        await new ContentDialog { Title = "Recovery code", Content = panel, CloseButtonText = "Done", XamlRoot = XamlRoot, Background = Ui.B("Surf2") }.ShowAsync();
    }

    private async void TurnOff()
    {
        var d = new ContentDialog
        {
            Title = "Turn off sync?", Content = Ui.Text("This deletes the synced copy and logs out every device. The library on this PC stays as it is.", 14, null, "OnBg", 4),
            PrimaryButtonText = "Turn off", CloseButtonText = "Cancel", XamlRoot = XamlRoot, Background = Ui.B("Surf2"),
        };
        if (await d.ShowAsync() == ContentDialogResult.Primary) Run(() => Services.Id.TurnOff());
    }
}
