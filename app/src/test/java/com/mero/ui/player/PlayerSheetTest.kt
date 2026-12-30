package com.mero.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSheetTest {
    private fun goes(moved: Float, speed: Float) = leavesRest(moved, speed, far = 100f, flick = 600f)

    @Test fun `pulled far enough it goes, a small pull springs back`() {
        assertTrue(goes(moved = 101f, speed = 0f))
        assertFalse(goes(moved = 99f, speed = 0f))
    }

    @Test fun `a flick goes however short it is`() = assertTrue(goes(moved = 10f, speed = 700f))

    @Test fun `flicked back it stays, however far it was pulled`() = assertFalse(goes(moved = 900f, speed = -700f))

    @Test fun `a slow drift back does not undo a long pull`() = assertTrue(goes(moved = 900f, speed = -100f))
}
