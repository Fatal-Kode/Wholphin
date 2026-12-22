@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.services

import android.content.Context
import android.os.Build
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameReleaseControl
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.session.MediaSession
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.AssPlaybackMode
import com.github.damontecres.wholphin.preferences.MediaExtensionStatus
import com.github.damontecres.wholphin.preferences.PlayerBackend
import com.github.damontecres.wholphin.preferences.get
import com.github.damontecres.wholphin.services.hilt.AuthOkHttpClient
import com.github.damontecres.wholphin.util.BitstreamFilter
import com.github.damontecres.wholphin.util.BitstreamFilteringCodecAdapterFactory
import com.github.damontecres.wholphin.util.DisableSoftPulldown
import com.github.damontecres.wholphin.util.DolbyVisionProfile7Conversion
import com.github.damontecres.wholphin.util.DolbyVisionProfile7ExtractorsFactory
import com.github.damontecres.wholphin.util.DolbyVisionProfile7Filter
import com.github.damontecres.wholphin.util.Hdr10PlusMaskingFilter
import com.github.damontecres.wholphin.util.SoftPulldownExtractorsFactory
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.factory.AssRenderersFactory
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Constructs a [Player] instance for video playback
 */
@Singleton
class PlayerFactory
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        @param:AuthOkHttpClient private val authOkHttpClient: OkHttpClient,
        private val deviceProfileService: DeviceProfileService,
    ) {
        @Volatile
        var currentPlayer: Player? = null
            private set

        suspend fun createVideoPlayer(
            backend: PlayerBackend,
            appPreferences: AppPreferences,
        ): PlayerCreation {
            val prefs = appPreferences.playbackPreferences
            withContext(WholphinDispatchers.Main) {
                if (currentPlayer?.isReleased == false) {
                    Timber.w("Player was not released before trying to create a new one!")
                    currentPlayer?.release()
                }
            }
            var assHandler: AssHandler? = null
            val newPlayer =
                when (backend) {
                    PlayerBackend.EXTERNAL_PLAYER -> {
                        throw IllegalArgumentException("Cannot create a player for external playback")
                    }

                    else -> {
                        val extensions = prefs.overrides.mediaExtensionsEnabled
                        val useLibAss =
                            prefs.overrides.assPlaybackMode == AssPlaybackMode.ASS_LIBASS
                        val preferDolbyVision =
                            appPreferences.experimentalPreferences
                                .get { preferDolbyVisionOverHdr10Plus } ?: false
                        val forceGpuSdr = useShieldGpuSdr()
                        val enabledHdrTypes = DolbyVisionProfile7Conversion.enabledHdrTypes(context)
                        Timber.i("Shield GPU SDR output enabled=%s", forceGpuSdr)
                        val automaticDolbyVisionFallback =
                            DolbyVisionProfile7Conversion.shouldUseAutomaticFallback(
                                enabledHdrTypes,
                                deviceProfileService.mediaCodecCapabilitiesTest.supportsHevc(),
                            )
                        val playDolbyVisionProfile7AsHdr10 =
                            (forceGpuSdr && deviceProfileService.mediaCodecCapabilitiesTest.supportsHevc()) ||
                                automaticDolbyVisionFallback ||
                                DolbyVisionProfile7Conversion.isHdr10FallbackWanted(
                                    appPreferences.experimentalPreferences,
                                    deviceProfileService.mediaCodecCapabilitiesTest,
                                )
                        Timber.i(
                            "Automatic Dolby Vision fallback=%s, enabled HDR types=%s",
                            automaticDolbyVisionFallback,
                            enabledHdrTypes?.contentToString(),
                        )
                        val convertDolbyVisionProfile7 =
                            !playDolbyVisionProfile7AsHdr10 &&
                                DolbyVisionProfile7Conversion.isWanted(
                                    appPreferences.experimentalPreferences,
                                    deviceProfileService.mediaCodecCapabilitiesTest,
                                )
                        Timber.v(
                            "extensions=%s, assPlaybackMode=%s, convertDolbyVisionProfile7=%s",
                            extensions,
                            prefs.overrides.assPlaybackMode,
                            convertDolbyVisionProfile7,
                        )
                        val rendererMode =
                            when (extensions) {
                                MediaExtensionStatus.MES_FALLBACK -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                                MediaExtensionStatus.MES_PREFERRED -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                                MediaExtensionStatus.MES_DISABLED -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                                else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                            }
                        val dataSourceFactory = DefaultDataSource.Factory(context)
                        val extractorsFactory = createExtractorsFactory()

                        fun ExtractorsFactory.withVideoFormatAdjustments(): ExtractorsFactory =
                            when {
                                playDolbyVisionProfile7AsHdr10 ->
                                    DolbyVisionProfile7ExtractorsFactory(this, DolbyVisionProfile7Conversion::advertiseAsHevc)
                                convertDolbyVisionProfile7 -> DolbyVisionProfile7ExtractorsFactory(this)
                                else -> this
                            }
                        var renderersFactory: RenderersFactory =
                            WholphinRenderersFactory(
                                context,
                                preferDolbyVision,
                                convertDolbyVisionProfile7,
                                forceGpuSdr,
                            ).setEnableDecoderFallback(true)
                                .setExtensionRendererMode(rendererMode)

                        val subtitleParserFactory =
                            if (useLibAss) {
                                val renderType =
                                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                                        AssRenderType.OVERLAY_CANVAS
                                    } else {
                                        AssRenderType.OVERLAY_OPEN_GL
                                    }
                                val handler = AssHandler(renderType)
                                assHandler = handler
                                renderersFactory = AssRenderersFactory(handler, renderersFactory)
                                AssSubtitleParserFactory(handler)
                            } else {
                                null
                            }
                        val configuredExtractors =
                            if (subtitleParserFactory != null) {
                                extractorsFactory.withAssMkvSupport(subtitleParserFactory, checkNotNull(assHandler))
                            } else {
                                extractorsFactory
                            }.withVideoFormatAdjustments()

                        fun mediaSourceFactory(extractors: ExtractorsFactory) =
                            DefaultMediaSourceFactory(dataSourceFactory, extractors).apply {
                                subtitleParserFactory?.let { setSubtitleParserFactory(it) }
                            }

                        val standardFactory = mediaSourceFactory(configuredExtractors)
                        val pulldownFactory = mediaSourceFactory(SoftPulldownExtractorsFactory(configuredExtractors))
                        val mediaSourceFactory =
                            object : MediaSource.Factory by pulldownFactory {
                                override fun createMediaSource(mediaItem: MediaItem): MediaSource =
                                    if (mediaItem.localConfiguration?.tag === DisableSoftPulldown) {
                                        standardFactory.createMediaSource(mediaItem)
                                    } else {
                                        pulldownFactory.createMediaSource(mediaItem)
                                    }
                            }
                        val disableAudioOffload =
                            appPreferences.experimentalPreferences.get { disableAudioOffload } ?: false
                        val tunneling =
                            appPreferences.experimentalPreferences.get { videoTunnelingEnabled }
                        val trackSelector =
                            createTrackSelector(
                                tunneling = if (forceGpuSdr) false else tunneling,
                                disableAudioOffload = disableAudioOffload,
                            )

                        ExoPlayer
                            .Builder(context)
                            .setMediaSourceFactory(mediaSourceFactory)
                            .setRenderersFactory(renderersFactory)
                            .setTrackSelector(trackSelector)
                            .build()
                            .apply {
                                assHandler?.init(this)
                                withContext(WholphinDispatchers.Main) {
                                    if (forceGpuSdr) setVideoEffects(emptyList())
                                    setAudioAttributes(
                                        AudioAttributes
                                            .Builder()
                                            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                                            .setUsage(C.USAGE_MEDIA)
                                            .build(),
                                        true,
                                    )
                                }
                            }
                    }
                }
            currentPlayer = newPlayer
            return PlayerCreation(newPlayer, assHandler)
        }

        fun createAudioPlayer(
            disableAudioOffload: Boolean,
            extensions: MediaExtensionStatus = MediaExtensionStatus.MES_FALLBACK,
        ): ExoPlayer {
            val rendererMode =
                when (extensions) {
                    MediaExtensionStatus.MES_FALLBACK -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                    MediaExtensionStatus.MES_PREFERRED -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                    MediaExtensionStatus.MES_DISABLED -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                    else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                }
            val extractorsFactory = createExtractorsFactory()
            val renderersFactory: RenderersFactory =
                WholphinRenderersFactory(context)
                    .setEnableDecoderFallback(true)
                    .setExtensionRendererMode(rendererMode)
            val mediaSourceFactory =
                DefaultMediaSourceFactory(
                    OkHttpDataSource.Factory(authOkHttpClient),
                    extractorsFactory,
                )
            val trackSelector = createTrackSelector(disableAudioOffload = disableAudioOffload)
            return ExoPlayer
                .Builder(context)
                .setMediaSourceFactory(mediaSourceFactory)
                .setRenderersFactory(renderersFactory)
                .setTrackSelector(trackSelector)
                .build()
                .also {
                    it.setAudioAttributes(
                        AudioAttributes
                            .Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                            .build(),
                        true,
                    )
                }
        }

        private fun createExtractorsFactory() =
            DefaultExtractorsFactory()
                .setConstantBitrateSeekingEnabled(true)
                .setConstantBitrateSeekingAlwaysEnabled(true)

        private fun createTrackSelector(
            tunneling: Boolean? = null,
            disableAudioOffload: Boolean = false,
        ) = DefaultTrackSelector(context).apply {
            val offloadMode =
                if (disableAudioOffload) {
                    AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
                } else {
                    AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                }
            setParameters(
                buildUponParameters()
                    .apply {
                        tunneling?.let { setTunnelingEnabled(tunneling) }
                    }.setAudioOffloadPreferences(
                        AudioOffloadPreferences
                            .Builder()
                            .setAudioOffloadMode(offloadMode)
                            .build(),
                    ),
            )
        }

        fun createMediaSession(player: Player) =
            MediaSession
                .Builder(context, player)
                .setCallback(TrustAllControllersCallback)
                .build()
    }

