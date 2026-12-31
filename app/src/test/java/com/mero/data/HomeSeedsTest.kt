package com.mero.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSeedsTest {
    private val all = listOf("bollywood hits", "tamil hits", "top hits", "jazz")

    @Test fun `no language picked changes nothing`() = assertEquals(all, HomeRepository.seedsIn(emptySet(), all))

    @Test fun `a language brings all its shelves, keeps music without words, and drops the other languages`() =
        assertEquals(listOf("odia hits", "sambalpuri songs", "jazz"), HomeRepository.seedsIn(setOf("Odia"), all))
}
