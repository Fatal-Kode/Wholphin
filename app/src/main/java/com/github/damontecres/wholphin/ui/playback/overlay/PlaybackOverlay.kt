package com.github.damontecres.wholphin.ui.playback.overlay

import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalView
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import java.text.DecimalFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.Chapter
import com.github.damontecres.wholphin.data.model.PlaylistItem
import com.github.damontecres.wholphin.ui.AppColors
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.components.TimeDisplay
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import com.github.damontecres.wholphin.ui.playback.AnalyticsState
import com.github.damontecres.wholphin.ui.playback.ControllerViewState
import com.github.damontecres.wholphin.ui.playback.CurrentPlayback
import com.github.damontecres.wholphin.ui.playback.PlaybackDialogType
import com.github.damontecres.wholphin.services.useShieldGpuSdr
import com.github.damontecres.wholphin.util.DolbyVisionProfile7Conversion
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.MediaSegmentDto
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.TrickplayInfoDto
import org.jellyfin.sdk.model.api.VideoRangeType
import kotlin.time.Duration

/**
 * The overlay during playback showing controls, seek preview image, debug info, etc
 */
@Composable
fun PlaybackOverlay(
    item: BaseItem?,
    chapters: List<Chapter>,
    player: Player,
    controllerViewState: ControllerViewState,
    showPlay: Boolean,
    showClock: Boolean,
    previousEnabled: Boolean,
    nextEnabled: Boolean,
    seekEnabled: Boolean,
    seekBack: Duration,
    skipBackOnResume: Duration?,
    seekForward: Duration,
    onPlaybackActionClick: (PlaybackAction) -> Unit,
    onClickPlaybackDialogType: (PlaybackDialogType) -> Unit,
    onSeekBarChange: (Long) -> Unit,
    showDebugInfo: Boolean,
    dimHdrOsd: Boolean,
    currentPlayback: CurrentPlayback?,
    currentSegment: MediaSegmentDto?,
    analyticsState: AnalyticsState,
    queue: List<PlaylistItem>,
    modifier: Modifier = Modifier,
    trickplayInfo: TrickplayInfoDto? = null,
    trickplayUrlFor: (Int) -> String? = { null },
    onClickPlaylist: (BaseItem) -> Unit = {},
    seekBarInteractionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val context = LocalContext.current
    val enabledHdrTypes = DolbyVisionProfile7Conversion.enabledHdrTypes(context)
    val dimControls =
        dimHdrOsd &&
            !useShieldGpuSdr() &&
            enabledHdrTypes?.isNotEmpty() != false &&
            (rememberHdrVideoTrack(player) || currentPlayback.hasOriginalDolbyVision())
    val seekBarFocused by seekBarInteractionSource.collectIsFocusedAsState()
    // Will be used for preview/trick play images
    var seekProgressMs by remember(seekBarFocused) { mutableLongStateOf(player.currentPosition) }
    var seekProgressPercent = (seekProgressMs.toDouble() / player.duration).toFloat()

    val density = LocalDensity.current

    val titleHeight =
        remember(item?.title, density) {
            if (item?.title.isNotNullOrBlank()) with(density) { titleTextSize.toDp() } else 0.dp
        }
    val subtitleHeight =
        remember(item?.subtitleLong, density) {
            if (item?.subtitleLong.isNotNullOrBlank()) with(density) { subtitleTextSize.toDp() } else 0.dp
        }

    // This will be calculated after composition
    var controllerHeight by remember { mutableStateOf(0.dp) }
    var state by remember(controllerViewState.controlsVisible) {
        mutableStateOf(if (controllerViewState.controlsVisible) OverlayViewState.CONTROLLER else OverlayViewState.HIDDEN)
    }
    val onChangeState = { newState: OverlayViewState ->
        state = newState
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = controllerViewState.controlsVisible && !showDebugInfo,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.matchParentSize(),
        ) {
            // Background scrim for OSD readability
            val scrimBrush =
                remember {
                    Brush.verticalGradient(
                        colors =
                            listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.5f),
                                Color.Black.copy(alpha = 0.80f),
                            ),
                    )
                }
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(scrimBrush),
            )
        }

        AnimatedContent(
            targetState = state,
            label = "controls transition",
            modifier = if (dimControls) Modifier.dimPlaybackControls() else Modifier,
            transitionSpec = {
                if (targetState.ordinal > initialState.ordinal) {
                    // Moving down, so move content up
                    (slideInVertically { it / 2 } + fadeIn()).togetherWith(slideOutVertically { -it / 2 } + fadeOut())
                } else {
                    // Moving up
                    (slideInVertically { -it / 2 } + fadeIn()).togetherWith(slideOutVertically { it / 2 } + fadeOut())
                }
            },
        ) { targetState ->
            when (targetState) {
                OverlayViewState.HIDDEN -> {
                    // Necessary so the bounds for animation are full width
                    Box(Modifier.fillMaxWidth())
                }

                OverlayViewState.CONTROLLER -> {
                    if (seekBarFocused) {
                        LaunchedEffect(Unit) {
                            seekProgressPercent =
                                (player.currentPosition.toFloat() / player.duration)
                        }
                    }
                    val nextState =
                        remember(chapters, nextEnabled) {
                            if (chapters.isNotEmpty()) {
                                OverlayViewState.CHAPTERS
                            } else if (nextEnabled) {
                                OverlayViewState.QUEUE
                            } else {
                                null
                            }
                        }
                    PlaybackController(
                        item = item,
                        statusBadges = { currentPlayback?.let { PlaybackModeBadges(it, player) } },
                        nextState = nextState,
                        player = player,
                        controllerViewState = controllerViewState,
                        showPlay = showPlay,
                        previousEnabled = previousEnabled,
                        nextEnabled = nextEnabled,
                        seekEnabled = seekEnabled,
                        seekBack = seekBack,
                        skipBackOnResume = skipBackOnResume,
                        seekForward = seekForward,
                        onPlaybackActionClick = onPlaybackActionClick,
                        onClickPlaybackDialogType = onClickPlaybackDialogType,
                        onSeekBarChange = {
                            onSeekBarChange(it)
                            seekProgressMs = it
                        },
                        currentSegment = currentSegment,
                        onChangeState = onChangeState,
                        modifier =
                            Modifier
                                .padding(bottom = 8.dp)
                                .onGloballyPositioned {
                                    controllerHeight = with(density) { it.size.height.toDp() }
                                },
                        seekBarInteractionSource = seekBarInteractionSource,
                    )
                }

                OverlayViewState.CHAPTERS -> {
                    if (chapters.isNotEmpty()) {
                        ChapterRowOverlay(
                            player = player,
                            controllerViewState = controllerViewState,
                            chapters = chapters,
                            hasNext = nextEnabled,
                            onChangeState = onChangeState,
                            modifier =
                                Modifier
                                    .padding(horizontal = 8.dp)
                                    .fillMaxWidth(),
                        )
                    }
                }

                OverlayViewState.QUEUE -> {
                    if (nextEnabled) {
                        QueueRowOverlay(
                            queue = queue,
                            controllerViewState = controllerViewState,
                            nextState =
                                remember(chapters) {
                                    if (chapters.isNotEmpty()) {
                                        OverlayViewState.CHAPTERS
                                    } else {
                                        OverlayViewState.CONTROLLER
                                    }
                                },
                            onChangeState = onChangeState,
                            onClickPlaylist = onClickPlaylist,
                            modifier =
                                Modifier
                                    .padding(8.dp)
                                    .fillMaxWidth(),
                        )
                    }
                }
            }
        }

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            // Trickplay
            AnimatedVisibility(
                visible = controllerViewState.controlsVisible && seekProgressPercent >= 0 && seekBarFocused,
                enter =
                    expandVertically(
                        spring(
                            stiffness = Spring.StiffnessMedium,
                            visibilityThreshold = IntSize.VisibilityThreshold,
                        ),
                    ) + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth(.95f),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier =
                            Modifier
                                .align(Alignment.BottomStart)
                                .offsetByPercent(
                                    xPercentage = seekProgressPercent.coerceIn(0f, 1f),
                                ).padding(bottom = controllerHeight - titleHeight - subtitleHeight),
                    ) {
                        TrickplayPreview(
                            seekProgressMs = seekProgressMs,
                            trickplayInfo = trickplayInfo,
                            trickplayUrlFor = trickplayUrlFor,
                        )
                    }
                }
            }
        }

        // Top
        val logoImageUrl = LocalImageUrlService.current.rememberImageUrl(item, ImageType.LOGO)
        AnimatedVisibility(
            visible = !showDebugInfo && logoImageUrl.isNotNullOrBlank() && controllerViewState.controlsVisible,
            enter = slideIn { IntOffset(x = -it.width / 2, y = -it.height / 2) } + fadeIn(),
            exit = slideOut { IntOffset(x = -it.width / 2, y = -it.height / 2) } + fadeOut(),
            modifier =
                Modifier
                    .align(Alignment.TopStart),
        ) {
            AsyncImage(
                model = logoImageUrl,
                contentDescription = "Logo",
                alignment = Alignment.TopStart,
                modifier =
                    Modifier
                        .size(width = 240.dp, height = 120.dp)
                        .padding(16.dp),
            )
        }
        AnimatedVisibility(
            visible = controllerViewState.controlsVisible && !showDebugInfo && showClock,
            enter = slideIn { IntOffset(x = it.width / 2, y = -it.height / 2) } + fadeIn(),
            exit = slideOut { IntOffset(x = it.width / 2, y = -it.height / 2) } + fadeOut(),
            modifier =
                Modifier
                    .align(Alignment.TopEnd),
        ) {
            Box { TimeDisplay() }
        }

        // Debug overlay
        AnimatedVisibility(
            visible = showDebugInfo && controllerViewState.controlsVisible,
            enter = slideInVertically() + fadeIn(),
            exit = slideOutVertically() + fadeOut(),
            modifier =
                Modifier
                    .align(Alignment.TopStart),
        ) {
            val configuration = LocalConfiguration.current
            val height =
                remember(
                    configuration,
                    controllerHeight,
                ) { configuration.screenHeightDp.dp - controllerHeight }
            PlaybackDebugOverlay(
                analyticsState = analyticsState,
                currentPlayback = currentPlayback,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .heightIn(max = height)
                        .padding(bottom = 16.dp)
                        .background(AppColors.TransparentBlack50)
                        .padding(8.dp)
                        .onFocusChanged {
                            if (it.hasFocus) {
                                // If Debug overlay gains focus, do not hide the controls
                                controllerViewState.pulseControls(Long.MAX_VALUE)
                            } else {
                                controllerViewState.pulseControls()
                            }
                        },
            )
        }
    }
}

