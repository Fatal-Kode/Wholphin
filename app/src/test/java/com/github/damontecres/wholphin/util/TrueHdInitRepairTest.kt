package com.github.damontecres.wholphin.util

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TrueHdInitRepairTest {
    @Test
    fun reconstructsColdInitWithTwoTrackDefaultsAndEmptyAudioSampleTables() {
        val repaired = TrueHdInitRepair().repair(truncatedInit())
        val root = readBoxes(repaired)
        assertEquals(listOf("ftyp", "moov"), root.keys.toList())
        val movie = readBoxes(root.getValue("moov"), repeatedTrackKeys = true)
        val audio = readBoxes(movie.getValue("trak2"))
        val media = readBoxes(audio.getValue("mdia"))
        val mediaInfo = readBoxes(media.getValue("minf"))
        val table = readBoxes(mediaInfo.getValue("stbl"))
        assertEquals(listOf("stsd", "stts", "stsc", "stsz", "stco"), table.keys.toList())
        assertArrayEquals(ByteArray(12), table.getValue("stsz"))
        val sampleDescription = readBoxes(table.getValue("stsd").copyOfRange(8, table.getValue("stsd").size))
        val mlpa = sampleDescription.getValue("mlpa")
        val dmlp = readBoxes(mlpa.copyOfRange(28, mlpa.size)).getValue("dmlp")
        assertArrayEquals(ByteArray(10), dmlp)

        val defaults = ByteBuffer.wrap(movie.getValue("mvex"))
        for (id in listOf(4, 7)) {
            assertEquals(32, defaults.getInt())
            assertEquals(0x74726578, defaults.getInt())
            assertEquals(0, defaults.getInt())
            assertEquals(id, defaults.getInt())
            assertEquals(1, defaults.getInt())
            repeat(3) { assertEquals(0, defaults.getInt()) }
        }
        assertEquals(0, defaults.remaining())
        assertSame(repaired, TrueHdInitRepair().repair(repaired))
    }

    @Test
    fun preservesMediaFollowingConsecutiveBrokenHeaders() {
        val broken = truncatedInit()
        val repaired = TrueHdInitRepair().repair(broken)
        val fragment = box("styp") + box("moof") + box("mdat", byteArrayOf(1, 2, 3))
        val response = TrueHdInitRepair().repair(broken + broken + fragment)
        assertArrayEquals(repaired + repaired + fragment, response)
        assertSame(fragment, TrueHdInitRepair().repair(fragment))
    }

    private fun truncatedInit(): ByteArray {
        val video = track(4, 90_000, box("hvc1"), openEnded = false)
        val audioHeader = ByteBuffer.allocate(28).putInt(24, 48_000).array()
        val audio = track(7, 48_000, box("mlpa", audioHeader + box("dmlp", openEnded = true), true), true)
        return box("ftyp") + box("moov", box("mvhd", ByteArray(100)) + video + audio, true)
    }

    private fun track(id: Int, timescale: Int, entry: ByteArray, openEnded: Boolean): ByteArray {
        val tkhd = box("tkhd", ByteBuffer.allocate(16).putInt(12, id).array())
        val mdhd = box("mdhd", ByteBuffer.allocate(16).putInt(12, timescale).array())
        val stsd = box("stsd", ByteBuffer.allocate(8).putInt(4, 1).array() + entry, openEnded)
        val minf = box("minf", box("stbl", stsd, openEnded), openEnded)
        return box("trak", tkhd + box("mdia", mdhd + minf, openEnded), openEnded)
    }

    private fun box(type: String, payload: ByteArray = byteArrayOf(), openEnded: Boolean = false) =
        ByteBuffer.allocate(8 + payload.size)
            .putInt(if (openEnded) 0 else 8 + payload.size)
            .put(type.toByteArray(Charsets.US_ASCII))
            .put(payload)
            .array()

    private fun readBoxes(bytes: ByteArray, repeatedTrackKeys: Boolean = false): Map<String, ByteArray> {
        val boxes = linkedMapOf<String, ByteArray>()
        val input = ByteBuffer.wrap(bytes)
        var trackNumber = 0
        while (input.hasRemaining()) {
            check(input.remaining() >= 8)
            val size = input.getInt()
            val type = ByteArray(4).also { input.get(it) }.toString(Charsets.US_ASCII)
            check(size >= 8 && size - 8 <= input.remaining()) { "Invalid $type size $size" }
            val key = if (type == "trak" && repeatedTrackKeys) "trak${++trackNumber}" else type
            check(boxes.put(key, ByteArray(size - 8).also { input.get(it) }) == null)
        }
        return boxes
    }
}
