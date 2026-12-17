using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;

namespace Mero.App;

/// <summary>
/// A thin scrubber: a hairline track and an accent fill, with a small handle that appears under the pointer. Used for
/// the song position and for volume, so both feel the same.
/// </summary>
public sealed class SeekBar : Grid
{
    private readonly Border _track = new() { CornerRadius = new CornerRadius(2), VerticalAlignment = VerticalAlignment.Center, Height = 4 };
    private readonly Border _fill = new() { CornerRadius = new CornerRadius(2), VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Left, Height = 4 };
    private readonly Border _handle = new() { Width = 14, Height = 14, CornerRadius = new CornerRadius(7), VerticalAlignment = VerticalAlignment.Center, HorizontalAlignment = HorizontalAlignment.Left, Opacity = 0 };
    private double _max = 1, _value;
    private bool _hover;

    public bool Dragging { get; private set; }

    /// <summary>Raised for every change the person makes, while pressing, moving and releasing.</summary>
    public event Action<double>? Changed;

    /// <summary>Raised once when the pointer is released: the value to commit (seek, set volume).</summary>
    public event Action<double>? Committed;

    public SeekBar()
    {
        this.Hand();
        Height = 20;
        Background = Ui.B("Clear"); // an invisible fill, so the whole strip takes the pointer
        _track.Background = Ui.B("Surf3");
        _fill.Background = Ui.B("Accent");
        _handle.Background = Ui.B("OnBg");
        Children.Add(_track);
        Children.Add(_fill);
        Children.Add(_handle);
        SizeChanged += (_, _) => Layout();
        PointerEntered += (_, _) => { _hover = true; Look(); };
        PointerExited += (_, _) => { _hover = false; Look(); };
        PointerPressed += (_, e) => { CapturePointer(e.Pointer); Dragging = true; Set(e); Look(); };
        PointerMoved += (_, e) => { if (Dragging) Set(e); };
        PointerReleased += (_, e) => { if (!Dragging) return; Dragging = false; ReleasePointerCapture(e.Pointer); Set(e); Committed?.Invoke(_value); Look(); };
        PointerCaptureLost += (_, _) => { if (Dragging) { Dragging = false; Look(); } };
    }

    public double Maximum { get => _max; set { _max = Math.Max(value, 0.0001); Layout(); } }

    public double Value { get => _value; set { if (Dragging) return; _value = Math.Clamp(value, 0, _max); Layout(); } }

    private void Set(PointerRoutedEventArgs e)
    {
        var w = ActualWidth;
        if (w <= 0) return;
        _value = Math.Clamp(e.GetCurrentPoint(this).Position.X / w, 0, 1) * _max;
        Layout();
        Changed?.Invoke(_value);
    }

    private void Look()
    {
        var thick = _hover || Dragging ? 7 : 4;
        _track.Height = _fill.Height = thick;
        _handle.Opacity = _hover || Dragging ? 1 : 0;
    }

    private void Layout()
    {
        var w = ActualWidth * (_value / _max);
        _fill.Width = Math.Max(0, w);
        _handle.Margin = new Thickness(Math.Clamp(w - 7, 0, Math.Max(0, ActualWidth - 14)), 0, 0, 0);
    }
}