/**
 * Since media3 1.11, untrusted controllers (e.g. Google Home's Cast bridge, `com.google.android.apps.mediashell`)
 * only get read-only player commands by default, so play/pause from them is silently dropped.
 * Restore the pre-1.11 behavior of granting all player commands to every controller.
 */
@OptIn(UnstableApi::class)
object TrustAllControllersCallback : MediaSession.Callback {
    override fun onConnectAsync(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.ConnectionResult> =
        Futures.immediateFuture(
            MediaSession.ConnectionResult
                .AcceptedResultBuilder(session, controller)
                .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
                .build(),
        )
}

val Player.isReleased: Boolean
    get() {
        return when (this) {
            is ExoPlayer -> isReleased
            else -> throw IllegalStateException("Unknown Player type: ${this::class.qualifiedName}")
        }
    }

data class PlayerCreation(
    val player: Player,
    val assHandler: AssHandler? = null,
)

// Code is adapted from https://github.com/androidx/media/blob/release/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/DefaultRenderersFactory.java#L436
class WholphinRenderersFactory(
    context: Context,
    private val preferDolbyVisionOverHdr10Plus: Boolean = false,
    private val convertDolbyVisionProfile7: Boolean = false,
    private val forceGpuSdr: Boolean = false,
) : DefaultRenderersFactory(context) {
    @OptIn(ExperimentalApi::class)
    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        // The conversion goes first: it may shorten the access unit, and the masking then only
        // has to walk what is left of it
        val bitstreamFilters =
            buildList<BitstreamFilter> {
                if (convertDolbyVisionProfile7) add(DolbyVisionProfile7Filter())
                if (preferDolbyVisionOverHdr10Plus) add(Hdr10PlusMaskingFilter())
            }
        val videoCodecAdapterFactory =
            if (bitstreamFilters.isNotEmpty()) {
                BitstreamFilteringCodecAdapterFactory(codecAdapterFactory, bitstreamFilters)
            } else {
                codecAdapterFactory
            }
        var videoRendererBuilder =
            MediaCodecVideoRenderer
                .Builder(context)
                .setCodecAdapterFactory(videoCodecAdapterFactory)
                .setMediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                    val codecs = mediaCodecSelector.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                    if (mimeType == MimeTypes.VIDEO_AV1) codecs.filterNot { it.softwareOnly } else codecs
                }
                .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                .setEnableDecoderFallback(enableDecoderFallback)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener)
                .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
                .experimentalSetParseAv1SampleDependencies(false)
                .experimentalSetLateThresholdToDropDecoderInputUs(C.TIME_UNSET)
        if (Build.VERSION.SDK_INT >= 34) {
            videoRendererBuilder =
                videoRendererBuilder.experimentalSetEnableMediaCodecBufferDecodeOnlyFlag(
                    false,
                )
        }
        out.add(
            if (forceGpuSdr) {
                ShieldSdrVideoRenderer(videoRendererBuilder)
            } else {
                videoRendererBuilder.build()
            },
        )
    }
}

/** Force the experimental OpenGL playback pipeline on Shield, not other Android devices. */
fun useShieldGpuSdr(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        (Build.MANUFACTURER.equals("NVIDIA", ignoreCase = true) || Build.MODEL.contains("SHIELD", ignoreCase = true))

/** Keep MediaCodec hardware decoding and Media3's frame scheduling, but render to an SDR GL surface. */
private class ShieldSdrVideoRenderer(
    builder: MediaCodecVideoRenderer.Builder,
) : MediaCodecVideoRenderer(builder) {
    override fun createPlaybackVideoGraphWrapper(
        context: Context,
        videoFrameReleaseControl: VideoFrameReleaseControl,
    ): PlaybackVideoGraphWrapper =
        super.createPlaybackVideoGraphWrapper(context, videoFrameReleaseControl).apply {
            setRequestOpenGlToneMapping(true)
            Timber.i("Shield GPU SDR: requesting BT.709 OpenGL tone mapping")
        }
}
