package com.mero.data

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AskAgainTest {
    private var asked = 0

    @Test fun `an answer that comes in time is asked for once`() = runTest {
        assertEquals("a", askAgain(2_000) { asked++; delay(1_900); "a" })
        assertEquals(1, asked)
    }

    @Test fun `a silent connection is not waited out`() = runTest {
        val answer = askAgain(2_000) { if (++asked == 1) CompletableDeferred<String>().await() else "b" }
        assertEquals("b", answer)
        assertEquals(2_000, currentTime)
    }

    @Test fun `the first one still counts when it is the first to answer`() = runTest {
        assertEquals(1, askAgain(2_000) { val n = ++asked; delay(if (n == 1) 2_500 else 5_000); n })
        assertEquals(2_500, currentTime)
    }

    @Test fun `a refusal is passed on at once, unless another is still out`() = runTest {
        assertTrue(runCatching { askAgain<Unit>(2_000) { asked++; throw IOException("no") } }.exceptionOrNull() is IOException)
        assertEquals(1, asked)
        assertEquals(0, currentTime)
        asked = 0
        val answer = askAgain(2_000) { if (++asked == 1) { delay(2_100); throw IOException("timed out") } else { delay(1_000); "c" } }
        assertEquals("c", answer)
    }

    @Test fun `innertube can still be given connections of its own`() = assertTrue(separateConnections())

    @Test fun `it is asked no more often than allowed`() = runTest {
        val e = runCatching { askAgain<Unit>(1_000, most = 3) { asked++; delay(9_000); throw IOException("timed out") } }.exceptionOrNull()
        assertTrue(e is IOException)
        assertEquals(3, asked)
    }
}
