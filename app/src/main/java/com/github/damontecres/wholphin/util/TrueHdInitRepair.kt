package com.github.damontecres.wholphin.util

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import timber.log.Timber

/**
 * Repairs the incomplete TrueHD init segment that FFmpeg can write when an HLS
 * transcode restarts between major sync frames. The template is scoped to one
 * playback source. Media fragments and their audio payloads are left intact.
 */
internal class TrueHdInitRepair {
    private var template: Header? = null

    @Synchronized
    fun repair(bytes: ByteArray): ByteArray {
        var start = 0
        var copiedThrough = 0
        val output = ByteArrayOutputStream()
        // A restarted response can prefix multiple init headers before its first fragment.
        while (start < bytes.size) {
            val end = findInitEnd(bytes, start) ?: break
            val header = parse(bytes.copyOfRange(start, end)) ?: break
            if (header.complete) {
                template = header
            } else {
                val repaired = repairHeader(header) ?: break
                output.write(bytes, copiedThrough, start - copiedThrough)
                output.write(repaired)
                copiedThrough = end
            }
            start = end
        }
        if (copiedThrough == 0) return bytes
        output.write(bytes, copiedThrough, bytes.size - copiedThrough)
        return output.toByteArray()
    }

    private fun repairHeader(header: Header): ByteArray? {
        val good = template
        if (good == null) return repairWithoutTemplate(header)
        if (!good.videoDescription.contentEquals(header.videoDescription) ||
            !good.trackKeys.contentEquals(header.trackKeys) ||
            !good.audioDescription.contentEquals(header.audioDescription)
        ) {
            Timber.w("Incomplete TrueHD init header does not match the cached track configuration")
            return null
        }

        // Keep the restarted stream's edit lists and track headers. Only replace
        // the unfinished audio description and append the missing fragment defaults.
        val prefixEnd = header.audioBoxes.last().start
        val goodTailStart = good.audioBoxes.last().start
        val repaired = header.bytes.copyOfRange(0, prefixEnd) + good.bytes.copyOfRange(goodTailStart, good.bytes.size)
        val output = ByteBuffer.wrap(repaired)
        for ((brokenBox, goodBox) in header.audioBoxes.zip(good.audioBoxes)) {
            val end = prefixEnd + goodBox.end - goodTailStart
            output.putInt(brokenBox.start, end - brokenBox.start)
        }
        return repaired
    }

    private fun repairWithoutTemplate(header: Header): ByteArray {
        // Media3 1.11.1 uses the presence of dmlp to read the 32-bit sample
        // rate from mlpa. It does not read the dmlp payload.
        val dmlpStart = header.bytes.size - 8
        val dmlpSize = 18
        val audioEnd = dmlpStart + dmlpSize
        val videoTrackId = header.trackKeys[0]
        val audioTrackId = header.trackKeys[2]
        val trexSize = 32
        val mvexSize = 8 + 2 * trexSize
        val output = ByteBuffer.allocate(audioEnd + mvexSize)
        output.put(header.bytes, 0, header.bytes.size)
        output.putInt(dmlpStart, dmlpSize)
        output.position(audioEnd)
        output.putInt(mvexSize)
        output.putInt(0x6D766578) // mvex
        for (trackId in intArrayOf(videoTrackId, audioTrackId)) {
            output.putInt(trexSize)
            output.putInt(0x74726578) // trex
            output.putInt(0) // version and flags
            output.putInt(trackId)
            output.putInt(1) // default sample description index
            // FFmpeg's fragment headers and runs carry these sample fields.
            repeat(3) { output.putInt(0) }
        }
        for (box in header.audioBoxes) {
            val end = if (box.type == "moov") output.capacity() else audioEnd
            output.putInt(box.start, end - box.start)
        }
        Timber.i("Rebuilt missing TrueHD fragment defaults for tracks $videoTrackId and $audioTrackId without a cached init")
        return output.array()
    }

    private fun findInitEnd(bytes: ByteArray, start: Int): Int? {
        val data = ByteBuffer.wrap(bytes)
        var position = start
        while (position + 8 <= bytes.size) {
            val size = data.getInt(position)
            when (String(bytes, position + 4, 4, Charsets.US_ASCII)) {
                "moov" -> {
                    if (size in 8..(bytes.size - position)) return position + size
                    if (size != 0) return null

                    // FFmpeg stopped immediately after writing an empty dmlp box header.
                    // The response can continue with styp/moof; do not absorb those bytes.
                    for (end in position + 16..bytes.size) {
                        if (data.getInt(end - 8) == 0 && data.getInt(end - 4) == 0x646D6C70 &&
                            parse(bytes.copyOfRange(start, end))?.complete == false
                        ) {
                            return end
                        }
                    }
                    return null
                }

                "ftyp", "styp", "free" -> {
                    if (size !in 8..(bytes.size - position)) return null
                    position += size
                }

                else -> return null
            }
        }
        return null
    }

