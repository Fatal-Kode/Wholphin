@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.util

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import timber.log.Timber
import java.io.ByteArrayOutputStream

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
        if (dataSpec.position != 0L ||
            dataSpec.uri.lastPathSegment?.endsWith(".mp4", ignoreCase = true) != true ||
            (length != C.LENGTH_UNSET.toLong() && length !in 16L..MAX_INIT_BYTES.toLong())
        ) {
            return length
        }

        val packet = ByteArray(8 * 1024)
        val prefix = ByteArrayOutputStream()
        var endOfInput = false
        while (prefix.size() < 8) {
            val read = upstream.read(packet, 0, 8 - prefix.size())
            if (read == C.RESULT_END_OF_INPUT) {
                endOfInput = true
                break
            }
            prefix.write(packet, 0, read)
        }

        // Media fragments usually start with styp or moof. Only read ahead for ftyp.
        val firstBytes = prefix.toByteArray()
        if (firstBytes.size == 8 && String(firstBytes, 4, 4, Charsets.US_ASCII) == "ftyp") {
            while (prefix.size() <= MAX_INIT_BYTES) {
                val remaining = MAX_INIT_BYTES + 1 - prefix.size()
                val read = upstream.read(packet, 0, minOf(packet.size, remaining))
                if (read == C.RESULT_END_OF_INPUT) {
                    endOfInput = true
                    break
                }
                prefix.write(packet, 0, read)
            }
        }

        val original = prefix.toByteArray()
        val complete = endOfInput && (length == C.LENGTH_UNSET.toLong() || length == original.size.toLong())
        val output = if (complete) repair.repair(original) else original
        if (output !== original) Timber.i("Repaired an incomplete TrueHD fMP4 init header after a transcode restart")
        buffered = output
        position = 0
        return if (complete) output.size.toLong() else length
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
