using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Text;

namespace Mero.App;

/// <summary>
/// The top bar, the navigation Frame, the player bar under it, and Now Playing as an overlay over all three. The player lives outside the Frame so navigating never touches it (CLAUDE.md constraint 7).
/// </summary>
public sealed class MainWindow : Window
{
    private static MainWindow? _instance;
    private readonly Grid _root = new();
    private readonly Sidebar _side = new();
    private PlayerBar _bar = null!;
    private readonly TopBar _top = new();
    private readonly ContentControl _frame = new() { HorizontalContentAlignment = HorizontalAlignment.Stretch, VerticalContentAlignment = VerticalAlignment.Stretch };
    private readonly NowPlayingView _now = new() { Visibility = Visibility.Collapsed };
    private Autoplay? _autoplay;
    private Tray? _tray;
    private bool _quitting;

    /// <summary>A mero://g/CODE link arrived (asks before joining: a link from outside is never acted on blindly), or an audio file to play.</summary>
    public async void OpenLink(string link)
    {
        ShowFromTray();
        if (link.StartsWith("mero://f/", StringComparison.OrdinalIgnoreCase) && Mero.Core.Friends.FriendLink.Parse(link) is { } code)
        {
            // A friend link from outside: asked first, never sent blindly.
            Nav.Root(typeof(FriendsPage));
            if (_root.XamlRoot == null) return;
            var ask = new ContentDialog { Title = "Add a friend?", Content = "Send a friend request with this link? They'll see it in Friends and can accept.",
                PrimaryButtonText = "Send request", CloseButtonText = "Not now", DefaultButton = ContentDialogButton.Primary, XamlRoot = _root.XamlRoot, Background = Ui.B("Surf2") };
            if (await ask.ShowAsync() == ContentDialogResult.Primary)
                await Services.Friends.Do((api, t) => api.Ask(t, Mero.Core.Friends.FriendLink.For(code)));
            return;
        }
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
        Grid.SetRowSpan(_login, 2);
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

        _root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

        _root.Background = Ui.B("ChromeGlass"); // sidebar and top bar: a step off the page, with Mica faintly behind
        _bar = new PlayerBar();
        _bar.CastShadowOn(_frame);
        _bar.Expand += ToggleNow;
        _bar.ToggleQueue += () => ToggleNow();
        _now.Close += ToggleNow;
        _root.Children.Add(_top);

        // Under the top bar: the source list, then the page, flat against it.
        var body = new Grid();
        body.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        body.Children.Add(_side);
        // The page is a rounded panel set into the frame that the top bar and sidebar make.
        var content = new Border { Background = Ui.B("Bg"), CornerRadius = new CornerRadius(Ui.RadiusGroup), Margin = new Thickness(0, 0, 12, 12), Child = _frame };
        content.SizeChanged += (_, e) =>
        {
            var visual = Microsoft.UI.Xaml.Hosting.ElementCompositionPreview.GetElementVisual(content);
            var geo = visual.Compositor.CreateRoundedRectangleGeometry();
            geo.Size = new System.Numerics.Vector2((float)e.NewSize.Width, (float)e.NewSize.Height);
            geo.CornerRadius = new System.Numerics.Vector2((float)Ui.RadiusGroup, (float)Ui.RadiusGroup);
            visual.Clip = visual.Compositor.CreateGeometricClip(geo);
        };
        Grid.SetColumn(content, 1);
        body.Children.Add(content);
        // The player floats over the bottom of the page, so the page runs full height behind it.
        Grid.SetColumn(_bar, 1);
        body.Children.Add(_bar);
        Grid.SetRow(body, 1);
        _root.Children.Add(body);
        // Now Playing covers the whole window, bars and sidebar included.
        Grid.SetRowSpan(_now, 2);
        _root.Children.Add(_now);

        Content = _root;
        // One handler: a hand over anything clickable, the arrow elsewhere.
        _root.AddHandler(UIElement.PointerMovedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((_, e) => Hover.Track(_root, e.OriginalSource)), true);
        SetTitleBar(_top);
        Nav.Init(_frame);
        _root.SizeChanged += (_, e) => { _side.SetCompact(e.NewSize.Width < 1000); _bar.SetWidth(e.NewSize.Width); _top.SetWidth(e.NewSize.Width); };
        Nav.Root(typeof(HomePage));
        // Start with focus on the page, not on the first button (which then wore a focus ring for no reason).
        _root.Loaded += (_, _) => _frame.Focus(FocusState.Programmatic);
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
        Services.Friends = new FriendsService(new Mero.Core.Friends.FriendsApi(new HttpClient { BaseAddress = Services.Site, Timeout = TimeSpan.FromSeconds(20) }), DispatcherQueue);
        Services.Friends.Changed += () => DispatcherQueue.TryEnqueue(() =>
        {
            var o = Services.Friends.Last;
            _side.SetFriendsLive(o?.LiveCount() ?? 0, (o?.ListenAsks.Count ?? 0) + (o?.Incoming.Count ?? 0));
        });
    }

