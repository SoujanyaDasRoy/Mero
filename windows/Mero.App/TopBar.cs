using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Mero.App;

/// <summary>
/// The slim bar at the top: the mark over the sidebar, and a search field in the middle. It is also the window's
/// title bar, so the empty parts drag the window.
/// </summary>
public sealed class TopBar : UserControl
{
    private readonly Image _mark = new() { Height = 22, Width = 28 };
    private readonly TextBlock _word = Ui.Text("Mero", 20, FontWeights.Bold);
    private readonly Button _back;
    private readonly StackPanel _brand = new() { Orientation = Orientation.Horizontal, Spacing = 10, Padding = new Thickness(24, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center, Width = 244 };

    /// <summary>The logo is drawn in two inks so it reads on both themes.</summary>
    public void SetMark(bool dark) =>
        _mark.Source = new Microsoft.UI.Xaml.Media.Imaging.BitmapImage(new Uri(Path.Combine(AppContext.BaseDirectory, "Assets", dark ? "mero_mark_light.png" : "mero_mark_dark.png")));

    /// <summary>The logo area is as wide as the sidebar under it.</summary>
    public void SetWidth(double width)
    {
        var narrow = width < 1000;
        _brand.Width = narrow ? 76 : 244;
        _word.Visibility = narrow ? Visibility.Collapsed : Visibility.Visible;
    }

    private void Sync()
    {
        _back.IsEnabled = Nav.CanGoBack;
        _back.Opacity = Nav.CanGoBack ? 1 : 0.35;
    }

    public TopBar()
    {
        _word.VerticalAlignment = VerticalAlignment.Center;
        _brand.Children.Add(_mark);
        _brand.Children.Add(_word);

        // back, then the search field: a pill that opens quick search (Ctrl K)
        _back = Ui.IconButton(Ui.Back, "Back", () => { Nav.Back(); MainWindow.Main.CloseNowPlaying(); }, 36, 20, "OnBg");
        _back.Margin = new Thickness(0, 0, 8, 0);
        Nav.Navigated += _ => Sync();
        Sync();
        var hint = new Border { CornerRadius = new CornerRadius(7), Padding = new Thickness(8, 2, 8, 2), Background = Ui.B("Surf4"), Child = Ui.Text("Ctrl K", 12, FontWeights.Medium, "OnSurfVar") };
        var inner = new Grid { ColumnSpacing = 10 };
        inner.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        inner.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        inner.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        inner.Children.Add(Ui.Glyph(Ui.Search, 15, "OnSurfVar"));
        var hintText = Ui.Text("Search songs, artists, albums", 14, null, "OnSurfVar");
        Grid.SetColumn(hintText, 1); inner.Children.Add(hintText);
        Grid.SetColumn(hint, 2); inner.Children.Add(hint);
        var search = new Button
        {
            Content = inner, Height = 38, HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch,
            Padding = new Thickness(16, 0, 8, 0), CornerRadius = new CornerRadius(Ui.Radius), BorderThickness = new Thickness(0), VerticalAlignment = VerticalAlignment.Center,
        };
        Ui.Colors(search, "Surf1", "Surf3");
        search.BorderThickness = new Thickness(1); // a hairline so the field reads as a field
        search.Resources["ButtonBorderBrush"] = Ui.B("OutlineVar");
        search.Resources["ButtonBorderBrushPointerOver"] = Ui.B("Outline");
        search.Resources["ButtonBorderBrushPressed"] = Ui.B("Outline");
        search.Click += (_, _) => MainWindow.Main.ShowQuickSearch();
        ToolTipService.SetToolTip(search, "Search (Ctrl K)");

        var middle = new Grid { MaxWidth = 680, HorizontalAlignment = HorizontalAlignment.Stretch, VerticalAlignment = VerticalAlignment.Center };
        middle.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        middle.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        middle.Children.Add(_back);
        Grid.SetColumn(search, 1); middle.Children.Add(search);

        // same surface as the sidebar, so the two read as one frame around the page
        var grid = new Grid { Height = 60, Background = Ui.B("Clear") };
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(160) }); // the window's own buttons
        grid.Children.Add(_brand);
        Grid.SetColumn(middle, 1); grid.Children.Add(middle);
        Content = grid;
    }
}
