using Microsoft.UI;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Windows.UI;

namespace Mero.App;

/// <summary>The phone's colour tokens (Theme.kt), as brushes whose colour is changed in place so every screen follows.</summary>
public static class Theme
{
    public sealed record Accent(string Name, uint Swatch, uint[] Dark, uint[] Light, uint Tint);

    // Dark: primary, onPrimary, primaryContainer, onPrimaryContainer, secondaryContainer. Light: same five.
    public static readonly Accent[] Accents =
    [
        new("Violet", 0xFFD0BCFF, [0xFFD0BCFF, 0xFF381E72, 0xFF4F378B, 0xFFEADDFF, 0xFF4A4458], [0xFF6750A4, 0xFFFFFFFF, 0xFFEADDFF, 0xFF21005D, 0xFFE8DEF8], 0xFF2A2233),
        new("Blue", 0xFFA8C7FA, [0xFFA8C7FA, 0xFF0A305F, 0xFF28497A, 0xFFD7E3FF, 0xFF3F4759], [0xFF3F5F90, 0xFFFFFFFF, 0xFFD7E3FF, 0xFF001B3E, 0xFFDCE2F9], 0xFF1E2532),
        new("Peach", 0xFFFFB59D, [0xFFFFB59D, 0xFF5B1A00, 0xFF7D2F0F, 0xFFFFDBCF, 0xFF5A423A], [0xFF9A4529, 0xFFFFFFFF, 0xFFFFDBCF, 0xFF3A0B00, 0xFFFFDDBE], 0xFF2E211C),
        new("Green", 0xFFA6D3A0, [0xFFA6D3A0, 0xFF0C3910, 0xFF265025, 0xFFC2EFBB, 0xFF3F4A3D], [0xFF3F683A, 0xFFFFFFFF, 0xFFC2EFBB, 0xFF0C390D, 0xFFDCE8D5], 0xFF1C2620),
        new("Amber", 0xFFFED703, [0xFFFED703, 0xFF3A2F00, 0xFF5A4A00, 0xFFFFF0A8, 0xFF4C4636], [0xFF765900, 0xFFFFFFFF, 0xFFFFE088, 0xFF241A00, 0xFFF6E4B8], 0xFF2C2718),
        new("Rose", 0xFFFFB1C8, [0xFFFFB1C8, 0xFF5E1133, 0xFF7B2949, 0xFFFFD9E2, 0xFF574149], [0xFF98405E, 0xFFFFFFFF, 0xFFFFD9E2, 0xFF3E001B, 0xFFF8DCE4], 0xFF2F2027),
        new("Teal", 0xFF7FD8CA, [0xFF7FD8CA, 0xFF00382F, 0xFF005045, 0xFF9BF5E6, 0xFF3A4B48], [0xFF00695B, 0xFFFFFFFF, 0xFF9BF5E6, 0xFF00201B, 0xFFD1E8E2], 0xFF162725),
        new("Lime", 0xFFC6E77D, [0xFFC6E77D, 0xFF2C3400, 0xFF414C00, 0xFFE2FF96, 0xFF454B39], [0xFF566500, 0xFFFFFFFF, 0xFFE2FF96, 0xFF191E00, 0xFFE7E8C5], 0xFF25291A),
        new("Crimson", 0xFFFFB3B0, [0xFFFFB3B0, 0xFF680014, 0xFF8C1D2A, 0xFFFFDAD7, 0xFF5A4040], [0xFFA83A3E, 0xFFFFFFFF, 0xFFFFDAD7, 0xFF410006, 0xFFF9DDDC], 0xFF2E2020),
        new("Sky", 0xFF8CD8F0, [0xFF8CD8F0, 0xFF003641, 0xFF004E5C, 0xFFB4EBFF, 0xFF37474C], [0xFF00637A, 0xFFFFFFFF, 0xFFB4EBFF, 0xFF001F27, 0xFFD3E5EC], 0xFF1A2529),
        new("Orchid", 0xFFEDB4E8, [0xFFEDB4E8, 0xFF48204A, 0xFF623763, 0xFFFFD6F8, 0xFF4F4050], [0xFF7B4E7C, 0xFFFFFFFF, 0xFFFFD6F8, 0xFF310936, 0xFFF0DEEE], 0xFF2B2130),
        new("Sand", 0xFFE2C39B, [0xFFE2C39B, 0xFF412D12, 0xFF5A4326, 0xFFFFDDBB, 0xFF4C4436], [0xFF7A5A34, 0xFFFFFFFF, 0xFFFFDDBB, 0xFF2B1700, 0xFFF2E0CC], 0xFF2A2419),
    ];

    // Neutral ramps: background, onBackground, lowest, low, container, high, highest, onSurfaceVariant, outline, outlineVariant, error.
    private static readonly uint[] NeutralDark = [0xFF141218, 0xFFE6E0E9, 0xFF0E0E10, 0xFF1D1B20, 0xFF211F26, 0xFF2B2930, 0xFF36343B, 0xFFCAC4D0, 0xFF938F99, 0xFF49454F, 0xFFFFB4AB];
    private static readonly uint[] NeutralLight = [0xFFFFF8F5, 0xFF201A18, 0xFFFFFFFF, 0xFFFFF1EC, 0xFFFFEAE3, 0xFFFFE3DB, 0xFFF5D8D0, 0xFF53433E, 0xFF85736D, 0xFFD8C4BE, 0xFFBA1A1A];

    private static readonly string[] NeutralKeys = ["Bg", "OnBg", "Surf0", "Surf1", "Surf2", "Surf3", "Surf4", "OnSurfVar", "Outline", "OutlineVar", "Error"];
    private static readonly string[] AccentKeys = ["Accent", "OnAccent", "AccentContainer", "OnAccentContainer", "SecContainer"];

    public static bool Dark { get; private set; } = true;
    public static Accent Current { get; private set; } = Accents[4];

    public static Color Argb(uint v) => Color.FromArgb((byte)(v >> 24), (byte)(v >> 16), (byte)(v >> 8), (byte)v);

    /// <summary>Creates the brushes (first call) or recolours them in place.</summary>
    public static void Apply(string accentName, bool dark)
    {
        Current = Accents.FirstOrDefault(a => a.Name.Equals(accentName, StringComparison.OrdinalIgnoreCase)) ?? Accents[4];
        Dark = dark;
        var n = dark ? NeutralDark : NeutralLight;
        for (var i = 0; i < NeutralKeys.Length; i++) Set(NeutralKeys[i], n[i]);
        var a = dark ? Current.Dark : Current.Light;
        for (var i = 0; i < AccentKeys.Length; i++) Set(AccentKeys[i], a[i]);
        // WinUI controls (slider, buttons, focus) read these; follow the accent instead of Windows'.
        Set("AccentFillColorDefaultBrush", a[0]);
        Set("AccentFillColorSecondaryBrush", a[0]);
        Set("AccentFillColorTertiaryBrush", a[0]);
        Set("TextOnAccentFillColorPrimaryBrush", a[1]);
        Set("PlayerTint", dark ? Current.Tint : a[2]);
        Set("Scrim", dark ? 0xCC000000 : 0x99000000);
        Set("Hover", dark ? 0x14FFFFFFu : 0x14000000u);
        Set("Clear", 0u);
    }

    public static SolidColorBrush Brush(string key) => (SolidColorBrush)Application.Current.Resources[key];

    private static void Set(string key, uint argb)
    {
        var res = Application.Current.Resources;
        if (res.TryGetValue(key, out var existing) && existing is SolidColorBrush b) b.Color = Argb(argb);
        else res[key] = new SolidColorBrush(Argb(argb));
    }
}
