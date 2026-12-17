@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.util

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.TimestampAdjuster
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaChunkExtractor
import androidx.media3.extractor.Ac3Util
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput

/**
 * FFmpeg's fMP4 muxer writes individual TrueHD frames. Media3's passthrough sink
 * counts each sample as a group of 16 frames (see androidx/media#1519).
 */
internal class TrueHdHlsExtractorFactory(
    private val delegate: HlsExtractorFactory = DefaultHlsExtractorFactory(),
) : HlsExtractorFactory by delegate {
    override fun createExtractor(
        uri: Uri,
        format: Format,
        muxedCaptionFormats: List<Format>?,
        timestampAdjuster: TimestampAdjuster,
        responseHeaders: Map<String, List<String>>,
        sniffingExtractorInput: ExtractorInput,
        playerId: PlayerId,
    ): HlsMediaChunkExtractor =
        TrueHdChunkExtractor(
            delegate.createExtractor(
                uri,
                format,
                muxedCaptionFormats,
                timestampAdjuster,
                responseHeaders,
                sniffingExtractorInput,
                playerId,
            ),
        )
}

private class TrueHdChunkExtractor(
    private val delegate: HlsMediaChunkExtractor,
) : HlsMediaChunkExtractor by delegate {
    private val audioOutputs = mutableMapOf<Int, TrueHdTrackOutput>()

    override fun init(extractorOutput: ExtractorOutput) {
        delegate.init(
            object : ForwardingExtractorOutput(extractorOutput) {
                override fun track(id: Int, type: Int): TrackOutput {
                    val output = super.track(id, type)
                    return if (type == C.TRACK_TYPE_AUDIO) {
                        audioOutputs.getOrPut(id) { TrueHdTrackOutput(output) }
                    } else {
                        output
                    }
                }
            },
        )
    }

    override fun recreate(): HlsMediaChunkExtractor = TrueHdChunkExtractor(delegate.recreate())

    override fun onTruncatedSegmentParsed() {
        audioOutputs.values.forEach(TrueHdTrackOutput::reset)
        delegate.onTruncatedSegmentParsed()
    }
}

internal class TrueHdTrackOutput(
    delegate: TrackOutput,
) : ForwardingTrackOutput(delegate) {
    private var isTrueHd = false
    private var sampleCount = 0
    private var chunkSize = 0
    private var chunkTimeUs = 0L
    private var chunkFlags = 0

    override fun format(format: Format) {
        val trueHd = format.sampleMimeType == MimeTypes.AUDIO_TRUEHD
        if (isTrueHd != trueHd) reset()
        isTrueHd = trueHd
        super.format(format)
    }

    override fun sampleMetadata(
        timeUs: Long,
        flags: Int,
        size: Int,
        offset: Int,
        cryptoData: TrackOutput.CryptoData?,
    ) {
        if (!isTrueHd || cryptoData != null) {
            reset()
            super.sampleMetadata(timeUs, flags, size, offset, cryptoData)
            return
        }
        if (sampleCount == 0) {
            chunkTimeUs = timeUs
            chunkFlags = flags
        }
        chunkSize += size
        sampleCount++
        if (sampleCount == Ac3Util.TRUEHD_RECHUNK_SAMPLE_COUNT) {
            super.sampleMetadata(chunkTimeUs, chunkFlags, chunkSize, offset, null)
            reset()
        }
    }

    fun reset() {
        sampleCount = 0
        chunkSize = 0
    }
}
