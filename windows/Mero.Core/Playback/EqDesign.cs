using System.Globalization;
using System.Text.RegularExpressions;

namespace Mero.Core.Playback;

public enum FilterKind { Peak, LowShelf, HighShelf }

/// <summary>One filter of an imported profile (AutoEq, Equalizer APO).</summary>
public sealed record EqFilter(FilterKind Kind, double Freq, double GainDb, double Q);

/// <summary>An imported profile: its own preamp if it gave one, and either filters or a graphic curve (frequency, dB).</summary>
public sealed record EqProfile(double? PreampDb, IReadOnlyList<EqFilter> Filters, IReadOnlyList<(double Freq, double Db)> Graphic);

/// <summary>
/// The arithmetic behind "every preset plays at the same loudness" and "import a headphone profile": the real response
/// of a set of filters, a loudness-weighted level match for the preamp, parsing AutoEq / Equalizer APO text, and fitting
/// any curve onto Mero's ten bands. Same maths on the phone (EqDesign.kt).
/// </summary>
public static partial class EqDesign
{
    public const int SampleRate = 48_000;

    /// <summary>Third-octave points from 20 Hz to 20 kHz: where curves are compared.</summary>
    public static readonly double[] Grid = Enumerable.Range(0, 31).Select(i => 20.0 * Math.Pow(2, i / 3.0)).ToArray();

    private static BiquadCoefficients Coefficients(EqFilter f)
    {
        if (f.Kind == FilterKind.Peak) return BiquadCoefficients.Peaking((float)f.Freq, (float)f.GainDb, (float)f.Q, SampleRate);
        // Audio EQ Cookbook shelves, Q-style slope.
        var a = Math.Pow(10, f.GainDb / 40.0);
        var w0 = 2 * Math.PI * f.Freq / SampleRate;
        var cos = Math.Cos(w0);
        var alpha = Math.Sin(w0) / (2 * f.Q);
        var s = 2 * Math.Sqrt(a) * alpha;
        double b0, b1, b2, a0, a1, a2;
        if (f.Kind == FilterKind.LowShelf)
        {
            b0 = a * ((a + 1) - (a - 1) * cos + s); b1 = 2 * a * ((a - 1) - (a + 1) * cos); b2 = a * ((a + 1) - (a - 1) * cos - s);
            a0 = (a + 1) + (a - 1) * cos + s; a1 = -2 * ((a - 1) + (a + 1) * cos); a2 = (a + 1) + (a - 1) * cos - s;
        }
        else
        {
            b0 = a * ((a + 1) + (a - 1) * cos + s); b1 = -2 * a * ((a - 1) + (a + 1) * cos); b2 = a * ((a + 1) + (a - 1) * cos - s);
            a0 = (a + 1) - (a - 1) * cos + s; a1 = 2 * ((a - 1) - (a + 1) * cos); a2 = (a + 1) - (a - 1) * cos - s;
        }
        return new(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0);
    }

    /// <summary>|H| in dB of one biquad at <paramref name="freq"/>.</summary>
    public static double MagnitudeDb(BiquadCoefficients c, double freq)
    {
        var w = 2 * Math.PI * freq / SampleRate;
        var (cos1, sin1, cos2, sin2) = (Math.Cos(w), Math.Sin(w), Math.Cos(2 * w), Math.Sin(2 * w));
        var nr = c.B0 + c.B1 * cos1 + c.B2 * cos2; var ni = -(c.B1 * sin1 + c.B2 * sin2);
        var dr = 1 + c.A1 * cos1 + c.A2 * cos2; var di = -(c.A1 * sin1 + c.A2 * sin2);
        return 10 * Math.Log10((nr * nr + ni * ni) / (dr * dr + di * di));
    }

    public static double ResponseDb(IEnumerable<EqFilter> filters, double freq) => filters.Sum(f => MagnitudeDb(Coefficients(f), freq));

    /// <summary>Mero's ten bands at these gains, as filters.</summary>
    public static List<EqFilter> Bands(IReadOnlyList<float> gainsDb) =>
        gainsDb.Select((g, i) => new EqFilter(FilterKind.Peak, EqPresets.BandFrequencies[i], g, EqPresets.DefaultQ)).ToList();

    /// <summary>How much the ear notices each part of the range: full from 100 Hz to 6 kHz, less at the extremes.</summary>
    private static double Weight(double f) => f < 100 ? 0.4 + 0.6 * Math.Log(f / 20) / Math.Log(5) : f > 6_000 ? Math.Max(0.4, 1 - 0.6 * Math.Log(f / 6_000) / Math.Log(20_000 / 6_000.0)) : 1;