@Composable
private fun rememberHdrVideoTrack(player: Player): Boolean {
    var hdr by remember(player) { mutableStateOf(player.hasSelectedHdrVideoTrack()) }
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (events.contains(Player.EVENT_TRACKS_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                        hdr = player.hasSelectedHdrVideoTrack()
                    }
                }
            }
        player.addListener(listener)
        hdr = player.hasSelectedHdrVideoTrack()
        onDispose { player.removeListener(listener) }
    }
    return hdr
}

private fun Player.hasSelectedHdrVideoTrack(): Boolean =
    currentTracks.groups.any { group ->
        group.type == C.TRACK_TYPE_VIDEO &&
            (0 until group.length).any { index ->
                if (!group.isTrackSelected(index)) {
                    false
                } else {
                    val format = group.getTrackFormat(index)
                    val transfer = format.colorInfo?.colorTransfer
                    format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
                        format.codecs?.startsWith("dvhe.", ignoreCase = true) == true ||
                        format.codecs?.startsWith("dvh1.", ignoreCase = true) == true ||
                        transfer == C.COLOR_TRANSFER_ST2084 ||
                        transfer == C.COLOR_TRANSFER_HLG
                }
            }
    }

// A Dolby Vision direct-play decoder can expose the HEVC base layer as its track format.
private fun CurrentPlayback?.hasOriginalDolbyVision(): Boolean {
    if (this == null || (playMethod != PlayMethod.DIRECT_PLAY && playMethod != PlayMethod.DIRECT_STREAM)) {
        return false
    }
    val range = mediaSourceInfo.mediaStreams
        ?.firstOrNull { it.type == MediaStreamType.VIDEO }
        ?.videoRangeType
    return range != VideoRangeType.DOVI_INVALID && range?.name?.startsWith("DOVI") == true
}

