@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.util

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingExtractorsFactory
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput
import timber.log.Timber

/** Selects the advertised format of a Profile 7 track before Media3 chooses its decoder. */
class DolbyVisionProfile7ExtractorsFactory(
    delegate: ExtractorsFactory,
    private val mapFormat: (Format) -> Format = DolbyVisionProfile7Conversion::advertiseAsProfile8,
) : ForwardingExtractorsFactory(delegate) {
    override fun createExtractors(): Array<Extractor> = wrap(super.createExtractors())

    override fun createExtractors(
        uri: Uri,
        responseHeaders: Map<String, List<String>>,
    ): Array<Extractor> = wrap(super.createExtractors(uri, responseHeaders))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> =
        Array(extractors.size) { Profile7FormatExtractor(extractors[it], mapFormat) }
}

private class Profile7FormatExtractor(
    delegate: Extractor,
    private val mapFormat: (Format) -> Format,
) : ForwardingExtractor(delegate) {
    override fun init(output: ExtractorOutput) {
        super.init(Profile7FormatExtractorOutput(output, mapFormat))
    }
}

private class Profile7FormatExtractorOutput(
    output: ExtractorOutput,
    private val mapFormat: (Format) -> Format,
) : ForwardingExtractorOutput(output) {
    override fun track(
        id: Int,
        type: Int,
    ): TrackOutput {
        val trackOutput = super.track(id, type)
        return if (type == C.TRACK_TYPE_VIDEO) Profile8AdvertisingTrackOutput(trackOutput, mapFormat) else trackOutput
    }
}

/** Updates track metadata while forwarding the original sample data. */
internal class Profile8AdvertisingTrackOutput(
    delegate: TrackOutput,
    private val mapFormat: (Format) -> Format = DolbyVisionProfile7Conversion::advertiseAsProfile8,
) : ForwardingTrackOutput(delegate) {
    override fun format(format: Format) {
        val advertised = mapFormat(format)
        if (advertised !== format) {
            Timber.i("Advertising Dolby Vision track %s as %s", format.codecs, advertised.codecs ?: advertised.sampleMimeType)
        }
        super.format(advertised)
    }
}
