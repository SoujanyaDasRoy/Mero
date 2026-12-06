using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Text;

namespace Mero.App;

/// <summary>
/// Rail on the left, navigation Frame on the right, player bar under both, Now Playing as an overlay over the
/// Frame. The player lives outside the Frame so navigating never touches it (CLAUDE.md constraint 7).
/// </summary>
public sealed class MainWindow : Window
{
    private static MainWindow? _instance;
    private readonly Grid _root = new();
    private readonly StackPanel _rail = new() { Spacing = 4, Padding = new Thickness(8, 40, 8, 8), Width = 208 };
    private readonly ContentControl _frame = new() { HorizontalContentAlignment = HorizontalAlignment.Stretch, VerticalContentAlignment = VerticalAlignment.Stretch };
    private readonly NowPlayingView _now = new() { Visibility = Visibility.Collapsed };
    private readonly Dictionary<string, (Button Button, Type Page)> _items = [];
    private bool _compact;
    private Autoplay? _autoplay;
    private Tray? _tray;
    private bool _quitting;

    /// <summary>A mero://g/CODE link arrived (asks before joining: a link from outside is never acted on blindly), or an audio file to play.</summary>
    public async void OpenLink(string link)
    {
        ShowFromTray();
        if (!link.StartsWith("mero:", StringComparison.OrdinalIgnoreCase))
        {
            // "Open with Mero" on an audio file: it joins "On this PC" and plays.
            if (await LocalImport.AddFiles([link]) is [{ } song, ..]) await Services.Player.PlayAsync([song], 0);
            return;
        }
        if (_root.XamlRoot != null) JoinDialog.Show(_root.XamlRoot, link);
    }

    public void ShowFromTray()
    {
        AppWindow.Show();
        Activate();
    }

    /// <summary>Really quits: stops the music, removes the tray icon and ends the process.</summary>
    public void Quit()
    {
        _quitting = true;
        Services.SaveResume();
        _tray?.Dispose();
        Services.Player.Dispose();
        Application.Current.Exit();
    }
    private LoginView? _login;

    public static MainWindow Main => _instance!;

    /// <summary>First run, or Log in from Settings.</summary>
    public void ShowLogin()
    {
        if (_login != null) return;
        _login = new LoginView();
        Grid.SetRowSpan(_login, 2); Grid.SetColumnSpan(_login, 2);
        _root.Children.Add(_login);
        _login.Finished += ok =>
        {
            _root.Children.Remove(_login);
            _login = null;
            if (ok) _ = Services.Syncer.Run();
        };
    }

    public MainWindow()
    {
        _instance = this;
        Title = "Mero";
        SystemBackdrop = new MicaBackdrop();
        ExtendsContentIntoTitleBar = true;
        var area = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Primary).WorkArea;
        var w = Math.Min(1280, area.Width - 64); var h = Math.Min(820, area.Height - 64);
        AppWindow.MoveAndResize(new Windows.Graphics.RectInt32(area.X + (area.Width - w) / 2, area.Y + (area.Height - h) / 2, w, h));

        _root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        _root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _root.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

        BuildRail();
        _root.Children.Add(_rail);

        var content = new Grid();
        content.Children.Add(new Border { Background = Ui.B("Bg"), CornerRadius = new CornerRadius(20, 0, 0, 0), Child = _frame });
        content.Children.Add(_now);
        Grid.SetColumn(content, 1);
        _root.Children.Add(content);

        var bar = new PlayerBar();
        bar.Expand += ToggleNow;
        bar.ToggleQueue += () => ToggleNow();
        _now.Close += ToggleNow;
        Grid.SetRow(bar, 1); Grid.SetColumnSpan(bar, 2);
        _root.Children.Add(bar);

