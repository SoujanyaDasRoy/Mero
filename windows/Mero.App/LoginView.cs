using Mero.Core.Sync;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media.Imaging;
using QRCoder;
using System.Runtime.InteropServices.WindowsRuntime;
using Windows.Storage.Streams;

namespace Mero.App;

/// <summary>First run (and "Log in" from Settings): phone QR, username and PIN, recovery code, or just start here.</summary>
public sealed class LoginView : UserControl
{
    private readonly StackPanel _card = new() { Spacing = 14, Width = 420 };
    private readonly TextBlock _error = Ui.Text("", 13, null, "Error", 3);
    private CancellationTokenSource? _wait;

    /// <summary>Raised when this computer has a Mero ID (any way) or the person chose Not now.</summary>
    public event Action<bool>? Finished;

    public LoginView()
    {
        var shell = new Grid { Background = Ui.B("Scrim") };
        shell.Children.Add(new Border
        {
            Background = Ui.B("Surf2"), CornerRadius = new CornerRadius(28), Padding = new Thickness(32), Child = _card,
            HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center,
        });
        Content = shell;
        Menu();
    }

    private void Reset(string title, string? sub = null)
    {
        _wait?.Cancel();
        _card.Children.Clear();
        _error.Text = "";
        _card.Children.Add(Ui.Text(title, 26, FontWeights.SemiBold, "OnBg", 2));
        if (sub != null) _card.Children.Add(Ui.Text(sub, 14, null, "OnSurfVar", 4));
    }

    private static Button Wide(string text, Action click, bool primary = false)
    {
        var b = new Button
        {
            Content = Ui.Text(text, 15, FontWeights.SemiBold, primary ? "OnAccent" : "OnBg"), HorizontalAlignment = HorizontalAlignment.Stretch,
            HorizontalContentAlignment = HorizontalAlignment.Center, Padding = new Thickness(16, 12, 16, 12), CornerRadius = new CornerRadius(22),
            Background = Ui.B(primary ? "Accent" : "Surf3"),
        };
        b.Click += (_, _) => click();
        return b;
    }

    private void Menu()
    {
        Reset("Your music, on every device", "Mero ID keeps your likes and playlists in step between your phone and this PC. Nothing is lost, only merged.");
        _card.Children.Add(Wide("Start on this PC", () => Run(async () => { await Services.Id.EnsureAndSync(); Done(); }), primary: true));
        _card.Children.Add(Ui.Text("Already use Mero on your phone?", 13, null, "OnSurfVar"));
        _card.Children.Add(Wide("Log in with your phone", Phone));
        _card.Children.Add(Wide("Username and PIN", Pin));
        _card.Children.Add(Wide("Recovery code", Recovery));
        var later = new Button { Content = "Not now", HorizontalAlignment = HorizontalAlignment.Center, Background = Ui.B("Clear"), BorderThickness = new Thickness(0) };
        later.Click += (_, _) => { _wait?.Cancel(); Services.Library.SetString("login_later", "1"); Finished?.Invoke(false); }; // asked once; Settings → Mero ID stays open for later
        _card.Children.Add(later);
        _card.Children.Add(_error);
    }

    private void Done()
    {
        _wait?.Cancel();
        Finished?.Invoke(true);
    }

    private async void Phone()
    {
        Reset("Log in with your phone", "On your phone: Settings → Mero ID → Approve a login, or just scan this code with the camera.");
        _card.Children.Add(Wide("Back", Menu));
        _wait = new CancellationTokenSource();
        var ct = _wait.Token;
        try
        {
            var login = await PhoneLogin.Start(Services.IdApi, Services.DeviceName, ct);
            if (ct.IsCancellationRequested) return;
            var qr = new Image { Width = 220, Height = 220, HorizontalAlignment = HorizontalAlignment.Center, Source = await Qr(login.Link) };
            var white = new Border { Background = new Microsoft.UI.Xaml.Media.SolidColorBrush(Microsoft.UI.Colors.White), CornerRadius = new CornerRadius(16), Padding = new Thickness(12), HorizontalAlignment = HorizontalAlignment.Center, Child = qr };
            _card.Children.Insert(2, white);
            _card.Children.Insert(3, Ui.Text($"Or type {login.Code} on your phone. It should show {login.Check}.", 14, FontWeights.Medium, "OnBg", 3));
            _card.Children.Insert(4, Ui.Text("Waiting for your phone…", 13, null, "OnSurfVar"));
            var done = await login.Wait(ct: ct);
            if (done == null)
            {
                if (!ct.IsCancellationRequested) { _error.Text = "That code ran out of time."; Phone(); }
                return;
            }
            await Services.Id.LogInApproved(done.RecoveryCode, done.Token, done.Username);
            Done();
        }
        catch (Exception e) when (!ct.IsCancellationRequested) { _error.Text = Describe(e); _card.Children.Add(_error); }
    }

    private static async Task<BitmapImage> Qr(string text)
    {
        using var gen = new QRCodeGenerator();
        var png = new PngByteQRCode(gen.CreateQrCode(text, QRCodeGenerator.ECCLevel.M)).GetGraphic(10);
        var stream = new InMemoryRandomAccessStream();
        await stream.WriteAsync(png.AsBuffer());
        stream.Seek(0);
        var img = new BitmapImage();
        await img.SetSourceAsync(stream);
        return img;
    }

    private void Pin()
    {
        Reset("Username and PIN");
        var user = new TextBox { PlaceholderText = "Username" };
        var pin = new PasswordBox { PlaceholderText = "PIN or password" };
        _card.Children.Add(user);
        _card.Children.Add(pin);
        _card.Children.Add(Wide("Log in", () => Run(async () => { await Services.Id.LogIn(user.Text, pin.Password); Done(); }), primary: true));
        _card.Children.Add(Wide("Back", Menu));
        _card.Children.Add(_error);
    }

    private void Recovery()
    {
        Reset("Recovery code", "The 24 characters from Settings → Mero ID on your phone.");
        var code = new TextBox { PlaceholderText = "24-character code", FontFamily = new Microsoft.UI.Xaml.Media.FontFamily("Consolas") };
        _card.Children.Add(code);
        _card.Children.Add(Wide("Log in", () => Run(async () => { await Services.Id.LogInWithRecoveryCode(code.Text); Done(); }), primary: true));
        _card.Children.Add(Wide("Back", Menu));
        _card.Children.Add(_error);
    }

    private async void Run(Func<Task> action)
    {
        _error.Text = "";
        IsEnabled = false;
        try { await action(); }
        catch (Exception e) { _error.Text = Describe(e); }
        finally { IsEnabled = true; }
    }

    /// <summary>What went wrong, in words a person can act on.</summary>
    public static string Describe(Exception e) => e switch
    {
        WrongPin { Left: { } n } => $"Wrong username or PIN. {n} {(n == 1 ? "try" : "tries")} left.",
        WrongPin => "That doesn't match. Check it and try again.",
        Locked l => $"Too many wrong tries. Try again at {DateTimeOffset.FromUnixTimeMilliseconds(l.RetryAt).LocalDateTime:t}.",
        UsernameTaken => "That username is taken.",
        Quota => "Copying continues tomorrow.",
        UnknownCode => "No Mero ID has that recovery code. Check it and try again.",
        Gone => "That code has expired or was already used.",
        LoggedOut => "This device was logged out.",
        HttpRequestException or TaskCanceledException or IOException => "Couldn't reach Mero. Check your connection and try again.",
        _ => "Something went wrong. Try again.",
    };
}
