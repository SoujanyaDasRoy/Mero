package com.mero.ui.friends

/**
 * A QR code for a friend link. Those are always the same short length, so this knows one kind only: version 3 (29 squares
 * a side), medium error correction, up to 42 characters.
 */
internal object Qr {
    const val SIZE = 29
    private const val DATA = 44
    private const val EC = 26

    /** Rows of squares, true for dark. */
    fun of(text: String): Array<BooleanArray> {
        val dark = Array(SIZE) { BooleanArray(SIZE) }
        val fixed = Array(SIZE) { BooleanArray(SIZE) }
        fun set(r: Int, c: Int, on: Boolean) {
            if (r in 0 until SIZE && c in 0 until SIZE) { dark[r][c] = on; fixed[r][c] = true }
        }
        // timing lines, then the three corner squares with their quiet edge, and the small one
        for (i in 0 until SIZE) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
        for ((r0, c0) in listOf(3 to 3, 3 to SIZE - 4, SIZE - 4 to 3)) for (r in -4..4) for (c in -4..4) {
            val ring = maxOf(kotlin.math.abs(r), kotlin.math.abs(c))
            set(r0 + r, c0 + c, ring != 2 && ring != 4)
        }
        for (r in -2..2) for (c in -2..2) set(22 + r, 22 + c, maxOf(kotlin.math.abs(r), kotlin.math.abs(c)) != 1)
        // which correction and mask this is: medium (0), mask 0
        val format = 0x5412
        for (i in 0..14) {
            val on = format shr i and 1 == 1
            when { i < 6 -> set(i, 8, on); i < 8 -> set(i + 1, 8, on); i == 8 -> set(8, 7, on); else -> set(8, 14 - i, on) }
            if (i < 8) set(8, SIZE - 1 - i, on) else set(SIZE - 15 + i, 8, on)
        }
        set(SIZE - 8, 8, true)

        val bytes = withCorrection(text)
        var bit = 0
        var up = true
        var right = SIZE - 1
        while (right > 0) {
            if (right == 6) right-- // the timing line's column
            for (step in 0 until SIZE) {
                val r = if (up) SIZE - 1 - step else step
                for (c in right downTo right - 1) if (!fixed[r][c]) {
                    val on = bit < bytes.size * 8 && bytes[bit / 8] shr (7 - bit % 8) and 1 == 1
                    bit++
                    dark[r][c] = on != ((r + c) % 2 == 0)
                }
            }
            up = !up
            right -= 2
        }
        return dark
    }

    private fun withCorrection(text: String): IntArray {
        val letters = text.toByteArray()
        require(letters.size <= DATA - 2) { "too long for this code" }
        // "bytes" (4), the length, the letters, an end mark (0000), then filler
        val data = IntArray(DATA)
        data[0] = 0x40 or (letters.size shr 4)
        data[1] = letters.size shl 4 and 0xF0
        letters.forEachIndexed { i, b ->
            val v = b.toInt() and 0xFF
            data[i + 1] = data[i + 1] or (v shr 4)
            data[i + 2] = v shl 4 and 0xF0
        }
        for ((n, i) in (letters.size + 2 until DATA).withIndex()) data[i] = if (n % 2 == 0) 0xEC else 0x11
        // Reed-Solomon: what is left after dividing by (x - 1)(x - a)...(x - a^25)
        var divisor = intArrayOf(1)
        var root = 1
        repeat(EC) {
            val next = IntArray(divisor.size + 1)
            divisor.forEachIndexed { i, v -> next[i] = next[i] xor v; next[i + 1] = next[i + 1] xor times(v, root) }
            divisor = next
            root = times(root, 2)
        }
        val rest = data.copyOf(DATA + EC)
        for (i in 0 until DATA) {
            val by = rest[i]
            divisor.forEachIndexed { j, v -> rest[i + j] = rest[i + j] xor times(v, by) }
        }
        return data + rest.copyOfRange(DATA, DATA + EC)
    }

    private fun times(a: Int, b: Int): Int {
        var x = a
        var y = b
        var out = 0
        while (y > 0) {
            if (y and 1 == 1) out = out xor x
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
            y = y shr 1
        }
        return out
    }
}
