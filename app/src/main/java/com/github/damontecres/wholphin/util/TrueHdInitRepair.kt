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
            val header = parse(bytes.copyOfRange(start, end)) ?: run {
                logRejectedInit(bytes, start, "unrecognized moov layout")
                break
            }
            if (header.complete) {
                template = header
            } else {
                val repaired = repairHeader(header) ?: run {
                    logRejectedInit(bytes, start, "cached template mismatch")
                    break
                }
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

    private fun box(type: String, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + payload.size)
            .putInt(8 + payload.size)
            .put(type.toByteArray(Charsets.US_ASCII))
            .put(payload)
            .array()

    private fun repairWithoutTemplate(header: Header): ByteArray {
        Timber.w("No TrueHD init template; synthesizing missing sample tables and fragment defaults")
        // Media3 uses dmlp to select the 32-bit sample rate in mlpa.
        val dmlpStart = header.bytes.size - 8
        val dmlp = box("dmlp", ByteArray(10))
        val mlpaEnd = dmlpStart + dmlp.size
        val sampleTables = box("stts", ByteArray(8)) + box("stsc", ByteArray(8)) +
            box("stsz", ByteArray(12)) + box("stco", ByteArray(8))
        val audioTrackEnd = mlpaEnd + sampleTables.size

        fun trex(id: Int) =
            box("trex", ByteBuffer.allocate(24).putInt(0).putInt(id).putInt(1).array())

        val mvex = box("mvex", trex(header.trackKeys[0]) + trex(header.trackKeys[2]))
        val output = ByteBuffer.allocate(audioTrackEnd + mvex.size)
        output.put(header.bytes, 0, dmlpStart)
        output.put(dmlp)
        output.put(sampleTables)
        output.put(mvex)
        for (box in header.audioBoxes) {
            val end = when (box.type) {
                "moov" -> output.capacity()
                "stsd", "mlpa" -> mlpaEnd
                else -> audioTrackEnd
            }
            output.putInt(box.start, end - box.start)
        }
        return output.array()
    }

    // The data source can stop reading as soon as a complete broken init is
    // available, even if the HTTP response stays open waiting for media.
    fun matchesTruncatedInit(bytes: ByteArray, end: Int): Boolean =
        parse(bytes.copyOf(end))?.complete == false

    private fun findInitEnd(bytes: ByteArray, start: Int): Int? {
        val data = ByteBuffer.wrap(bytes)
        var position = start
        var hasFileType = false
        while (position + 8 <= bytes.size) {
            val size = data.getInt(position)
            val type = String(bytes, position + 4, 4, Charsets.US_ASCII)
            when (type) {
                "moov" -> {
                    if (size in 8..(bytes.size - position)) return position + size
                    if (size != 0) return logRejectedInit(bytes, start, "declared moov size $size exceeds probe")

                    // FFmpeg stopped immediately after writing an empty dmlp box header.
                    // The response can continue with styp/moof; do not absorb those bytes.
                    for (end in position + 16..bytes.size) {
                        if (data.getInt(end - 8) == 0 && data.getInt(end - 4) == 0x646D6C70 &&
                            parse(bytes.copyOfRange(start, end))?.complete == false
                        ) {
                            return end
                        }
                    }
                    return logRejectedInit(bytes, start, "open-ended moov has no recognized empty dmlp tail")
                }

                "ftyp", "styp", "free" -> {
                    if (size !in 8..(bytes.size - position)) return logRejectedInit(bytes, start, "invalid prefix box size $size")
                    hasFileType = hasFileType || type == "ftyp"
                    position += size
                }

                else -> {
                    if (hasFileType) return logRejectedInit(bytes, start, "expected moov, found $type")
                    Timber.d("TrueHD init probe reached media box $type")
                    return null
                }
            }
        }
        if (hasFileType) return logRejectedInit(bytes, start, "prefix ended before moov")
        return null
    }

    private fun logRejectedInit(bytes: ByteArray, start: Int, reason: String): Nothing? {
        val hex = bytes.copyOfRange(start, minOf(start + 2048, bytes.size)).toHexString()
        Timber.w("TrueHD init repair skipped: $reason (offset=$start, probeSize=${bytes.size}, hex=$hex)")
        return null
    }

    private fun invalidHeader(reason: String): Nothing? {
        Timber.w("TrueHD init parse rejected: $reason")
        return null
    }

    private fun parse(bytes: ByteArray): Header? {
        val buffer = ByteBuffer.wrap(bytes)
        val top = boxes(buffer, 0, bytes.size) ?: return invalidHeader("invalid top-level box sizes")
        if (top.lastOrNull()?.type != "moov" ||
            top.dropLast(1).any { it.type != "ftyp" && it.type != "styp" && it.type != "free" }
        ) return invalidHeader("expected a final moov with optional prefix boxes")
        val moov = top.last()
        val movieBoxes = children(buffer, moov) ?: return invalidHeader("invalid moov children")
        val tracks = movieBoxes.filter { it.type == "trak" }
        if (tracks.size != 2) return invalidHeader("expected two tracks")
        val video = track(buffer, tracks[0]) ?: return invalidHeader("invalid video track header")
        val audio = track(buffer, tracks[1]) ?: return invalidHeader("invalid audio track header")
        if (video.id <= 0 || audio.id <= 0 || video.id == audio.id) return invalidHeader("invalid or duplicate track IDs")
        if (video.entry.type !in setOf("avc1", "avc3", "hvc1", "hev1") || audio.entry.type != "mlpa") return invalidHeader("unexpected video or audio sample entry")

        val audioHeaderEnd = audio.entry.start + 36
        if (audioHeaderEnd > audio.entry.end || buffer.getInt(audioHeaderEnd - 4) <= 0) return invalidHeader("invalid mlpa sample rate or header size")
        val mlpConfig = boxes(buffer, audioHeaderEnd, audio.entry.end)?.singleOrNull { it.type == "dmlp" } ?: return invalidHeader("missing or malformed dmlp")
        val fragmentDefaults = movieBoxes.singleOrNull { it.type == "mvex" }
        val complete = !mlpConfig.openEnded && mlpConfig.end - mlpConfig.start >= 18 && fragmentDefaults != null
        val audioBoxes = listOf(moov, tracks[1]) + audio.parents + audio.entry
        if (!complete && (fragmentDefaults != null ||
                mlpConfig.start + 8 != bytes.size || !mlpConfig.openEnded ||
                audioBoxes.any { !it.openEnded || it.end != bytes.size })
        ) {
            return invalidHeader("unexpected open-ended audio box layout")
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
