using System.Text.Json.Nodes;
using Mero.Core.Playback;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Shapes;

namespace Mero.App;

/// <summary>
/// Ten bands with a live curve of what they really do, the phone's presets plus imported ones (AutoEq headphone profiles,
/// Equalizer APO files), and "Match loudness": the preamp follows the curve so every preset plays about as loud as flat.
/// </summary>
public sealed class EqualizerPage : ScrollPage
{
    private readonly Slider[] _bands = new Slider[10];
    private readonly TextBlock[] _values = new TextBlock[10];
    private readonly Slider _preamp = new() { Minimum = -12, Maximum = 6, Width = 280, StepFrequency = 0.1 };
    private readonly TextBlock _preText = Ui.Text("0 dB", 14, FontWeights.SemiBold);
    private readonly ToggleSwitch _on = new() { OnContent = "On", OffContent = "Off", FontFamily = Ui.Font };
    private readonly ToggleSwitch _match = new() { Header = "Match loudness", OnContent = "Presets play about as loud as flat", OffContent = "Set the preamp yourself", FontFamily = Ui.Font };
    private readonly WrapPanel _presets = new();
    private readonly Polyline _curve = new() { StrokeThickness = 3, StrokeLineJoin = PenLineJoin.Round };
    private readonly Canvas _plot = new() { Height = 140 };
    private readonly TextBlock _status = Ui.Text("", 13, null, "OnSurfVar", 2);
    private bool _loading;

    private static Mero.Core.Data.Library Lib => Services.Library;

    public EqualizerPage()
    {
        var head = new Grid { Margin = new Thickness(0, 4, 0, 12) };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var titles = new StackPanel { Spacing = 4 };
        titles.Children.Add(Ui.Text("Equalizer", 32, FontWeights.SemiBold));
        titles.Children.Add(Ui.Text("Applies to everything you play on this PC", 14, null, "OnSurfVar"));
        head.Children.Add(titles);
        Grid.SetColumn(_on, 1); head.Children.Add(_on);
        Body.Children.Add(head);
        Body.Children.Add(_presets);
        Body.Children.Add(_status);

        // The curve: what the bands add up to, on a log frequency axis, ±12 dB.
        _curve.Stroke = Ui.B("Accent");
        var zero = new Line { Stroke = Ui.B("OutlineVar"), StrokeThickness = 1, StrokeDashArray = [4, 4] };
        _plot.Children.Add(zero);
        _plot.Children.Add(_curve);
        _plot.SizeChanged += (_, e) => { zero.X1 = 0; zero.X2 = e.NewSize.Width; zero.Y1 = zero.Y2 = e.NewSize.Height / 2; Redraw(); };
        Body.Children.Add(new Border { Background = Ui.B("Surf2"), CornerRadius = new CornerRadius(Ui.RadiusGroup), Padding = new Thickness(16), Margin = new Thickness(0, 16, 0, 8), Child = _plot });

        var row = new Grid { Margin = new Thickness(0, 8, 0, 0) };
        for (var i = 0; i < 10; i++)
        {
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            var s = _bands[i] = new Slider { Orientation = Orientation.Vertical, Minimum = -EqPresets.MaxGainDb, Maximum = EqPresets.MaxGainDb, StepFrequency = 0.5, Height = 200, HorizontalAlignment = HorizontalAlignment.Center };
            var v = _values[i] = Ui.Text("0", 12, FontWeights.SemiBold, "OnSurfVar");
            v.HorizontalAlignment = HorizontalAlignment.Center;
            s.ValueChanged += (_, e) => { v.Text = e.NewValue.ToString("+0.#;-0.#;0"); Changed(); };
            var col = new StackPanel { Spacing = 8, HorizontalAlignment = HorizontalAlignment.Center };
            col.Children.Add(v);
            col.Children.Add(s);
            var label = Ui.Text(EqPresets.BandLabels[i], 12, null, "OnSurfVar");
            label.HorizontalAlignment = HorizontalAlignment.Center;
            col.Children.Add(label);
            Grid.SetColumn(col, i);
            row.Children.Add(col);
        }
        Body.Children.Add(row);

        var pre = new StackPanel { Spacing = 8, Margin = new Thickness(0, 24, 0, 0) };
        pre.Children.Add(_match);
        var preRow = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
        preRow.Children.Add(Ui.Text("Preamp", 14, null, "OnSurfVar"));
        preRow.Children.Add(_preamp);
        preRow.Children.Add(_preText);
        pre.Children.Add(preRow);
        Body.Children.Add(pre);

        _preamp.ValueChanged += (_, e) => { _preText.Text = $"{e.NewValue:+0.0;-0.0;0} dB"; Changed(); };
        _match.Toggled += (_, _) => { _preamp.IsEnabled = !_match.IsOn; Lib.SetString("eq_match", _match.IsOn ? "on" : "off"); Changed(); };
        _on.Toggled += (_, _) => { Lib.SetString("eq_on", _on.IsOn ? "on" : "off"); Changed(); };
        Load();
    }