    private fun parse(bytes: ByteArray): Header? {
        val buffer = ByteBuffer.wrap(bytes)
        val top = boxes(buffer, 0, bytes.size) ?: return null
        if (top.lastOrNull()?.type != "moov" ||
            top.dropLast(1).any { it.type != "ftyp" && it.type != "styp" && it.type != "free" }
        ) return null
        val moov = top.last()
        val movieBoxes = children(buffer, moov) ?: return null
        val tracks = movieBoxes.filter { it.type == "trak" }
        if (tracks.size != 2) return null
        val video = track(buffer, tracks[0]) ?: return null
        val audio = track(buffer, tracks[1]) ?: return null
        if (video.id <= 0 || audio.id <= 0 || video.id == audio.id) return null
        if (video.entry.type !in setOf("avc1", "avc3", "hvc1", "hev1") || audio.entry.type != "mlpa") return null

        val audioHeaderEnd = audio.entry.start + 36
        if (audioHeaderEnd > audio.entry.end || buffer.getInt(audioHeaderEnd - 4) <= 0) return null
        val mlpConfig = boxes(buffer, audioHeaderEnd, audio.entry.end)?.singleOrNull { it.type == "dmlp" } ?: return null
        val fragmentDefaults = movieBoxes.singleOrNull { it.type == "mvex" }
        val complete = !mlpConfig.openEnded && mlpConfig.end - mlpConfig.start >= 18 && fragmentDefaults != null
        val audioBoxes = listOf(moov, tracks[1]) + audio.parents + audio.entry
        if (!complete && (fragmentDefaults != null ||
                mlpConfig.start + 8 != bytes.size || !mlpConfig.openEnded ||
                audioBoxes.any { !it.openEnded || it.end != bytes.size })
        ) {
            return null
        }

        return Header(
            bytes = bytes,
            complete = complete,
            audioBoxes = audioBoxes,
            trackKeys = intArrayOf(video.id, video.timescale, audio.id, audio.timescale),
            videoDescription = bytes.copyOfRange(video.entry.start, video.entry.end),
            audioDescription = bytes.copyOfRange(audio.entry.start + 4, audioHeaderEnd),
        )
    }

    private fun track(buffer: ByteBuffer, track: Box): Track? {
        val trackChildren = children(buffer, track) ?: return null
        val tkhd = trackChildren.singleOrNull { it.type == "tkhd" } ?: return null
        val mdia = trackChildren.singleOrNull { it.type == "mdia" } ?: return null
        val mediaChildren = children(buffer, mdia) ?: return null
        val mdhd = mediaChildren.singleOrNull { it.type == "mdhd" } ?: return null
        val minf = mediaChildren.singleOrNull { it.type == "minf" } ?: return null
        val stbl = children(buffer, minf)?.singleOrNull { it.type == "stbl" } ?: return null
        val stsd = children(buffer, stbl)?.singleOrNull { it.type == "stsd" } ?: return null
        if (stsd.end - stsd.start < 16 || buffer.getInt(stsd.start + 12) != 1) return null
        val entry = boxes(buffer, stsd.start + 16, stsd.end)?.singleOrNull() ?: return null
        return Track(
            id = readTrackField(buffer, tkhd) ?: return null,
            timescale = readTrackField(buffer, mdhd) ?: return null,
            parents = listOf(mdia, minf, stbl, stsd),
            entry = entry,
        )
    }

    // The track ID and media timescale follow the FullBox flags and two timestamps.
    private fun readTrackField(buffer: ByteBuffer, box: Box): Int? {
        if (box.end - box.start < 12) return null
        val field = when (buffer.get(box.start + 8).toInt()) {
            0 -> box.start + 20
            1 -> box.start + 28
            else -> return null
        }
        return if (field + 4 <= box.end) buffer.getInt(field) else null
    }

    private fun children(buffer: ByteBuffer, box: Box): List<Box>? =
        boxes(buffer, box.start + 8, box.end)

    private fun boxes(buffer: ByteBuffer, from: Int, end: Int): List<Box>? {
        val result = mutableListOf<Box>()
        var start = from
        while (start < end) {
            if (end - start < 8) return null
            val size = buffer.getInt(start)
            if (size != 0 && size !in 8..(end - start)) return null
            val boxEnd = if (size == 0) end else start + size
            val type = String(buffer.array(), start + 4, 4, Charsets.US_ASCII)
            result.add(Box(start, boxEnd, type, openEnded = size == 0))
            start = boxEnd
        }
        return result
    }

    private data class Box(val start: Int, val end: Int, val type: String, val openEnded: Boolean)

    private data class Track(val id: Int, val timescale: Int, val parents: List<Box>, val entry: Box)

    private data class Header(
        val bytes: ByteArray,
        val complete: Boolean,
        val audioBoxes: List<Box>,
        val trackKeys: IntArray,
        val videoDescription: ByteArray,
        val audioDescription: ByteArray,
    )
}
