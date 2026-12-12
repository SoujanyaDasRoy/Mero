using Mero.Core.Playback;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

public sealed class SettingsPage : ScrollPage
{
    public SettingsPage()
    {
        Body.Children.Add(Ui.Header("Settings"));
        Body.Children.Add(Ui.Section("Window"));
        var tray = new StackPanel { Orientation = Orientation.Horizontal };
        void Tray()
        {
            tray.Children.Clear();
            var on = Services.Library.GetString("close_to_tray", "on") == "on";
            tray.Children.Add(Ui.Chip("Keep playing in the tray when closed", on, () => { Services.Library.SetString("close_to_tray", "on"); Tray(); }));
            tray.Children.Add(Ui.Chip("Quit when closed", !on, () => { Services.Library.SetString("close_to_tray", "off"); Tray(); }));
        }
        Tray();
        Body.Children.Add(tray);
        Body.Children.Add(Ui.Section("Mero ID"));
        Body.Children.Add(new MeroIdSettings());
        Appearance();
        Sound();
        About();
    }

    private void Appearance()
    {
        Body.Children.Add(Ui.Section("Appearance"));
        var lib = Services.Library;
        var mode = new StackPanel { Orientation = Orientation.Horizontal };
        void Modes()
        {
            mode.Children.Clear();
            var cur = lib.GetString("theme_mode", "Dark");
            foreach (var m in new[] { "System", "Light", "Dark" })
                mode.Children.Add(Ui.Chip(m, m.Equals(cur, StringComparison.OrdinalIgnoreCase), () =>
                {
                    lib.SetString("theme_mode", m);
                    MainWindow.ApplyTheme();
                    Modes();
                }));
        }
        Modes();
        Body.Children.Add(mode);

        Body.Children.Add(Ui.Text("Now Playing", 14, null, "OnSurfVar"));
        var glass = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 8, 0, 16) };
        void Glass()
        {
            glass.Children.Clear();
            var on = NowPlayingView.GlassOn;
            glass.Children.Add(Ui.Chip("Glass: blurred cover art", on, () => { lib.SetString("glass", "on"); MainWindow.Main.RefreshGlass(); Glass(); }));
            glass.Children.Add(Ui.Chip("Plain", !on, () => { lib.SetString("glass", "off"); MainWindow.Main.RefreshGlass(); Glass(); }));
        }
        Glass();
        Body.Children.Add(glass);

        Body.Children.Add(Ui.Text("Accent", 14, null, "OnSurfVar"));
        var swatches = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10, Margin = new Thickness(0, 8, 0, 0) };
        void Swatches()
        {
            swatches.Children.Clear();
            foreach (var a in Theme.Accents)
            {
                var on = a.Name == Theme.Current.Name;
                var dot = new Border
                {
                    Width = 36, Height = 36, CornerRadius = new CornerRadius(18), Background = new SolidColorBrush(Theme.Argb(a.Swatch)),
                    BorderThickness = new Thickness(on ? 3 : 0), BorderBrush = Ui.B("OnBg"),
                };
                ToolTipService.SetToolTip(dot, a.Name);
                dot.Tapped += (_, _) =>
                {
                    lib.SetString("accent", a.Name.ToLowerInvariant());
                    MainWindow.ApplyTheme();
                    Swatches();
                };
                swatches.Children.Add(dot);
            }
        }
        Swatches();
        Body.Children.Add(swatches);
    }

    private void Sound()
    {
        Body.Children.Add(Ui.Section("Sound"));
        var b = new Button { Content = "Equalizer", CornerRadius = new CornerRadius(18), Padding = new Thickness(16, 8, 16, 8), Background = Ui.B("Surf3") };
        b.Click += (_, _) => Nav.To(typeof(EqualizerPage));
        Body.Children.Add(b);
    }

    private void About()
    {
        Body.Children.Add(Ui.Section("About"));
        Body.Children.Add(Ui.Text("Mero for Windows · free and ad-free · GPL-3.0", 14, null, "OnSurfVar"));
        Body.Children.Add(Ui.Text("Music streams anonymously from YouTube Music. There is no Google sign-in.", 14, null, "OnSurfVar", 2));
        Body.Children.Add(Ui.Text("Version " + Updater.Version, 14, null, "OnSurfVar", 2));
        if (!Updater.Installed) return;
        var status = Ui.Text("", 14, null, "OnSurfVar", 2);
        var row = new StackPanel { Orientation = Orientation.Horizontal };
        var btn = Ui.Chip("Check for updates", false, async () =>
        {
            status.Text = "Checking…";
            try
            {
                var v = await Updater.CheckAsync();
                if (v == null) { status.Text = "Mero is up to date."; return; }
                status.Text = "Version " + v + " is ready.";
                row.Children.Add(Ui.Chip("Restart to update", true, Updater.ApplyAndRestart));
            }
            catch (Exception e) { status.Text = "Could not check: " + e.Message; }
        });
        row.Children.Add(btn);
        Body.Children.Add(row);
        Body.Children.Add(status);
    }
}
