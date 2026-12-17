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
        new("Cherry", 0xFFFF375F, [0xFFFF375F, 0xFFFFFFFF, 0xFF5A1F2B, 0xFFFFD9E0, 0xFF3A3A3C], [0xFFFA2D48, 0xFFFFFFFF, 0xFFFFE3E7, 0xFF5C0A18, 0xFFE8E8ED], 0xFF2B1B20),
        new("Glacier", 0xFF7DBFCF, [0xFF7DBFCF, 0xFF06262D, 0xFF1A4852, 0xFFC9EEF6, 0xFF1F2E33], [0xFF1F6F80, 0xFFFFFFFF, 0xFFCDEBF2, 0xFF00252C, 0xFFDDE9EC], 0xFF152327),
        new("Violet", 0xFFC5A8FF, [0xFFC5A8FF, 0xFF381E72, 0xFF4F378B, 0xFFEADDFF, 0xFF4A4458], [0xFF7955B5, 0xFFFFFFFF, 0xFFEADDFF, 0xFF21005D, 0xFFE8DEF8], 0xFF2A2233),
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

    // Neutral ramps: background (the page panel), onBackground, lowest, low, container, high, highest, onSurfaceVariant, outline, outlineVariant, error, chrome (sidebar and top bar, a step off the page).
    private static readonly uint[] NeutralDark = [0xFF19191B, 0xFFF5F5F7, 0xFF222225, 0xFF242427, 0xFF2C2C30, 0xFF353539, 0xFF414146, 0xFFA1A1A6, 0xFF8E8E93, 0xFF3A3A3E, 0xFFFF6961, 0xFF121214];
    // Light is warm paper, not white: easier on the eyes, and the page panel sits lighter than the sidebar around it.
    private static readonly uint[] NeutralLight = [0xFFF6F1E7, 0xFF2B2620, 0xFFF1EBDF, 0xFFEEE7D9, 0xFFE8E0D0, 0xFFE1D8C6, 0xFFD6CBB6, 0xFF6B6255, 0xFF8A8070, 0xFFDDD3C2, 0xFFC62828, 0xFFE9E1D2];

    private static readonly string[] NeutralKeys = ["Bg", "OnBg", "Surf0", "Surf1", "Surf2", "Surf3", "Surf4", "OnSurfVar", "Outline", "OutlineVar", "Error", "Chrome"];
    private static readonly string[] AccentKeys = ["Accent", "OnAccent", "AccentContainer", "OnAccentContainer", "SecContainer"];

    public static bool Dark { get; private set; } = true;
    public static Accent Current { get; private set; } = Accents[0];

    public static Color Argb(uint v) => Color.FromArgb((byte)(v >> 24), (byte)(v >> 16), (byte)(v >> 8), (byte)v);

    /// <summary>Creates the brushes (first call) or recolours them in place.</summary>
    public static void Apply(string accentName, bool dark)
    {
        Current = Accents.FirstOrDefault(a => a.Name.Equals(accentName, StringComparison.OrdinalIgnoreCase)) ?? Accents[0];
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
        // Text boxes underline the focused field in Windows' own accent (yellow on some PCs): use ours.
        Set("TextControlBorderBrushFocused", a[0]);
        Set("AccentTextFillColorPrimaryBrush", a[0]);
        Set("SystemControlHighlightAccentBrush", a[0]);
        Set("PlayerTint", dark ? Current.Tint : a[2]);
        Set("Scrim", dark ? 0xCC000000 : 0x99000000);
        Set("Hover", dark ? 0x14FFFFFFu : 0x14281E0Fu);
        // Glass, as the design draws it: translucent fills that lift off whatever colour sits behind.
        Set("GlassFill", dark ? 0x14FFFFFFu : 0x14281E0Fu);
        Set("GlassHover", dark ? 0x24FFFFFFu : 0x24281E0Fu);
        Set("GlassStrong", dark ? 0x29FFFFFFu : 0x2E281E0Fu);
        // Icons: their own neutrals (a touch of violet so glyphs sit with the lavender accent), the accent for the active one, a hover surface.
        Set("IconPrimary", dark ? 0xFFEAE7EF : 0xFF292630);
        Set("IconSecondary", dark ? 0xFFA5A1AC : 0xFF77737E);
        Set("IconActive", a[0]);
        Set("IconHover", dark ? 0xFF29282D : 0xFFECEAF0);
        Set("NavWash", (a[0] & 0x00FFFFFFu) | (dark ? 0x30000000u : 0x22000000u)); // the open sidebar row
        Set("Clear", 0u);
        Set("ChromeGlass", dark ? 0xDE121214u : 0xE6E9E1D2u); // sidebar and top bar: the window material shows faintly through
        // The one calm action colour: off-white in dark, warm ink in light. Accent is for state, never for buttons.
        Set("Primary", dark ? 0xFFE9ECEE : 0xFF2B2620);
        Set("OnPrimary", dark ? 0xFF111315 : 0xFFF6F1E7);
        Set("PrimaryHover", dark ? 0xFFC9CED3 : 0xFF4A4137);
    }

    public static SolidColorBrush Brush(string key) => (SolidColorBrush)Application.Current.Resources[key];

    private static void Set(string key, uint argb)
    {
        var res = Application.Current.Resources;
        if (res.TryGetValue(key, out var existing) && existing is SolidColorBrush b) b.Color = Argb(argb);
        else res[key] = new SolidColorBrush(Argb(argb));
    }
}
