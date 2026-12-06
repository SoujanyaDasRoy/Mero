using Mero.Core.Playback;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Windows.UI.Text;

namespace Mero.App;

/// <summary>Ten bands and a preamp, with the phone's presets. Moving a slider is heard straight away.</summary>
public sealed class EqualizerPage : ScrollPage
{
    private readonly Slider[] _bands = new Slider[10];
    private readonly Slider _preamp = new() { Minimum = -12, Maximum = 12, Width = 240, StepFrequency = 0.5 };
    private readonly WrapPanel _presets = new();
    private bool _loading;

    public EqualizerPage()
    {
        BackHeader("Equalizer", "Applies to everything you play on this PC");
        Body.Children.Add(_presets);

        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8, Margin = new Thickness(0, 24, 0, 0) };
        for (var i = 0; i < 10; i++)
        {
            var s = _bands[i] = new Slider { Orientation = Orientation.Vertical, Minimum = -EqPresets.MaxGainDb, Maximum = EqPresets.MaxGainDb, StepFrequency = 1, Height = 220, HorizontalAlignment = HorizontalAlignment.Center };
            s.ValueChanged += (_, _) => Changed();
            var col = new StackPanel { Spacing = 8, Width = 64, HorizontalAlignment = HorizontalAlignment.Center };
            var db = Ui.Text("0", 12, null, "OnSurfVar");
            db.HorizontalAlignment = HorizontalAlignment.Center;
            var idx = i;
            s.ValueChanged += (_, e) => db.Text = ((int)e.NewValue).ToString("+0;-0;0");
            col.Children.Add(db);
            col.Children.Add(s);
            var label = Ui.Text(EqPresets.BandLabels[i], 12, null, "OnSurfVar");
            label.HorizontalAlignment = HorizontalAlignment.Center;
            col.Children.Add(label);
            row.Children.Add(col);
        }
        Body.Children.Add(row);

        Body.Children.Add(Ui.Section("Preamp"));
        var pre = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12 };
        var preText = Ui.Text("0 dB", 14, null, "OnSurfVar");
        _preamp.ValueChanged += (_, e) => { preText.Text = $"{e.NewValue:+0.#;-0.#;0} dB"; Changed(); };
        pre.Children.Add(_preamp);
        pre.Children.Add(preText);
        Body.Children.Add(pre);
        Load();
    }

    private void Load()
    {
        _loading = true;
        var lib = Services.Library;
        var gains = lib.GetString("eq_gains", "").Split(',', StringSplitOptions.RemoveEmptyEntries);
        var preset = lib.GetString("eq_preset", "Flat");
        for (var i = 0; i < 10; i++)
            _bands[i].Value = gains.Length == 10 && float.TryParse(gains[i], out var g) ? g : EqPresets.Presets.TryGetValue(preset, out var p) ? p[i] : 0;
        _preamp.Value = float.TryParse(lib.GetString("eq_preamp", "0"), out var pa) ? pa : 0;
        _loading = false;
        Presets(preset);
    }

    private void Presets(string current)
    {
        _presets.Children.Clear();
        foreach (var name in EqPresets.Presets.Keys)
            _presets.Children.Add(Ui.Chip(name, name == current, () =>
            {
                _loading = true;
                for (var i = 0; i < 10; i++) _bands[i].Value = EqPresets.Presets[name][i];
                _loading = false;
                Services.Library.SetString("eq_preset", name);
                Changed();
                Presets(name);
            }));
    }

    private void Changed()
    {
        if (_loading) return;
        var gains = _bands.Select(b => (float)b.Value).ToList();
        Services.Player.SetEqualizer(gains, (float)_preamp.Value);
        Services.Library.SetString("eq_gains", string.Join(',', gains));
        Services.Library.SetString("eq_preamp", _preamp.Value.ToString("0.#"));
        var match = EqPresets.Presets.FirstOrDefault(p => p.Value.Select(v => (float)v).SequenceEqual(gains)).Key;
        if (match != Services.Library.GetString("eq_preset", "")) { Services.Library.SetString("eq_preset", match ?? "Custom"); Presets(match ?? "Custom"); }
    }
}
