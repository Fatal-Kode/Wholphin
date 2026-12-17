package com.github.damontecres.wholphin.util

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.TrackOutput
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

@OptIn(UnstableApi::class)
class TrueHdTrackOutputTest {
    @Test
    fun groupsSixteenTrueHdSamplesAndResetsAfterDiscontinuity() {
        val delegate = mockk<TrackOutput>(relaxed = true)
        val output = TrueHdTrackOutput(delegate)
        output.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_TRUEHD).build())
        repeat(15) { output.sampleMetadata(it.toLong(), 1, 10, 0, null) }
        verify(exactly = 0) { delegate.sampleMetadata(any(), any(), any(), any(), any()) }
        output.sampleMetadata(15, 1, 10, 0, null)
        verify(exactly = 1) { delegate.sampleMetadata(0, 1, 160, 0, null) }

        repeat(8) { output.sampleMetadata(100L + it, 1, 10, 0, null) }
        output.reset()
        repeat(16) { output.sampleMetadata(200L + it, 1, 20, 0, null) }
        verify(exactly = 1) { delegate.sampleMetadata(200, 1, 320, 0, null) }
        verify(exactly = 2) { delegate.sampleMetadata(any(), any(), any(), any(), any()) }
    }

    @Test
    fun leavesOtherAudioSamplesUnchanged() {
        val delegate = mockk<TrackOutput>(relaxed = true)
        val output = TrueHdTrackOutput(delegate)
        output.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).build())
        output.sampleMetadata(42, 1, 48, 2, null)
        verify(exactly = 1) { delegate.sampleMetadata(42, 1, 48, 2, null) }
    }
}
