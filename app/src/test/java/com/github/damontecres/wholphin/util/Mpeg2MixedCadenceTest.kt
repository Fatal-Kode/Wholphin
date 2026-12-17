package com.github.damontecres.wholphin.util

import org.junit.Assert.assertEquals
import org.junit.Test

class Mpeg2MixedCadenceTest {
    @Test
    fun detectsAlternatingRepeatFlagsAndSustainedInterlacedPictures() {
        val soft = pictures(20, progressive = true, repeat = { it % 2 == 0 })
        val interlaced = pictures(30, progressive = false)
        assertEquals(1, Mpeg2MixedCadence.scan(soft))
        assertEquals(2, Mpeg2MixedCadence.scan(interlaced))
        assertEquals(3, Mpeg2MixedCadence.scan(soft + byteArrayOf(0, 0, 1, 0xb8.toByte(), 0) + interlaced))
    }

    @Test
    fun rejectsProgressiveAndInsufficientEvidence() {
        assertEquals(0, Mpeg2MixedCadence.scan(pictures(40, progressive = true)))
        assertEquals(0, Mpeg2MixedCadence.scan(pictures(19, progressive = true, repeat = { it % 2 == 0 })))
        assertEquals(0, Mpeg2MixedCadence.scan(pictures(29, progressive = false)))
        assertEquals(0, Mpeg2MixedCadence.scan(byteArrayOf(0, 0, 1, 0xb5.toByte())))
    }

    private fun pictures(count: Int, progressive: Boolean, repeat: (Int) -> Boolean = { false }): ByteArray =
        (0 until count).flatMap { index ->
            listOf(
                0, 0, 1, 0, index shr 2, (index and 3) shl 6,
                0, 0, 1, 0xb5, 0x80, 0, 3,
                if (repeat(index)) 2 else 0, if (progressive) 0x80 else 0,
            ).map(Int::toByte)
        }.toByteArray() + byteArrayOf(0)
}
