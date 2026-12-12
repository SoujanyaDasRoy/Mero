using Mero.Core.Data;
using Mero.Core.Friends;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

/// <summary>
/// Friends (design canvas "Friends and Listen Along"): listen requests on top, who is playing what, Listen along; on the
/// right, adding a friend, your friend link, requests, and the switch for sharing what you play.
/// </summary>
public sealed class FriendsPage : ScrollPage
{
    private readonly StackPanel _main = new() { Spacing = 10 };
    private readonly StackPanel _side = new() { Spacing = 16 };
    private readonly TextBlock _error = Ui.Text("", 13, null, "Error", 3);

    public FriendsPage()
    {
        var grid = new Grid { ColumnSpacing = 28 };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(340) });
        grid.Children.Add(_main);
        Grid.SetColumn(_side, 1);
        grid.Children.Add(_side);
        Body.Children.Add(grid);
        // Narrow window: the side cards go under the list instead of squeezing it.
        grid.SizeChanged += (_, e) =>
        {
            var narrow = e.NewSize.Width < 820;
            grid.ColumnDefinitions[1].Width = narrow ? new GridLength(0) : new GridLength(340);
            grid.ColumnSpacing = narrow ? 0 : 28;
            if (grid.RowDefinitions.Count == 0) { grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto }); }
            Grid.SetColumn(_side, narrow ? 0 : 1);
            Grid.SetRow(_side, narrow ? 1 : 0);
            _side.Margin = new Thickness(0, narrow ? 24 : 0, 0, 0);
        };
        Services.Friends.Changed += OnChanged;
        Unloaded += (_, _) => Services.Friends.Changed -= OnChanged;
        Build();
        _ = Services.Friends.Refresh();
    }

    private void OnChanged() => DispatcherQueue.TryEnqueue(Build);

    private async Task Run(Func<FriendsApi, string, Task> action)
    {
        _error.Text = "";
        if (await Services.Friends.Do(action) is { } problem) _error.Text = problem;
    }

    private void Build()
    {
        _main.Children.Clear();
        _side.Children.Clear();
        var o = Services.Friends.Last;
        _main.Children.Add(Ui.Text("Friends", 34, FontWeights.ExtraBold));
        if (Services.IdStore.Account() == null)
        {
            _main.Children.Add(Ui.Text("Friends use your Mero ID: it keeps your library in step across devices and lets friends find you. No email, no Google account.", 15, null, "OnSurfVar", 6));
            var on = Pill("Turn on Mero ID", true);
            on.HorizontalAlignment = HorizontalAlignment.Left;
            on.Click += async (_, _) =>
            {
                try { await Services.Id.TurnOn(); } catch (Exception e) when (e is HttpRequestException or TaskCanceledException or Mero.Core.Sync.SiteBusy) { _error.Text = "Couldn't reach Mero. Check your connection."; }
                await Services.Friends.Refresh();
                Build();
            };
            _main.Children.Add(on);
            _main.Children.Add(_error);
            return;
        }
        if (o == null) { _main.Children.Add(Ui.Text("Looking for your friends…", 14, null, "OnSurfVar")); return; }

        foreach (var ask in o.ListenAsks)
            _main.Children.Add(Banner($"{ask.Name} wants to listen along with you", "They'll hear what you play, at the same spot in the song.",
                ("Not now", () => Run((api, t) => api.EndListen(t, ask.Id))), ("Let them listen", () => Run((api, t) => api.AllowListen(t, ask.Id)))));
        foreach (var l in o.Listeners)
            _main.Children.Add(Banner($"{l.Name} is listening along with you", null, ("Stop", () => Run((api, t) => api.EndListen(t, l.Id)))));
        if (o.Following is { } f)
            _main.Children.Add(Banner(f.Accepted ? $"You're listening along with {f.Host.Name}" : $"Waiting for {f.Host.Name} to let you listen",
                f.Accepted ? "Play something yourself and you'll stop following." : null,
                (f.Accepted ? "Stop" : "Cancel", () => Services.Friends.Stop(f.Host.Id))));

        _main.Children.Add(_error);
        var live = o.Friends.Where(x => IsLive(x, o.Now)).ToList();
        var rest = o.Friends.Except(live).ToList();
        if (o.Friends.Count == 0)
            _main.Children.Add(Ui.Text("No friends on Mero yet. Send your friend link, or add someone by their username on the right.", 15, null, "OnSurfVar", 3));
        if (live.Count > 0) { _main.Children.Add(Ui.Section("Listening now")); foreach (var x in live) _main.Children.Add(FriendRow(x, o, true)); }
        if (rest.Count > 0) { _main.Children.Add(Ui.Section(live.Count > 0 ? "Everyone else" : "Your friends")); foreach (var x in rest) _main.Children.Add(FriendRow(x, o, false)); }

        Side(o);
    }

    private static bool IsLive(Friend f, long now) => f.Presence is { Playing: true } p && now - p.At < ListenAlong.StaleAfterMs;

    private Border Banner(string title, string? line, params (string Label, Func<Task> Act)[] buttons)
    {
        var grid = new Grid { ColumnSpacing = 12, Padding = new Thickness(16, 12, 12, 12) };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var text = new StackPanel { Spacing = 2, VerticalAlignment = VerticalAlignment.Center };
        text.Children.Add(Ui.Text(title, 15, FontWeights.Bold, "OnBg", 2));
        if (line != null) text.Children.Add(Ui.Text(line, 13, null, "OnSurfVar", 2));
        grid.Children.Add(text);
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, VerticalAlignment = VerticalAlignment.Center };
        for (var i = 0; i < buttons.Length; i++)
        {
            var (label, act) = buttons[i];
            var last = i == buttons.Length - 1;
            var b = Pill(label, last);
            b.Click += async (_, _) => await act();
            row.Children.Add(b);
        }
        Grid.SetColumn(row, 1);
        grid.Children.Add(row);
        return new Border { Background = Ui.B("SecContainer"), CornerRadius = new CornerRadius(20), Child = grid };
    }

    private static Button Pill(string label, bool primary) => new()
    {
        Content = Ui.Text(label, 13, FontWeights.Bold, primary ? "OnAccent" : "OnBg"), Height = 36, Padding = new Thickness(16, 0, 16, 0),
        CornerRadius = new CornerRadius(18), Background = Ui.B(primary ? "Accent" : "Clear"), BorderThickness = new Thickness(0),
    };

    /// <summary>A friend's initial in a soft circle: there are no profile pictures.</summary>
    private static Border Avatar(string name, double size)
    {
        var hue = Theme.Accents[Math.Abs(name.GetHashCode()) % Theme.Accents.Length];
        return new Border
        {
            Width = size, Height = size, CornerRadius = new CornerRadius(size / 2), Background = new SolidColorBrush(Theme.Argb(hue.Dark[2])),
            Child = new TextBlock { Text = name[..1].ToUpperInvariant(), FontFamily = Ui.Font, FontSize = size * 0.42, FontWeight = FontWeights.Bold,
                Foreground = new SolidColorBrush(Theme.Argb(hue.Dark[3])), HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center },
        };
    }

    private static string Ago(long ms) => ms < 60_000 ? "just now" : ms < 3_600_000 ? $"{ms / 60_000} min ago" : ms < 86_400_000 ? $"{ms / 3_600_000} h ago" : $"{ms / 86_400_000} d ago";

    private Grid FriendRow(Friend f, FriendsOverview o, bool live)
    {
        var row = new Grid { ColumnSpacing = 14, Padding = new Thickness(14, 10, 12, 10), CornerRadius = new CornerRadius(18), Background = Ui.B("Surf2") };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var avatar = new Grid();
        avatar.Children.Add(Avatar(f.Name, 46));
        if (live) avatar.Children.Add(new Border { Width = 14, Height = 14, CornerRadius = new CornerRadius(7), Background = new SolidColorBrush(Theme.Argb(0xFF7FD8CA)),
            BorderBrush = Ui.B("Surf2"), BorderThickness = new Thickness(3), HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Bottom });
        row.Children.Add(avatar);
        var text = new StackPanel { VerticalAlignment = VerticalAlignment.Center, Spacing = 2 };
        text.Children.Add(Ui.Text(f.Name + (f.Username != null ? "  ·  @" + f.Username : ""), 15, FontWeights.Bold));
        var p = f.Presence;
        var line = !f.Sharing ? "Keeps what they play private"
            : p == null ? "Hasn't played anything yet"
            : (live ? "▶ " : "") + p.Title + " · " + p.Artist + (live ? "" : " · " + Ago(o.Now - p.At));
        text.Children.Add(Ui.Text(line, 13, null, "OnSurfVar"));
        Grid.SetColumn(text, 1); row.Children.Add(text);
        if (p != null && f.Sharing)
        {
            var cover = Ui.Cover(p.Thumb, 44, 10, 88);
            Grid.SetColumn(cover, 2); row.Children.Add(cover);
        }
        Button? action = null;
        if (o.Following?.Host.Id == f.Id)
        {
            action = Pill(o.Following.Accepted ? "Stop" : "Cancel", false);
            action.Click += async (_, _) => await Services.Friends.Stop(f.Id);
        }
        else if (live && f.Sharing)
        {
            action = Pill("Listen along", true);
            action.Click += async (_, _) => await Run((api, t) => api.AskToListen(t, f.Id));
        }
        else if (p != null && f.Sharing)
        {
            action = Pill("Play song", false);
            action.Click += (_, _) => PlaySongs([new Song(p.Video, p.Title, p.Artist, "", (int)(p.DurationMs / 1000), p.Thumb)], 0);
        }
        if (action != null) { Grid.SetColumn(action, 3); row.Children.Add(action); }
        var more = Ui.IconButton(Ui.More, "More", () => { }, 36, 16, "OnSurfVar");
        more.Click += (_, _) =>
        {
            var m = new MenuFlyout();
            var remove = new MenuFlyoutItem { Text = "Remove " + f.Name };
            remove.Click += async (_, _) => await Run((api, t) => api.Remove(t, f.Id));
            m.Items.Add(remove);
            m.ShowAt(more);
        };
        Grid.SetColumn(more, 4); row.Children.Add(more);
        return row;
    }

    private static Border Card(params UIElement[] children)
    {
        var p = new StackPanel { Spacing = 10, Padding = new Thickness(18) };
        foreach (var c in children) p.Children.Add(c);
        return new Border { Background = Ui.B("Surf2"), CornerRadius = new CornerRadius(22), Child = p };
    }

    private void Side(FriendsOverview o)
    {
        var who = new TextBox { PlaceholderText = "Their username or friend link", FontFamily = Ui.Font };
        var send = Pill("Send request", true);
        send.HorizontalAlignment = HorizontalAlignment.Stretch;
        send.Click += async (_, _) => { if (who.Text.Trim().Length > 0) await Run((api, t) => api.Ask(t, who.Text)); };
        who.KeyDown += async (_, e) => { if (e.Key == Windows.System.VirtualKey.Enter && who.Text.Trim().Length > 0) await Run((api, t) => api.Ask(t, who.Text)); };
        var link = FriendLink.For(o.Me.Code);
        var copy = Pill("Copy", false);
        copy.Background = Ui.B("Surf3");
        copy.Click += (_, _) =>
        {
            var pkg = new Windows.ApplicationModel.DataTransfer.DataPackage();
            pkg.SetText(link);
            Windows.ApplicationModel.DataTransfer.Clipboard.SetContent(pkg);
            copy.Content = Ui.Text("Copied", 13, FontWeights.Bold);
        };
        var linkRow = new Grid { ColumnSpacing = 8 };
        linkRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        linkRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        linkRow.Children.Add(new Border { Background = Ui.B("Bg"), CornerRadius = new CornerRadius(12), Padding = new Thickness(12, 9, 12, 9), Child = Ui.Text(link.Replace("https://", ""), 13, FontWeights.SemiBold) });
        Grid.SetColumn(copy, 1); linkRow.Children.Add(copy);
        _side.Children.Add(Card(Ui.Text("Add a friend", 16, FontWeights.ExtraBold), who, send, Ui.Text("Your friend link", 13, null, "OnSurfVar"), linkRow));

        if (o.Incoming.Count + o.Outgoing.Count > 0)
        {
            var list = new List<UIElement> { Ui.Text("Requests", 16, FontWeights.ExtraBold) };
            foreach (var r in o.Incoming) list.Add(RequestRow(r, true));
            foreach (var r in o.Outgoing) list.Add(RequestRow(r, false));
            _side.Children.Add(Card([.. list]));
        }

        var name = new TextBox { Header = "Your name for friends", Text = o.Me.Name ?? "", MaxLength = 40, FontFamily = Ui.Font };
        name.LostFocus += async (_, _) => { if (name.Text.Trim() != (o.Me.Name ?? "")) await Run((api, t) => api.SetMe(t, name: name.Text.Trim())); };
        var share = new ToggleSwitch { Header = "Friends can see what I'm playing", IsOn = o.Me.Share, FontFamily = Ui.Font };
        share.Toggled += async (_, _) => await Run((api, t) => api.SetMe(t, share: share.IsOn));
        _side.Children.Add(Card(Ui.Text("You", 16, FontWeights.ExtraBold), name, share));
    }

    private Grid RequestRow(Person r, bool incoming)
    {
        var row = new Grid { ColumnSpacing = 10 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.Children.Add(Avatar(r.Name, 34));
        var name = Ui.Text(incoming ? r.Name : r.Name + " · waiting", 14, FontWeights.SemiBold);
        name.VerticalAlignment = VerticalAlignment.Center;
        Grid.SetColumn(name, 1); row.Children.Add(name);
        var buttons = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 4 };
        var no = Pill(incoming ? "Decline" : "Cancel", false);
        no.Click += async (_, _) => await Run((api, t) => api.Remove(t, r.Id));
        buttons.Children.Add(no);
        if (incoming)
        {
            var yes = Pill("Accept", true);
            yes.Click += async (_, _) => await Run((api, t) => api.Accept(t, r.Id));
            buttons.Children.Add(yes);
        }
        Grid.SetColumn(buttons, 2); row.Children.Add(buttons);
        return row;
    }
}
