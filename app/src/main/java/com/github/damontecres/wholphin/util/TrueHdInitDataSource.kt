@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.util

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

internal class TrueHdInitDataSourceFactory(
    private val upstream: DataSource.Factory,
) : DataSource.Factory {
    private val repair = TrueHdInitRepair()

    override fun createDataSource(): DataSource = TrueHdInitDataSource(upstream.createDataSource(), repair)
}

private class TrueHdInitDataSource(
    private val upstream: DataSource,
    private val repair: TrueHdInitRepair,
) : DataSource by upstream {
    private var buffered: ByteArray? = null
    private var position = 0

    override fun open(dataSpec: DataSpec): Long {
        val length = upstream.open(dataSpec)
        val isMp4 = dataSpec.uri.lastPathSegment?.endsWith(".mp4", ignoreCase = true) == true
        if (dataSpec.position != 0L || !isMp4) {
            Timber.w("TrueHD init probe skipped: offset=${dataSpec.position}, MP4 response=$isMp4")
            return length
        }

        val probeLimit =
            if (length == C.LENGTH_UNSET.toLong()) {
                MAX_INIT_BYTES
            } else {
                minOf(length, MAX_INIT_BYTES.toLong()).toInt()
            }
        val packet = ByteArray(8 * 1024)
        val prefix = ByteArrayOutputStream()
        // Accept ftyp, styp or a bare moov. Ordinary fragments stop probing as
        // soon as their moof is visible, even when the HTTP length is unknown.
        var boxStart = 0
        while (boxStart + 8 <= probeLimit) {
            while (prefix.size() < boxStart + 8) {
                val read = upstream.read(packet, 0, minOf(packet.size, boxStart + 8 - prefix.size()))
                if (read == C.RESULT_END_OF_INPUT) break
                prefix.write(packet, 0, read)
            }
            val bytes = prefix.toByteArray()
            if (bytes.size < boxStart + 8) break
            val size = ByteBuffer.wrap(bytes).getInt(boxStart)
            val type = String(bytes, boxStart + 4, 4, Charsets.US_ASCII)
            if (type == "moov") {
                val limit = if (size in 8..(probeLimit - boxStart)) boxStart + size else probeLimit
                while (prefix.size() < limit) {
                    val read = upstream.read(packet, 0, minOf(packet.size, limit - prefix.size()))
                    if (read == C.RESULT_END_OF_INPUT) break
                    prefix.write(packet, 0, read)
                }
                break
            }
            if (type !in setOf("ftyp", "styp", "free") || size !in 8..(probeLimit - boxStart)) break
            boxStart += size
        }

        val original = prefix.toByteArray()
        if (original.size < 8) Timber.w("TrueHD init probe ended before a box header: length=$length, bytes=${original.size}")
        val output = repair.repair(original)
        if (output !== original) Timber.i("Repaired an incomplete TrueHD fMP4 init header after a transcode restart")
        buffered = output
        position = 0
        return if (length == C.LENGTH_UNSET.toLong()) length else length + output.size - original.size
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val current = buffered
        if (current == null || position == current.size) return upstream.read(buffer, offset, length)
        val count = minOf(length, current.size - position)
        current.copyInto(buffer, offset, position, position + count)
        position += count
        return count
    }

    override fun close() {
        buffered = null
        position = 0
        upstream.close()
    }
}

private const val MAX_INIT_BYTES = 128 * 1024