    /// <summary>Space plays and pauses (unless typing); Ctrl+arrows skip; Ctrl+L likes; Ctrl+K or Ctrl+F opens quick search.</summary>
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
        Key(Windows.System.VirtualKey.F, ctrl, ShowQuickSearch);
        Key(Windows.System.VirtualKey.K, ctrl, ShowQuickSearch);
        // Preview: Space reaches here before a focused button would take it. Typing in a box keeps its spaces.
        _root.PreviewKeyDown += (_, e) =>
        {
            if (e.Key != Windows.System.VirtualKey.Space || e.OriginalSource is TextBox or AutoSuggestBox or PasswordBox or ComboBox or NumberBox or RichEditBox) return;
            Services.Player.TogglePause();
            e.Handled = true;
        };
    }

    public void RefreshGlass() => _now.ApplyGlass();

    private QuickSearchOverlay? _quick;

    /// <summary>Opens quick search over everything (Ctrl+K). A second press closes it.</summary>
    public void ShowQuickSearch()
    {
        if (_quick != null) { _quick.Close(); return; }
        _quick = new QuickSearchOverlay();
        Grid.SetRowSpan(_quick, 2);
        _quick.Closed += () => { _root.Children.Remove(_quick); _quick = null; _frame.Focus(FocusState.Programmatic); };
        _root.Children.Add(_quick);
    }

    public void OpenNowPlaying() { if (_now.Visibility != Visibility.Visible) ToggleNow(); }

    public void CloseNowPlaying() { if (_now.Visibility == Visibility.Visible) ToggleNow(); }

    private void ToggleNow() => _now.Visibility = _now.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible;

    /// <summary>Reads the accent and mode settings and recolours everything.</summary>
    public static void ApplyTheme()
    {
        var lib = Services.Library;
        var mode = lib.GetString("theme_mode", "Dark");
        var dark = mode.Equals("Dark", StringComparison.OrdinalIgnoreCase)
            || mode.Equals("System", StringComparison.OrdinalIgnoreCase) && Application.Current.RequestedTheme == ApplicationTheme.Dark;
        Theme.Apply(lib.GetString("accent", "cherry"), dark);
        if (_instance?.Content is FrameworkElement root) root.RequestedTheme = dark ? ElementTheme.Dark : ElementTheme.Light;
        if (_instance == null) return;
        _instance._top.SetMark(dark);
        _instance._bar.ApplyMaterial(); _instance._now.ApplyGlass();
        // The window's own buttons don't follow the page theme by themselves: ink on light, off-white on dark.
        var bar = _instance.AppWindow.TitleBar;
        var ink = dark ? Windows.UI.Color.FromArgb(255, 0xE9, 0xEC, 0xEE) : Windows.UI.Color.FromArgb(255, 0x2B, 0x26, 0x20);
        var none = Windows.UI.Color.FromArgb(0, 0, 0, 0);
        var hover = dark ? Windows.UI.Color.FromArgb(0x22, 255, 255, 255) : Windows.UI.Color.FromArgb(0x1A, 0, 0, 0);
        bar.ButtonForegroundColor = ink; bar.ButtonHoverForegroundColor = ink; bar.ButtonPressedForegroundColor = ink;
        bar.ButtonInactiveForegroundColor = Windows.UI.Color.FromArgb(255, 0x72, 0x7A, 0x83);
        bar.ButtonBackgroundColor = none; bar.ButtonInactiveBackgroundColor = none;
        bar.ButtonHoverBackgroundColor = hover; bar.ButtonPressedBackgroundColor = hover;
    }
}