private fun Modifier.dimPlaybackControls(): Modifier =
    drawWithCache {
        val matrix = ColorMatrix().apply { setToScale(0.65f, 0.65f, 0.65f, 1f) }
        val paint = Paint().apply { colorFilter = ColorFilter.colorMatrix(matrix) }
        val bounds = Rect(0f, 0f, size.width, size.height)
        onDrawWithContent {
            drawIntoCanvas { canvas ->
                canvas.saveLayer(bounds, paint)
                try {
                    drawContent()
                } finally {
                    canvas.restore()
                }
            }
        }
    }

/**
 * The view state of the overlay
 */
enum class OverlayViewState {
    HIDDEN,
    CONTROLLER,
    CHAPTERS,
    QUEUE,
}


@Composable
private fun PlaybackModeBadges(playback: CurrentPlayback, player: Player) {
    val view = LocalView.current
    val sourceVideo = playback.mediaSourceInfo.mediaStreams.orEmpty().firstOrNull { it.type == MediaStreamType.VIDEO }
    val copiedVideo = playback.playMethod == PlayMethod.DIRECT_PLAY || playback.transcodeInfo?.isVideoDirect == true
    val sourceFps = if (copiedVideo) {
        sourceVideo?.averageFrameRate?.takeIf { it > 0f } ?: sourceVideo?.realFrameRate?.takeIf { it > 0f }
    } else {
        null
    }
    val rates by produceState("— fps → — Hz", player, view, sourceFps) {
        val format = DecimalFormat("0.###")
        while (isActive) {
            val fps = (player as? ExoPlayer)?.videoFormat?.frameRate?.takeIf { it > 0f }
                ?: player.currentTracks.groups.firstNotNullOfOrNull { group ->
                    if (group.type == C.TRACK_TYPE_VIDEO) {
                        (0 until group.length).firstNotNullOfOrNull { index ->
                            group.getTrackFormat(index).frameRate.takeIf { group.isTrackSelected(index) && it > 0f }
                        }
                    } else {
                        null
                    }
                } ?: sourceFps
            val hz = view.display?.mode?.refreshRate
            value = "${fps?.let { format.format(it) } ?: "—"} fps → ${hz?.let { format.format(it) } ?: "—"} Hz"
            delay(1000)
        }
    }
    val info = playback.transcodeInfo
    val directPlay = playback.playMethod == PlayMethod.DIRECT_PLAY
    val directStream = playback.playMethod == PlayMethod.DIRECT_STREAM
    val video = when {
        directPlay -> R.string.osd_mode_direct_play
        info?.isVideoDirect == true -> R.string.osd_mode_copy
        info?.isVideoDirect == false -> R.string.osd_mode_transcode
        directStream -> R.string.osd_mode_remux
        else -> R.string.osd_mode_pending
    }
    val audio = when {
        directPlay -> R.string.osd_mode_direct_play
        info?.isAudioDirect == true -> R.string.osd_mode_copy
        info?.isAudioDirect == false -> R.string.osd_mode_transcode
        else -> R.string.osd_mode_pending
    }

    Column(
        modifier = Modifier.padding(end = 6.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        val shape = RoundedCornerShape(6.dp)
        val badge = Modifier
            .background(AppColors.TransparentBlack50, shape)
            .padding(horizontal = 4.dp)
        Text(rates, modifier = badge, style = MaterialTheme.typography.labelSmall, color = Color.White)
        Text(
            text = stringResource(R.string.osd_video_mode, stringResource(video)),
            modifier = badge,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
        )
        Text(
            text = stringResource(R.string.osd_audio_mode, stringResource(audio)),
            modifier = badge,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
        )
    }
}
