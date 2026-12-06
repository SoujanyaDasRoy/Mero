using NAudio.Wave;

namespace Mero.Core.Playback;

/// <summary>The phone's ten octave bands and its presets (EqPresets.kt), so a curve means the same on both.</summary>
public static class EqPresets
{
    public static readonly string[] BandLabels = ["31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"];
    public static readonly float[] BandFrequencies = [31f, 62f, 125f, 250f, 500f, 1_000f, 2_000f, 4_000f, 8_000f, 16_000f];
    public const float DefaultQ = 1.414f;
    public const float MaxGainDb = 12f;

    public static readonly IReadOnlyDictionary<string, int[]> Presets = new Dictionary<string, int[]>
    {
        ["Flat"] = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
        ["Extended"] = [4, 2, 0, 0, 0, 0, 0, 1, 2, 4],
        ["Bass Boost"] = [9, 8, 6, 3, 0, 0, 0, 1, 2, 2],
        ["Less Bass"] = [-8, -7, -5, -2, 0, 0, 0, 0, 0, 0],
        ["Vocal"] = [-3, -2, 0, 2, 5, 6, 4, 2, 0, -1],
        ["Rock"] = [5, 4, 2, -1, -2, 0, 3, 5, 5, 4],
        ["Electronic"] = [7, 6, 2, 0, -2, 1, 2, 4, 6, 6],
        ["Acoustic"] = [2, 3, 3, 2, 1, 2, 3, 4, 3, 2],
        ["Podcast"] = [-4, -3, -1, 2, 5, 6, 4, 1, -2, -3],
        ["Dance"] = [6, 5, 2, 1, -1, 1, 3, 5, 5, 4],
        ["Night"] = [-2, -1, 0, 2, 3, 3, 2, 0, -2, -3],
    };
}

/// <summary>One second-order section, normalised so a0 is 1 (Audio EQ Cookbook, Robert Bristow-Johnson).</summary>
public readonly record struct BiquadCoefficients(double B0, double B1, double B2, double A1, double A2)
{
    public static readonly BiquadCoefficients Passthrough = new(1, 0, 0, 0, 0);

    /// <summary>Peaking EQ: a graphic-equalizer band is exactly this filter. Q ≈ 1.41 gives the one-octave width ten octave bands want.</summary>
    public static BiquadCoefficients Peaking(float freq, float gainDb, float q, int sampleRate)
    {
        if (gainDb == 0f) return Passthrough;
        var a = Math.Pow(10, gainDb / 40.0);
        var w0 = 2 * Math.PI * freq / sampleRate;
        var cos = Math.Cos(w0);
        var alpha = Math.Sin(w0) / (2 * q);
        var a0 = 1 + alpha / a;
        return new((1 + alpha * a) / a0, -2 * cos / a0, (1 - alpha * a) / a0, -2 * cos / a0, (1 - alpha / a) / a0);
    }
}

/// <summary>A running filter, one per channel per band. Direct Form I: the form whose behaviour is easiest to trust when coefficients change mid-stream.</summary>
internal sealed class Biquad
{
    private BiquadCoefficients _c = BiquadCoefficients.Passthrough;
    private double _x1, _x2, _y1, _y2;

    public void Set(BiquadCoefficients c) => _c = c;

    public float Process(float input)
    {
        var y = _c.B0 * input + _c.B1 * _x1 + _c.B2 * _x2 - _c.A1 * _y1 - _c.A2 * _y2;
        _x2 = _x1; _x1 = input; _y2 = _y1; _y1 = y;
        return (float)y;
    }
}

/// <summary>Ten bands and a preamp over a sample stream. Gains can change while it plays.</summary>
public sealed class EqualizerSampleProvider : ISampleProvider
{
    private readonly ISampleProvider _source;
    private readonly Biquad[][] _filters; // [channel][band]
    private readonly float[] _gains = new float[10];
    private volatile float _preampLinear = 1f;
    private volatile bool _enabled;

    public EqualizerSampleProvider(ISampleProvider source)
    {
        _source = source;
        var channels = source.WaveFormat.Channels;
        _filters = [.. Enumerable.Range(0, channels).Select(_ => Enumerable.Range(0, 10).Select(_ => new Biquad()).ToArray())];
    }

    public WaveFormat WaveFormat => _source.WaveFormat;

    /// <summary>Set the ten gains (dB, clamped to ±12) and a preamp (dB). Flat gains and 0 dB leave the audio untouched.</summary>
    public void Configure(IReadOnlyList<float> gainsDb, float preampDb = 0f)
    {
        for (var b = 0; b < 10; b++)
        {
            _gains[b] = b < gainsDb.Count ? Math.Clamp(gainsDb[b], -EqPresets.MaxGainDb, EqPresets.MaxGainDb) : 0f;
            var c = BiquadCoefficients.Peaking(EqPresets.BandFrequencies[b], _gains[b], EqPresets.DefaultQ, WaveFormat.SampleRate);
            foreach (var channel in _filters) channel[b].Set(c);
        }
        _preampLinear = (float)Math.Pow(10, preampDb / 20.0);
        _enabled = _gains.Any(g => g != 0f) || preampDb != 0f;
    }

    public int Read(Span<float> buffer)
    {
        var n = _source.Read(buffer);
        if (!_enabled) return n;
        var channels = WaveFormat.Channels;
        var preamp = _preampLinear;
        for (var i = 0; i < n; i++)
        {
            var f = _filters[i % channels];
            var s = buffer[i] * preamp;
            foreach (var band in f) s = band.Process(s);
            buffer[i] = Math.Clamp(s, -1f, 1f); // a boost must not wrap into a crackle
        }
        return n;
    }
}
