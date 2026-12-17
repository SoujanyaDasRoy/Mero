using System.Reflection;
using Microsoft.UI.Input;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Media;

namespace Mero.App;

/// <summary>
/// Whatever can be clicked shows a hand, and washes slightly when the pointer is over it.
/// Buttons, sliders and switches are recognised on their own; anything else says so with <see cref="Hand"/> or <see cref="Wash"/>.
/// </summary>
public static class Hover
{
    private static readonly DependencyProperty ClickableProperty =
        DependencyProperty.RegisterAttached("Clickable", typeof(bool), typeof(Hover), new PropertyMetadata(false));

    // UIElement.ProtectedCursor is protected, so only a subclass may set it; one handler on the window's root does it for everything below.
    private static readonly PropertyInfo? Cursor = typeof(UIElement).GetProperty("ProtectedCursor", BindingFlags.Instance | BindingFlags.NonPublic);
    private static readonly InputCursor HandCursor = InputSystemCursor.Create(InputSystemCursorShape.Hand);
    private static bool _hand;

    /// <summary>Marks an element as clickable: the pointer becomes a hand over it.</summary>
    public static T Hand<T>(this T e) where T : FrameworkElement
    {
        e.SetValue(ClickableProperty, true);
        return e;
    }

    /// <summary>Hand, plus the element's background changes to <paramref name="hover"/> while the pointer is over it.</summary>
    public static T Wash<T>(this T e, string hover = "Hover") where T : FrameworkElement
    {
        e.Hand();
        Brush? rest = null;
        Brush? Get() => e is Border b ? b.Background : (e as Panel)?.Background;
        void Set(Brush? v) { if (e is Border b) b.Background = v; else if (e is Panel p) p.Background = v; }
        e.PointerEntered += (_, _) => { if (Ui.Scrolling) return; rest = Get(); Set(Ui.B(hover)); };
        e.PointerExited += (_, _) => { if (rest != null) Set(rest); rest = null; };
        return e;
    }

    /// <summary>Call from the root's PointerMoved (handled events included): picks the hand or the arrow for what is under the pointer.</summary>
    public static void Track(UIElement root, object? source)
    {
        var want = Clickable(source as DependencyObject);
        if (want == _hand) return;
        _hand = want;
        Cursor?.SetValue(root, want ? HandCursor : null);
    }

    private static bool Clickable(DependencyObject? d)
    {
        for (; d != null; d = VisualTreeHelper.GetParent(d))
        {
            switch (d)
            {
                case TextBox or PasswordBox or AutoSuggestBox or RichEditBox: return false; // these keep their own text cursor
                case ButtonBase { IsEnabled: true } or Slider or ToggleSwitch or ComboBox: return true;
                case FrameworkElement fe when (bool)fe.GetValue(ClickableProperty): return true;
            }
        }
        return false;
    }
}