    /// <summary>Imported profiles: name to ten gains, kept as JSON in one setting.</summary>
    private static Dictionary<string, float[]> Imported()
    {
        var map = new Dictionary<string, float[]>();
        try
        {
            if (JsonNode.Parse(Lib.GetString("eq_imported", "{}")) is JsonObject o)
                foreach (var (k, v) in o)
                    if (v is JsonArray a && a.Count == 10) map[k] = a.Select(x => x!.GetValue<float>()).ToArray();
        }
        catch (System.Text.Json.JsonException) { }
        return map;
    }

    private void Load()
    {
        _loading = true;
        var gains = Lib.GetString("eq_gains", "").Split(',', StringSplitOptions.RemoveEmptyEntries);
        var preset = Lib.GetString("eq_preset", "Flat");
        for (var i = 0; i < 10; i++)
            _bands[i].Value = gains.Length == 10 && float.TryParse(gains[i], out var g) ? g : EqPresets.Presets.TryGetValue(preset, out var p) ? p[i] : 0;
        _preamp.Value = float.TryParse(Lib.GetString("eq_preamp", "0"), out var pa) ? pa : 0;
        _on.IsOn = Lib.GetString("eq_on", "on") == "on";
        _match.IsOn = Lib.GetString("eq_match", "on") == "on";
        _preamp.IsEnabled = !_match.IsOn;
        _loading = false;
        Presets(preset);
        Changed();
    }

    private void Presets(string current)
    {
        _presets.Children.Clear();
        var all = EqPresets.Presets.ToDictionary(p => p.Key, p => p.Value.Select(v => (float)v).ToArray());
        foreach (var (k, v) in Imported()) all[k] = v;
        foreach (var (name, gains) in all)
            _presets.Children.Add(Spaced(Ui.Chip(name, name == current, () => Apply(name, gains))));
        _presets.Children.Add(Spaced(Ui.Chip("+ Import preset…", false, Import)));
    }

    private static Border Spaced(Border chip) { chip.Margin = new Thickness(0, 0, 8, 8); return chip; }

    private void Apply(string name, float[] gains)
    {
        _loading = true;
        for (var i = 0; i < 10; i++) _bands[i].Value = gains[i];
        _loading = false;
        Lib.SetString("eq_preset", name);
        Changed();
        Presets(name);
    }

    /// <summary>
    /// An AutoEq profile (ParametricEQ, FixedBandEQ or GraphicEQ .txt, from github.com/jaakkopasanen/AutoEq) or an
    /// Equalizer APO config, fitted onto the ten bands and kept as a preset.
    /// </summary>
    private async void Import()
    {
        var picker = new Windows.Storage.Pickers.FileOpenPicker();
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(MainWindow.Main));
        picker.FileTypeFilter.Add(".txt");
        picker.FileTypeFilter.Add(".cfg");
        var file = await picker.PickSingleFileAsync();
        if (file == null) return;
        var text = await Windows.Storage.FileIO.ReadTextAsync(file);
        if (EqDesign.Parse(text) is not { } profile)
        {
            _status.Text = "That file isn't an equalizer profile. Use an AutoEq ParametricEQ, FixedBandEQ or GraphicEQ .txt, or an Equalizer APO config.";
            return;
        }
        var gains = EqDesign.Fit(profile);
        var name = System.IO.Path.GetFileNameWithoutExtension(file.Name).Replace(" ParametricEQ", "").Replace(" FixedBandEQ", "").Replace(" GraphicEQ", "").Trim();
        if (name.Length > 28) name = name[..28];
        var o = JsonNode.Parse(Lib.GetString("eq_imported", "{}")) as JsonObject ?? [];
        o[name] = new JsonArray(gains.Select(g => (JsonNode)g).ToArray());
        Lib.SetString("eq_imported", o.ToJsonString());
        _status.Text = $"Imported \"{name}\". Fitted to Mero's ten bands.";
        Apply(name, gains);
    }

    private void Changed()
    {
        if (_loading) return;
        var gains = _bands.Select(b => (float)b.Value).ToList();
        if (_match.IsOn)
        {
            _loading = true;
            _preamp.Value = EqDesign.AutoPreampDb(gains);
            _loading = false;
        }
        _preText.Text = $"{_preamp.Value:+0.0;-0.0;0} dB";
        var on = _on.IsOn;
        Services.Player.SetEqualizer(on ? gains : new float[10], on ? (float)_preamp.Value : 0f);
        Lib.SetString("eq_gains", string.Join(',', gains));
        Lib.SetString("eq_preamp", _preamp.Value.ToString("0.0", System.Globalization.CultureInfo.InvariantCulture));
        Redraw();
    }

    private void Redraw()
    {
        var w = _plot.ActualWidth; var h = _plot.ActualHeight;
        if (w <= 0) return;
        var filters = EqDesign.Bands(_bands.Select(b => (float)b.Value).ToList());
        var points = new PointCollection();
        for (var x = 0; x <= 120; x++)
        {
            var f = 20 * Math.Pow(1000, x / 120.0);
            var db = Math.Clamp(EqDesign.ResponseDb(filters, f), -13, 13);
            points.Add(new Windows.Foundation.Point(w * x / 120.0, h / 2 - db / 13 * (h / 2)));
        }
        _curve.Points = points;
        _curve.Opacity = _on.IsOn ? 1 : 0.35;
    }
}