    /// <summary>
    /// The preamp that makes these gains about as loud as flat: minus their loudness-weighted average, so a bass boost is
    /// turned down and a cut is turned up. Never lifts more than +6 dB, and keeps the loudest point at or under +6 dB.
    /// </summary>
    public static double AutoPreampDb(IReadOnlyList<float> gainsDb)
    {
        var filters = Bands(gainsDb);
        var resp = Grid.Select(f => ResponseDb(filters, f)).ToArray();
        var mean = Grid.Select((f, i) => Weight(f) * resp[i]).Sum() / Grid.Sum(Weight);
        var preamp = -mean;
        preamp = Math.Min(preamp, 6 - resp.Max());
        return Math.Round(Math.Clamp(preamp, -12, 6), 1);
    }

    [GeneratedRegex(@"Filter\s*\d*\s*:\s*ON\s+(PK|PEQ|LSC|LS|LSQ|HSC|HS|HSQ)\s+Fc\s+([\d.]+)\s*Hz\s+Gain\s+(-?[\d.]+)\s*dB(?:\s+Q\s+([\d.]+))?", RegexOptions.IgnoreCase)]
    private static partial Regex FilterLine();
    [GeneratedRegex(@"Preamp\s*:\s*(-?[\d.]+)\s*dB", RegexOptions.IgnoreCase)]
    private static partial Regex PreampLine();

    /// <summary>Reads AutoEq's ParametricEQ / FixedBandEQ / GraphicEQ text or an Equalizer APO config. Null when nothing in it is an EQ.</summary>
    public static EqProfile? Parse(string text)
    {
        static double D(string s) => double.Parse(s, CultureInfo.InvariantCulture);
        double? preamp = PreampLine().Match(text) is { Success: true } p ? D(p.Groups[1].Value) : null;
        var filters = FilterLine().Matches(text).Select(m =>
        {
            var kind = m.Groups[1].Value.ToUpperInvariant() switch { "LSC" or "LS" or "LSQ" => FilterKind.LowShelf, "HSC" or "HS" or "HSQ" => FilterKind.HighShelf, _ => FilterKind.Peak };
            var q = m.Groups[4].Success ? D(m.Groups[4].Value) : kind == FilterKind.Peak ? EqPresets.DefaultQ : 0.707;
            return new EqFilter(kind, D(m.Groups[2].Value), D(m.Groups[3].Value), q);
        }).Where(f => f.Freq is > 10 and < 24_000 && f.Q > 0).ToList();
        var graphic = new List<(double, double)>();
        var g = text.IndexOf("GraphicEQ:", StringComparison.OrdinalIgnoreCase);
        if (g >= 0)
            foreach (var pair in text[(g + 10)..].Split('\n')[0].Split(';'))
            {
                var parts = pair.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries);
                if (parts.Length == 2 && double.TryParse(parts[0], CultureInfo.InvariantCulture, out var f) && double.TryParse(parts[1], CultureInfo.InvariantCulture, out var db)) graphic.Add((f, db));
            }
        return filters.Count == 0 && graphic.Count == 0 ? null : new EqProfile(preamp, filters, graphic.OrderBy(x => x.Item1).ToList());
    }

    /// <summary>The profile's own response at <paramref name="freq"/> (interpolated on a log axis for a graphic curve).</summary>
    public static double TargetDb(EqProfile p, double freq)
    {
        if (p.Filters.Count > 0) return ResponseDb(p.Filters, freq);
        var pts = p.Graphic;
        if (freq <= pts[0].Freq) return pts[0].Db;
        if (freq >= pts[^1].Freq) return pts[^1].Db;
        for (var i = 1; i < pts.Count; i++)
            if (pts[i].Freq >= freq)
            {
                var t = Math.Log(freq / pts[i - 1].Freq) / Math.Log(pts[i].Freq / pts[i - 1].Freq);
                return pts[i - 1].Db + t * (pts[i].Db - pts[i - 1].Db);
            }
        return 0;
    }

    /// <summary>
    /// Mero's ten gains whose combined response best follows the profile at the band centres (neighbouring bands overlap,
    /// so a few rounds of correction instead of copying the numbers). Clamped to ±12 dB.
    /// </summary>
    public static float[] Fit(EqProfile p)
    {
        var target = EqPresets.BandFrequencies.Select(f => TargetDb(p, f)).ToArray();
        var gains = target.Select(t => (float)Math.Clamp(t, -12, 12)).ToArray();
        for (var round = 0; round < 30; round++)
        {
            var filters = Bands(gains);
            for (var i = 0; i < gains.Length; i++)
            {
                var error = target[i] - ResponseDb(filters, EqPresets.BandFrequencies[i]);
                gains[i] = (float)Math.Clamp(gains[i] + 0.5 * error, -12, 12);
            }
        }
        return gains.Select(g => (float)Math.Round(g, 1)).ToArray();
    }
}
