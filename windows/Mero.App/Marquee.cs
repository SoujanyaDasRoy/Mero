using Windows.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;

namespace Mero.App;

/// <summary>One line of text. When it is wider than its space it slides right to left on a loop instead of being cut off.</summary>
public sealed class Marquee : UserControl
{
    private const double Gap = 56, Speed = 42, Hold = 1.6; // px between repeats, px per second, seconds paused at the start
    private readonly TextBlock _a, _b;
    private readonly Canvas _box = new(); // a canvas asks for no width, so a long title never widens the bar
    private readonly StackPanel _row = new() { Orientation = Orientation.Horizontal, Spacing = Gap };
    private readonly TranslateTransform _move = new();
    private Storyboard? _sb;
    private double _width;

    public Marquee(string text, double size, FontWeight weight, string color)
    {
        TextBlock Make() { var t = Ui.Text(text, size, weight, color); t.TextTrimming = TextTrimming.None; return t; }
        _a = Make(); _b = Make();
        _a.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
        _box.Height = _a.DesiredSize.Height;
        _row.RenderTransform = _move;
        _row.Children.Add(_a);
        _box.Children.Add(_row);
        Content = _box;
        HorizontalContentAlignment = HorizontalAlignment.Stretch;
        _box.SizeChanged += (_, e) =>
        {
            _box.Clip = new RectangleGeometry { Rect = new Windows.Foundation.Rect(0, 0, e.NewSize.Width, e.NewSize.Height) };
            if (e.NewSize.Width != _width) { _width = e.NewSize.Width; Slide(); }
        };
    }

    public string Text
    {
        get => _a.Text;
        set { if (value == _a.Text) return; _a.Text = _b.Text = value; Slide(); } // refreshes re-send the same text: don't restart the slide
    }

    public Brush Color { set { _a.Foreground = _b.Foreground = value; } }

    private void Slide()
    {
        _sb?.Stop(); _sb = null; _move.X = 0;
        _row.Children.Remove(_b);
        _a.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
        var w = _a.DesiredSize.Width;
        if (_width <= 0 || w <= _width + 1) return;
        _row.Children.Add(_b); // a second copy follows the first, so the loop has no jump
        var dist = w + Gap;
        var anim = new DoubleAnimationUsingKeyFrames { RepeatBehavior = RepeatBehavior.Forever, EnableDependentAnimation = true };
        anim.KeyFrames.Add(new DiscreteDoubleKeyFrame { KeyTime = TimeSpan.Zero, Value = 0 });
        anim.KeyFrames.Add(new LinearDoubleKeyFrame { KeyTime = TimeSpan.FromSeconds(Hold), Value = 0 });
        anim.KeyFrames.Add(new LinearDoubleKeyFrame { KeyTime = TimeSpan.FromSeconds(Hold + dist / Speed), Value = -dist });
        Storyboard.SetTarget(anim, _move);
        Storyboard.SetTargetProperty(anim, "X");
        _sb = new Storyboard();
        _sb.Children.Add(anim);
        _sb.Begin();
    }
}
