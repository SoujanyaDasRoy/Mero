package com.mero.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same cases as the Windows app's EqDesignTests. */
class EqDesignTest {
    private fun bands(vararg g: Int) = defaultBands().mapIndexed { i, b -> b.copy(gainDb = g[i].toFloat()) }

    @Test fun flatNeedsNoPreamp() = assertEquals(0.0, EqDesign.autoPreampDb(defaultBands()), 0.05)

    @Test fun boostsAreTurnedDownAndCutsUp() {
        assertTrue(EqDesign.autoPreampDb(bands(9, 8, 6, 3, 0, 0, 0, 1, 2, 2)) < -1)
        assertTrue(EqDesign.autoPreampDb(bands(-8, -7, -5, -2, 0, 0, 0, 0, 0, 0)) > 0.5)
    }

    @Test fun thePeakStaysUnderSixDb() {
        val b = bands(12, 12, 0, 0, 0, 0, 0, 0, 0, 0)
        val pre = EqDesign.autoPreampDb(b)
        val peak = EqDesign.grid.maxOf { EqDesign.responseDb(EqDesign.filtersOf(b), it) }
        assertTrue("peak $peak + $pre", peak + pre <= 6.05)
    }

    private val autoEq = """
        Preamp: -6.3 dB
        Filter 1: ON LSC Fc 105 Hz Gain 6.0 dB Q 0.70
        Filter 2: ON PK Fc 1000 Hz Gain -3.0 dB Q 1.41
        Filter 3: ON HSC Fc 10000 Hz Gain -2.5 dB Q 0.70
    """.trimIndent()

    @Test fun autoEqIsReadAndFitted() {
        val p = EqDesign.parse(autoEq)!!
        assertEquals(-6.3, p.preampDb!!, 0.001)
        assertEquals(listOf(FilterKind.LowShelf, FilterKind.Peak, FilterKind.HighShelf), p.filters.map { it.kind })
        val fitted = EqDesign.toBands(p, defaultBands())
        val ours = EqDesign.filtersOf(fitted)
        for (b in fitted) assertEquals(EqDesign.targetDb(p, b.frequencyHz.toDouble()), EqDesign.responseDb(ours, b.frequencyHz.toDouble()), 1.0)
    }

    @Test fun plainPeakingFiltersCarryOverExactly() {
        val p = EqDesign.parse("Filter 1: ON PK Fc 340 Hz Gain -4.0 dB Q 3.0\nFilter 2: ON PK Fc 6500 Hz Gain 2.5 dB Q 0.9")!!
        val b = EqDesign.toBands(p, defaultBands())
        assertEquals(10, b.size)
        val boxy = b.single { it.frequencyHz == 340f }
        assertEquals(-4f, boxy.gainDb, 0.001f)
        assertEquals(3f, boxy.q, 0.001f)
    }

    @Test fun graphicEqIsInterpolated() {
        val p = EqDesign.parse("GraphicEQ: 20 4.0; 1000 0.0; 20000 -4.0")!!
        assertEquals(0.0, EqDesign.targetDb(p, 1000.0), 0.001)
        assertTrue(EqDesign.targetDb(p, 141.0) in 1.5..2.5)
    }

    @Test fun notAProfileIsNull() = assertNull(EqDesign.parse("hello world"))
}
