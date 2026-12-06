using Mero.Core.Playback;
using NAudio.Wave;
using Xunit;

namespace Mero.Core.Tests;

public class EqualizerTests
{
    sealed class Sine(double freq, float amp = 0.1f, int rate = 44100) : ISampleProvider
    {
        private long _n;
        public WaveFormat WaveFormat { get; } = WaveFormat.CreateIeeeFloatWaveFormat(rate, 1);
        public int Read(Span<float> buffer)
        {
            for (var i = 0; i < buffer.Length; i++) buffer[i] = amp * (float)Math.Sin(2 * Math.PI * freq * _n++ / WaveFormat.SampleRate);
            return buffer.Length;
        }
    }

    /// <summary>Gain in dB of the settled signal: the RMS of the last second against the input's.</summary>
    private static double MeasureDb(double freq, float[] gains, float preamp = 0f)
    {
        var eq = new EqualizerSampleProvider(new Sine(freq));
        eq.Configure(gains, preamp);
        var buf = new float[44100 * 2];
        eq.Read(buf);
        var tail = buf.AsSpan(44100);
        var rms = Math.Sqrt(tail.ToArray().Sum(x => (double)x * x) / tail.Length);
        return 20 * Math.Log10(rms / (0.1 / Math.Sqrt(2)));
    }

    private static float[] Only(int band, float gain) { var g = new float[10]; g[band] = gain; return g; }

    [Fact] public void ABandBoostsItsOwnFrequencyByItsGain() => Assert.InRange(MeasureDb(1000, Only(5, 9f)), 8.5, 9.5);

    [Fact] public void ABandCutsItsOwnFrequencyByItsGain() => Assert.InRange(MeasureDb(1000, Only(5, -9f)), -9.5, -8.5);

    [Fact] public void AFarAwayFrequencyIsLeftAlone() => Assert.InRange(MeasureDb(100, Only(9, 12f)), -0.3, 0.3);

    [Fact] public void FlatLeavesTheAudioUntouched() => Assert.InRange(MeasureDb(1000, new float[10]), -0.001, 0.001);

    [Fact] public void PreampScalesEverything() => Assert.InRange(MeasureDb(1000, new float[10], -6f), -6.1, -5.9);

    [Fact] public void AHugeBoostIsClippedNotWrapped()
    {
        var eq = new EqualizerSampleProvider(new Sine(1000, amp: 0.9f));
        eq.Configure(new float[10], preampDb: 12f);
        var buf = new float[1000];
        eq.Read(buf);
        Assert.All(buf, s => Assert.InRange(s, -1f, 1f));
    }

    [Fact] public void GainsBeyondTwelveAreClamped() => Assert.InRange(MeasureDb(1000, Only(5, 40f)), 11.5, 12.5);

    [Fact] public void PresetsAreTheTenBandsOfThePhone()
    {
        Assert.All(EqPresets.Presets.Values, p => Assert.Equal(10, p.Length));
        Assert.Equal(new[] { 9, 8, 6, 3, 0, 0, 0, 1, 2, 2 }, EqPresets.Presets["Bass Boost"]);
        Assert.Equal(10, EqPresets.BandFrequencies.Length);
    }
}
