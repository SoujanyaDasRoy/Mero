using Mero.Core.Playback;
using Xunit;

namespace Mero.Core.Tests;

public class EqDesignTests
{
    private static float[] G(params int[] g) => g.Select(x => (float)x).ToArray();

    [Fact] public void AFilterHasItsGainAtItsCentreAndNoneFarAway()
    {
        var f = new EqFilter(FilterKind.Peak, 1000, 6, 1.414);
        Assert.Equal(6, EqDesign.ResponseDb([f], 1000), 1);
        Assert.Equal(0, EqDesign.ResponseDb([f], 20), 1);
    }

    [Fact] public void ShelvesLiftTheirSide()
    {
        var low = new EqFilter(FilterKind.LowShelf, 100, 6, 0.707);
        Assert.InRange(EqDesign.ResponseDb([low], 25), 5.5, 6.1);
        Assert.InRange(EqDesign.ResponseDb([low], 5000), -0.2, 0.2);
    }

    [Fact] public void FlatNeedsNoPreamp() => Assert.Equal(0, EqDesign.AutoPreampDb(G(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)));

    [Fact] public void BoostsAreTurnedDownAndCutsUpSoPresetsMatchInLoudness()
    {
        var boost = EqDesign.AutoPreampDb(EqPresets.Presets["Bass Boost"].Select(x => (float)x).ToList());
        var cut = EqDesign.AutoPreampDb(EqPresets.Presets["Less Bass"].Select(x => (float)x).ToList());
        Assert.True(boost < -1, $"bass boost preamp {boost}");
        Assert.True(cut > 0.5, $"less bass preamp {cut}");
        // Every shipped preset lands within a few dB of flat after its preamp.
        foreach (var (name, gains) in EqPresets.Presets)
        {
            var p = EqDesign.AutoPreampDb(gains.Select(x => (float)x).ToList());
            Assert.InRange(p, -12, 6);
        }
    }

    [Fact] public void ThePeakStaysUnderSixDb()
    {
        var gains = G(12, 12, 0, 0, 0, 0, 0, 0, 0, 0);
        var pre = EqDesign.AutoPreampDb(gains);
        var peak = EqDesign.Grid.Max(f => EqDesign.ResponseDb(EqDesign.Bands(gains), f));
        Assert.True(peak + pre <= 6.05, $"peak {peak} + {pre}");
    }

    private const string AutoEq = """
        Preamp: -6.3 dB
        Filter 1: ON LSC Fc 105 Hz Gain 6.0 dB Q 0.70
        Filter 2: ON PK Fc 1000 Hz Gain -3.0 dB Q 1.41
        Filter 3: ON HSC Fc 10000 Hz Gain -2.5 dB Q 0.70
        """;

    [Fact] public void AutoEqParametricIsRead()
    {
        var p = EqDesign.Parse(AutoEq)!;
        Assert.Equal(-6.3, p.PreampDb);
        Assert.Equal([FilterKind.LowShelf, FilterKind.Peak, FilterKind.HighShelf], p.Filters.Select(f => f.Kind));
        Assert.Equal(1000, p.Filters[1].Freq);
    }

    [Fact] public void GraphicEqIsReadAndInterpolated()
    {
        var p = EqDesign.Parse("GraphicEQ: 20 4.0; 1000 0.0; 20000 -4.0")!;
        Assert.Equal(3, p.Graphic.Count);
        Assert.Equal(0, EqDesign.TargetDb(p, 1000), 3);
        Assert.InRange(EqDesign.TargetDb(p, 141), 1.5, 2.5); // halfway between 20 and 1000 on a log axis
    }

    [Fact] public void NotAProfileIsNull() => Assert.Null(EqDesign.Parse("hello world"));

    [Fact] public void FittingFollowsTheProfileAtTheBandCentres()
    {
        var p = EqDesign.Parse(AutoEq)!;
        var gains = EqDesign.Fit(p);
        var ours = EqDesign.Bands(gains);
        foreach (var f in EqPresets.BandFrequencies)
            Assert.InRange(EqDesign.ResponseDb(ours, f) - EqDesign.TargetDb(p, f), -1.0, 1.0);
    }

    [Fact] public void FittingOneOfOurOwnBandsGivesThatBandBack()
    {
        var p = new EqProfile(null, [new EqFilter(FilterKind.Peak, 1000, 5, EqPresets.DefaultQ)], []);
        var gains = EqDesign.Fit(p);
        Assert.Equal(5, gains[5], 0.5);
        Assert.InRange(gains[0], -0.5, 0.5);
    }
}