        Content = _root;
        SetTitleBar(new Border { Height = 32, Background = Ui.B("Clear"), VerticalAlignment = VerticalAlignment.Top });
        Nav.Init(_frame);
        Nav.Navigated += Highlight;
        SizeChanged += (_, e) => SetCompact(e.Size.Width < 900);
        Go("Home");
        Shortcuts();
        ApplyTheme();
        _ = new Smtc(this);
        _tray = new Tray(this);
        if (Program.StartupLink is { } startup) _root.Loaded += (_, _) => OpenLink(startup); // the dialog needs a loaded window
        AppWindow.Closing += (_, e) =>
        {
            // Closing the window keeps the music going from the tray, unless the person turned that off.
            if (_quitting || Services.Library.GetString("close_to_tray", "on") != "on") { Services.SaveResume(); _tray?.Dispose(); return; }
            e.Cancel = true;
            AppWindow.Hide();
        };
        _autoplay = new Autoplay(DispatcherQueue);
        if (Services.IdStore.State == Mero.Core.Sync.SyncState.Never && Services.IdStore.Account() == null && Services.Library.GetString("login_later", "") != "1") ShowLogin();
        Services.Syncer.Start(DispatcherQueue);
    }

    /// <summary>Space plays and pauses (unless typing); Ctrl+arrows skip; Ctrl+L likes; Ctrl+F searches.</summary>
    private void Shortcuts()
    {
        void Key(Windows.System.VirtualKey key, Windows.System.VirtualKeyModifiers mod, Action act)
        {
            var a = new Microsoft.UI.Xaml.Input.KeyboardAccelerator { Key = key, Modifiers = mod };
            a.Invoked += (_, e) => { act(); e.Handled = true; };
            _root.KeyboardAccelerators.Add(a);
        }
        _root.KeyboardAcceleratorPlacementMode = Microsoft.UI.Xaml.Input.KeyboardAcceleratorPlacementMode.Hidden; // no tooltip popping up beside the cursor
        var ctrl = Windows.System.VirtualKeyModifiers.Control;
        Key(Windows.System.VirtualKey.Right, ctrl, () => _ = Services.Player.NextAsync());
        Key(Windows.System.VirtualKey.Left, ctrl, () => _ = Services.Player.PreviousAsync());
        Key(Windows.System.VirtualKey.L, ctrl, () =>
        {
            if (Services.Player.Current is { } s) { Services.Library.ToggleLiked(s); Services.NotifyLibraryChanged(); }
        });
        Key(Windows.System.VirtualKey.F, ctrl, () => { Go("Search"); if (_now.Visibility == Visibility.Visible) ToggleNow(); });
        // Preview: Space reaches here before a focused button would take it. Typing in a box keeps its spaces.
        _root.PreviewKeyDown += (_, e) =>
        {
            if (e.Key != Windows.System.VirtualKey.Space || e.OriginalSource is TextBox or AutoSuggestBox or PasswordBox or ComboBox or NumberBox or RichEditBox) return;
            Services.Player.TogglePause();
            e.Handled = true;
        };
    }

    private void BuildRail()
    {
        var brand = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 10, Margin = new Thickness(12, 0, 0, 20) };
        brand.Children.Add(new Image { Source = new Microsoft.UI.Xaml.Media.Imaging.BitmapImage(new Uri(Path.Combine(AppContext.BaseDirectory, "Assets", "mero_mark.png"))), Width = 28, Height = 28 });
        brand.Children.Add(Ui.Text("Mero", 22, FontWeights.Bold));
        _rail.Children.Add(brand);
        Add("Home", Ui.Home, typeof(HomePage));
        Add("Search", Ui.Search, typeof(SearchPage));
        Add("Library", Ui.Library, typeof(LibraryPage));
        Add("Settings", Ui.Settings, typeof(SettingsPage));
    }

    private void Add(string name, string glyph, Type page)
    {
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 14 };
        row.Children.Add(Ui.Glyph(glyph, 18, "OnBg"));
        row.Children.Add(Ui.Text(name, 15, FontWeights.Medium));
        var b = new Button { Content = row, HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Left, Padding = new Thickness(14, 12, 14, 12), CornerRadius = new CornerRadius(24), Background = Ui.B("Clear"), BorderThickness = new Thickness(0), UseSystemFocusVisuals = false };
        ToolTipService.SetToolTip(b, name);
        b.Click += (_, _) => { Go(name); if (_now.Visibility == Visibility.Visible) ToggleNow(); };
        _items[name] = (b, page);
        _rail.Children.Add(b);
    }

    private void Go(string name)
    {
        var (_, page) = _items[name];
        Nav.Root(page);
    }

    private void Highlight(Type page)
    {
        foreach (var (b, p) in _items.Values)
        {
            var on = p == page;
            b.Background = Ui.B(on ? "SecContainer" : "Clear");
        }
    }

    private void SetCompact(bool compact)
    {
        if (compact == _compact) return;
        _compact = compact;
        _rail.Width = compact ? 72 : 208;
        foreach (var (b, _) in _items.Values)
            if (b.Content is StackPanel s) s.Children[1].Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
        if (_rail.Children[0] is StackPanel brand) brand.Children[1].Visibility = compact ? Visibility.Collapsed : Visibility.Visible;
    }

    private void ToggleNow() => _now.Visibility = _now.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible;

    /// <summary>Reads the accent and mode settings and recolours everything.</summary>
    public static void ApplyTheme()
    {
        var lib = Services.Library;
        var mode = lib.GetString("theme_mode", "Dark");
        var dark = mode.Equals("Dark", StringComparison.OrdinalIgnoreCase)
            || mode.Equals("System", StringComparison.OrdinalIgnoreCase) && Application.Current.RequestedTheme == ApplicationTheme.Dark;
        Theme.Apply(lib.GetString("accent", "amber"), dark);
        if (_instance?.Content is FrameworkElement root) root.RequestedTheme = dark ? ElementTheme.Dark : ElementTheme.Light;
    }
}
