@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.util

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import timber.log.Timber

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
    private val probe by lazy { ByteArray(MAX_INIT_BYTES) }
    private var raw = byteArrayOf()
    private var rawPosition = 0
    private var rawRemaining = C.LENGTH_UNSET.toLong()
    private var buffered = byteArrayOf()
    private var position = 0
    private var probeNext = false

    // HLS retries on the same data source using positions in the repaired byte
    // stream. Reopen the original request and replay that stream to the offset.
    private var originalRequest: DataSpec? = null
    private var repairedRequest = false
    private val initPrefixes = mutableListOf<Pair<ByteArray, ByteArray>>()
    private var initIndex = 0

    override fun open(dataSpec: DataSpec): Long {
        val previous = originalRequest
        if (dataSpec.position > 0 && repairedRequest && previous != null && previous.uri == dataSpec.uri && previous.key == dataSpec.key) {
            openOriginal(previous)
            val discard = ByteArray(8192)
            var skipped = 0L
            while (skipped < dataSpec.position) {
                val count = read(discard, 0, minOf(discard.size.toLong(), dataSpec.position - skipped).toInt())
                if (count == C.RESULT_END_OF_INPUT) throw EOFException("TrueHD retry exceeded the repaired response")
                skipped += count
            }
            return C.LENGTH_UNSET.toLong()
        }

        originalRequest = dataSpec
        repairedRequest = false
        initPrefixes.clear()
        return openOriginal(dataSpec)
    }

    private fun openOriginal(dataSpec: DataSpec): Long {
        initIndex = 0
        val length = upstream.open(dataSpec)
        rawRemaining = length
        if (dataSpec.position != 0L || dataSpec.uri.lastPathSegment?.endsWith(".mp4", ignoreCase = true) != true) {
            return length
        }
        probeNext = true
        probePrefix()
        Timber.d(
            "TrueHD MP4 open: uri=${dataSpec.uri.lastPathSegment}, responseLength=$length, repaired=$repairedRequest",
        )
        return if (probeNext || repairedRequest) C.LENGTH_UNSET.toLong() else length
    }

    private fun probePrefix() {
        var count = 0
        var boxStart = 0
        var initEnd = 0

        fun fill(target: Int) {
            while (count < target) {
                val read = readRaw(probe, count, target - count)
                if (read == C.RESULT_END_OF_INPUT) break
                count += read
            }
        }

        val data = ByteBuffer.wrap(probe)
        while (boxStart <= probe.size - 8) {
            fill(boxStart + 8)
            if (count < boxStart + 8) break
            val size = data.getInt(boxStart)
            val type = String(probe, boxStart + 4, 4, Charsets.US_ASCII)
            if (type == "moov") {
                if (size in 8..(probe.size - boxStart)) {
                    fill(boxStart + size)
                    if (count == boxStart + size) initEnd = count
                } else if (size == 0) {
                    var scanFrom = boxStart + 16
                    while (count < probe.size) {
                        val read = readRaw(probe, count, minOf(8192, probe.size - count))
                        if (read == C.RESULT_END_OF_INPUT) break
                        count += read
                        for (end in scanFrom..count) {
                            if (data.getInt(end - 8) == 0 && data.getInt(end - 4) == 0x646D6C70 &&
                                repair.matchesTruncatedInit(probe, end)
                            ) {
                                initEnd = end
                                break
                            }
                        }
                        if (initEnd != 0) break
                        scanFrom = maxOf(scanFrom, count + 1)
                    }
                }
                break
            }
            if (type !in setOf("ftyp", "styp", "free") || size !in 8..(probe.size - boxStart)) break
            boxStart += size
        }

        val input = probe.copyOf(if (initEnd == 0) count else initEnd)
        buffered =
            if (initEnd == 0) {
                input
            } else {
                val saved = initPrefixes.getOrNull(initIndex++)
                if (saved == null) {
                    repair.repair(input).also { initPrefixes.add(input to it) }
                } else {
                    if (!saved.first.contentEquals(input)) throw IOException("TrueHD init changed while retrying the response")
                    saved.second
                }
            }
        position = 0
        probeNext = initEnd != 0
        if (initEnd in 1 until count) {
            raw = probe.copyOfRange(initEnd, count) + raw.copyOfRange(rawPosition, raw.size)
            rawPosition = 0
        }
        if (buffered !== input) {
            repairedRequest = true
            Timber.i("Repaired an incomplete TrueHD fMP4 init header (${input.size} -> ${buffered.size} bytes)")
        }
    }

    private fun readRaw(buffer: ByteArray, offset: Int, length: Int): Int {
        if (rawPosition < raw.size) {
            val count = minOf(length, raw.size - rawPosition)
            raw.copyInto(buffer, offset, rawPosition, rawPosition + count)
            rawPosition += count
            return count
        }
        if (rawRemaining == 0L) return C.RESULT_END_OF_INPUT
        val count = upstream.read(
            buffer,
            offset,
            if (rawRemaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), rawRemaining).toInt(),
        )
        if (count > 0 && rawRemaining != C.LENGTH_UNSET.toLong()) rawRemaining -= count
        return count
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position == buffered.size && probeNext) probePrefix()
        if (position == buffered.size) return readRaw(buffer, offset, length)
        val count = minOf(length, buffered.size - position)
        buffered.copyInto(buffer, offset, position, position + count)
        position += count
        return count
    }

    override fun close() {
        raw = byteArrayOf()
        rawPosition = 0
        buffered = byteArrayOf()
        position = 0
        probeNext = false
        upstream.close()
    }
}

private const val MAX_INIT_BYTES = 128 * 1024
