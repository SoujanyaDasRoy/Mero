package com.mero.ui.friends

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QrTest {
    @Test fun aFriendLinkFits() {
        val q = Qr.of("https://meroapp.pages.dev/f/Ab3dE6gH")
        assertEquals(29, q.size)
        // the three corner squares, and the one module that is always dark
        for ((r, c) in listOf(0 to 0, 0 to 22, 22 to 0)) assertTrue(q[r][c] && q[r + 3][c + 3] && !q[r + 1][c + 1])
        assertTrue(q[21][8])
        // A picture of it for a real reader to check, when asked for (QR_OUT=file.pbm).
        System.getenv("QR_OUT")?.let { out -> File(out).writeText("P1\n29 29\n" + q.joinToString("\n") { row -> row.joinToString(" ") { if (it) "1" else "0" } }) }
    }
}
