package com.github.damontecres.wholphin.ui.playback.overlay

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.preferences.PlayerBackend
import com.github.damontecres.wholphin.ui.PreviewTvSpec
import com.github.damontecres.wholphin.ui.formatBitrate
import com.github.damontecres.wholphin.ui.formatBytes
import com.github.damontecres.wholphin.ui.letNotEmpty
import com.github.damontecres.wholphin.ui.playback.AnalyticsState
import com.github.damontecres.wholphin.ui.playback.CurrentPlayback
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.damontecres.wholphin.util.TrackSupport
import com.github.damontecres.wholphin.util.TrackSupportReason
import com.github.damontecres.wholphin.util.TrackType
import com.github.damontecres.wholphin.util.WholphinDispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.HardwareAccelerationType
import org.jellyfin.sdk.model.api.MediaProtocol
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaSourceType
import org.jellyfin.sdk.model.api.MediaStreamProtocol
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.TranscodeReason
import org.jellyfin.sdk.model.api.TranscodingInfo
import timber.log.Timber
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

@Composable
@OptIn(UnstableApi::class)
fun PlaybackDebugOverlay(
    analyticsState: AnalyticsState,
    currentPlayback: CurrentPlayback?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val display =
        remember(context) {
            try {
                val displayManager =
                    context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            } catch (ex: Exception) {
                Timber.e(ex)
                null
            }
        }
    val displayMode by produceState<String?>(null) {
        while (isActive) {
            value =
                display?.mode?.let {
                    val rate = String.format(Locale.getDefault(), "%.3f", it.refreshRate)
                    "${it.physicalWidth}x${it.physicalHeight} @ $rate Hz, id=${it.modeId}"
                }
            delay(10.seconds)
        }
    }
    val textStyle =
        MaterialTheme.typography.bodySmall.copy(
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurface,
        )

    val memoryUsed by produceState("") {
        withContext(WholphinDispatchers.Default) {
            while (isActive) {
                val runtime = Runtime.getRuntime()
                val total = runtime.totalMemory()
                val free = runtime.freeMemory()
                val used = total - free
                val totalMemory = formatBytes(total)
                val usedMemory = formatBytes(used)
                value = "$usedMemory / $totalMemory"
                delay(2.seconds)
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(start = 8.dp, top = 8.dp),
        ) {
            ProvideTextStyle(textStyle) {
                SimpleTable(
                    remember(currentPlayback, displayMode) {
                        buildList {
                            add("Backend:" to currentPlayback?.backend?.toString())
                            add("Play method:" to currentPlayback?.playMethod?.serialName)
                            if (currentPlayback?.backend == PlayerBackend.EXO_PLAYER) {
                                add("Video Decoder:" to currentPlayback.videoDecoder)
                                add("Audio Decoder:" to (currentPlayback.audioDecoder ?: "—"))
                            }
                            add("Display Mode: " to displayMode)
                        }
                    },
                    modifier = Modifier.weight(1f, fill = false),
                    keyWidth = 80.dp,
                )
                SimpleTable(
                    rows =
                        listOf(
                            "Download speed:" to analyticsState.bitrate,
                            "Bandwidth est.:" to analyticsState.bitrateEstimate,
                            "Dropped frames: " to analyticsState.droppedFrames,
                            "Memory" to memoryUsed,
                        ),
                    keyWidth = 80.dp,
                    modifier = Modifier.weight(1f, fill = false),
                )
                currentPlayback?.transcodeInfo?.let { info ->
                    SimpleTable(
                        listOf(
                            "Reason:" to info.transcodeReasons.joinToString(", "),
                            "Server accel.:" to info.hardwareAccelerationType?.toString(),
                            "Container:" to info.container,
                            "Stream bitrate:" to info.bitrate?.let { formatBitrate(it) },
                            "Encode speed:" to info.framerate?.let { "$it fps" },
                            "Transcoded:" to info.completionPercentage?.let {
                                String.format(Locale.getDefault(), "%.1f%%", it)
                            },
                        ),
                        modifier = Modifier.weight(1f, fill = false),
                        keyWidth = 64.dp,
                    )
                    SimpleTable(
                        listOf(
                            "Video:" to listOfNotNull(
                                info.videoCodec,
                                info.width?.let { width -> info.height?.let { height -> "${width}x${height}" } },
                            ).joinToString(", "),
                            "Video Direct:" to info.isVideoDirect.toString(),
                            "Audio:" to listOfNotNull(info.audioCodec, info.audioChannels?.let { "ch=$it" }).joinToString(", "),
                            "Audio Direct:" to info.isAudioDirect.toString(),
                        ),
                        modifier = Modifier.weight(1f, fill = false),
                        keyWidth = 64.dp,
                    )
                }
            }
        }
        currentPlayback?.tracks?.letNotEmpty {
            PlaybackTrackInfo(
                trackSupport = it,
                textStyle = textStyle,
            )
        }
    }
}

@OptIn(UnstableApi::class)
private fun CurrentPlayback.debugTracks(): List<TrackSupport> {
    val copiedTrueHd = transcodeInfo?.let {
        it.isAudioDirect == true && it.audioCodec.equals("truehd", ignoreCase = true)
    } == true
    val sourceAudio = mediaSourceInfo.mediaStreams?.firstOrNull {
        it.type == MediaStreamType.AUDIO && it.index == audioIndex
    }?.takeIf { it.codec.equals("truehd", ignoreCase = true) }

    return tracks.map { track ->
        val format = track.format
        val mime = format.sampleMimeType
        val trueHd = mime == MimeTypes.AUDIO_TRUEHD
        val selectedCopy = track.type == TrackType.AUDIO && track.selected && trueHd && copiedTrueHd
        val trueHdMp4 = trueHd && playMethod != PlayMethod.DIRECT_PLAY &&
            mediaSourceInfo.transcodingContainer.equals("mp4", ignoreCase = true)
        val channelCount =
            if (selectedCopy) {
                transcodeInfo?.audioChannels?.takeIf { it > 0 } ?: sourceAudio?.channels?.takeIf { it > 0 }
            } else if (trueHdMp4) {
                // Media3 uses a stereo placeholder for TrueHD in MP4.
                null
            } else {
                format.channelCount.takeIf { it > 0 }
            }
        val sampleRate = format.sampleRate.takeIf { it > 0 }
        val language = format.language?.takeUnless { it.isBlank() || it == "und" }
            ?: sourceAudio?.language?.takeIf { selectedCopy && it.isNotBlank() && it != "und" }

        val labels = when (track.type) {
            TrackType.AUDIO -> buildList {
                addAll(track.labels.filterNot { it.startsWith("channels=") || it.startsWith("lang=") })
                channelCount?.let { add("channels=$it") }
                sampleRate?.let { add("$it Hz") }
                language?.let { add("lang=$it") }
            }
            TrackType.VIDEO -> track.labels + listOfNotNull(
                format.frameRate.takeIf { it.isFinite() && it > 0 }?.let {
                    String.format(Locale.getDefault(), "%.3f fps", it)
                },
            )
            else -> track.labels
        }
        track.copy(
            codecs = track.codecs?.takeIf { it.isNotBlank() } ?: if (trueHd) "TrueHD" else mime,
            labels = labels,
        )
    }
}

@Composable
fun SimpleTable(
    rows: List<Pair<String, Any?>>,
    modifier: Modifier = Modifier,
    keyWidth: Dp = 100.dp,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier,
    ) {
        rows.forEach {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = it.first,
                    modifier = Modifier.width(keyWidth),
                )
                Text(
                    text = it.second?.toString()?.ifBlank { "—" } ?: "—",
                    modifier = Modifier,
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@PreviewTvSpec
@Composable
fun PlaybackDebugOverlayPreview() {
    val currentPlayback =
        CurrentPlayback(
            item =
                BaseItem(
                    data =
                        BaseItemDto(
                            id = UUID.randomUUID(),
                            type = BaseItemKind.EPISODE,
                        ),
                ),
            backend = PlayerBackend.EXO_PLAYER,
            playMethod = PlayMethod.TRANSCODE,
            playSessionId = "123",
            liveStreamId = "123",
            videoDecoder = "video.decoder.name",
            audioDecoder = null, // "audio.decoder.name",
            mediaSourceInfo =
                MediaSourceInfo(
                    protocol = MediaProtocol.HTTP,
                    type = MediaSourceType.DEFAULT,
                    isRemote = false,
                    readAtNativeFramerate = true,
                    ignoreDts = true,
                    ignoreIndex = true,
                    genPtsInput = false,
                    supportsTranscoding = true,
                    supportsDirectStream = true,
                    supportsDirectPlay = true,
                    isInfiniteStream = false,
                    requiresOpening = false,
                    requiresClosing = false,
                    requiresLooping = false,
                    supportsProbing = true,
                    transcodingSubProtocol = MediaStreamProtocol.HTTP,
                    hasSegments = false,
                ),
            transcodeInfo =
                TranscodingInfo(
                    videoCodec = "h264",
                    audioCodec = "aac",
                    container = "HLS",
                    width = 1080,
                    height = 1920,
                    isVideoDirect = false,
                    isAudioDirect = false,
                    transcodeReasons =
                        listOf(
                            TranscodeReason.VIDEO_PROFILE_NOT_SUPPORTED,
                            TranscodeReason.AUDIO_CHANNELS_NOT_SUPPORTED,
                        ),
                    hardwareAccelerationType = HardwareAccelerationType.NONE,
                ),
            tracks =
                listOf(
                    TrackSupport(
                        id = "0",
                        type = TrackType.VIDEO,
                        supported = TrackSupportReason.EXCEEDS_CAPABILITIES,
                        selected = true,
                        labels = listOf(),
                        codecs = "avc1",
                        format = Format.Builder().build(),
                    ),
                    TrackSupport(
                        id = "0",
                        type = TrackType.AUDIO,
                        supported = TrackSupportReason.HANDLED,
                        selected = true,
                        labels = listOf(),
                        codecs = "ac3",
                        format = Format.Builder().build(),
                    ),
                ) +
                    List(10) {
                        TrackSupport(
                            id = "0",
                            type = TrackType.TEXT,
                            supported = TrackSupportReason.HANDLED,
                            selected = false,
                            labels = listOf(),
                            codecs = "srt",
                            format = Format.Builder().build(),
                        )
                    },
        )
    WholphinTheme {
        PlaybackDebugOverlay(
            analyticsState = AnalyticsState(),
            currentPlayback = currentPlayback,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
