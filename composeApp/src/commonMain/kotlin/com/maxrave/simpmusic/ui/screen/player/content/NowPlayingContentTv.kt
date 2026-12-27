package com.maxrave.simpmusic.ui.screen.player.content

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.streams.TimeLine
import com.maxrave.domain.mediaservice.handler.RepeatState
import com.maxrave.domain.utils.connectArtists
import com.maxrave.simpmusic.extension.LeftToRight
import com.maxrave.simpmusic.extension.formatDuration
import com.maxrave.simpmusic.extension.lengthLabel
import com.maxrave.simpmusic.ui.component.HeartCheckBox
import com.maxrave.simpmusic.ui.component.ValueSlider
import com.maxrave.simpmusic.ui.component.tvFocusRing
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.FastForward
import com.maxrave.simpmusic.ui.icon.FastRewind
import com.maxrave.simpmusic.ui.icon.GraphicEq
import com.maxrave.simpmusic.ui.icon.Info
import com.maxrave.simpmusic.ui.icon.Lyrics
import com.maxrave.simpmusic.ui.icon.MoreVert
import com.maxrave.simpmusic.ui.icon.Pause
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.QueueMusic
import com.maxrave.simpmusic.ui.icon.Repeat
import com.maxrave.simpmusic.ui.icon.RepeatOne
import com.maxrave.simpmusic.ui.icon.Shuffle
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.SkipNext
import com.maxrave.simpmusic.ui.icon.SkipPrevious
import com.maxrave.simpmusic.ui.theme.LocalTvFocusColor
import com.maxrave.simpmusic.ui.theme.seed
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.UIEvent
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.lyrics
import simpmusic.composeapp.generated.resources.now_playing
import simpmusic.composeapp.generated.resources.queue

private const val TV_PLAYER_SEEK_STEP_MS = 10_000L

private fun seekTvByDelta(
    timeline: TimeLine,
    deltaMs: Long,
    onUIEvent: (UIEvent) -> Unit,
) {
    if (timeline.total <= 0L) return
    val targetMs = (timeline.current + deltaMs).coerceIn(0L, timeline.total)
    val percent = (targetMs.toFloat() * 100f / timeline.total.toFloat()).coerceIn(0f, 100f)
    onUIEvent(UIEvent.UpdateProgress(percent))
}

private fun formatTrackDuration(track: Track): String? {
    val raw = track.duration?.takeIf { it.isNotBlank() }
    if (raw != null) return raw
    val seconds = track.durationSeconds?.takeIf { it > 0 } ?: return null
    val mins = seconds / 60
    val secs = seconds % 60
    return "$mins:${secs.toString().padStart(2, '0')}"
}

/**
 * Full-screen 16:9 Android TV Now Playing screen in Apple TV style with a Spotify-style queue:
 * - Dynamic artwork-tinted dark backdrop spanning the entire TV screen edge-to-edge
 * - Focus/accent color follows [LocalTvFocusColor] (Apple TV crisp white `#FFFFFF` by default,
 *   or the user's Custom/Wallpaper theme color when enabled in Settings)
 * - Spotify-style Queue: pinned "Now Playing" card at the top, followed strictly by upcoming tracks
 *   with crisp artwork, title, artist, and right-aligned duration
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingContentTv(
    state: NowPlayingContentState,
    actions: NowPlayingContentActions,
) {
    val focusColor = LocalTvFocusColor.current
    var showQueue by remember { mutableStateOf(false) }
    val playPauseFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { playPauseFocus.requestFocus() }
    }

    val accentColor by animateColorAsState(
        targetValue = state.startColor.value.takeIf { it != Color.Black } ?: Color(0xFF1F2229),
        animationSpec = tween(durationMillis = 800),
        label = "tvPlayerAccent",
    )

    val timeline = state.timelineState
    val controller = state.controllerState
    val sliderFraction =
        if (timeline.total > 0L) {
            (timeline.current.toFloat() / timeline.total.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    val currentIndex = state.currentOrderIndex
    val currentTrack = state.artworkQueue.getOrNull(currentIndex)
    val upcomingStartIndex = (currentIndex + 1).coerceAtLeast(0)
    val upcomingTracks =
        if (upcomingStartIndex < state.artworkQueue.size) {
            state.artworkQueue.subList(upcomingStartIndex, state.artworkQueue.size)
        } else {
            emptyList()
        }
    val nextTrack = upcomingTracks.firstOrNull()

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.MediaPlayPause -> {
                                actions.onUIEvent(UIEvent.PlayPause)
                                true
                            }

                            Key.MediaPlay -> {
                                if (!controller.isPlaying) actions.onUIEvent(UIEvent.PlayPause)
                                true
                            }

                            Key.MediaPause -> {
                                if (controller.isPlaying) actions.onUIEvent(UIEvent.PlayPause)
                                true
                            }

                            Key.MediaRewind -> {
                                seekTvByDelta(timeline, -TV_PLAYER_SEEK_STEP_MS, actions.onUIEvent)
                                true
                            }

                            Key.MediaFastForward -> {
                                seekTvByDelta(timeline, TV_PLAYER_SEEK_STEP_MS, actions.onUIEvent)
                                true
                            }

                            else -> false
                        }
                    } else {
                        false
                    }
                },
    ) {
        AppleMusicArtworkBackdrop(
            state = state,
            actions = actions,
            seedColor = if (accentColor == Color(0xFF1F2229)) seed else accentColor,
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.22f)),
        )
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 48.dp, vertical = 24.dp),
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = actions.onDismiss,
                    modifier =
                        Modifier
                            .size(44.dp)
                            .tvFocusRing(shape = CircleShape),
                ) {
                    Icon(
                        imageVector = SimpIcons.ArrowBackIosNew,
                        contentDescription = "Back",
                        tint = Color.White,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.screenData.playlistName.ifBlank { "SimpMusic" },
                        style = typo().labelLarge,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HeartCheckBox(
                    checked = controller.isLiked,
                    size = 30,
                ) {
                    actions.onUIEvent(UIEvent.ToggleLike)
                }
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = actions.onShowMoreSheet,
                    modifier =
                        Modifier
                            .size(44.dp)
                            .tvFocusRing(shape = CircleShape),
                ) {
                    Icon(
                        imageVector = SimpIcons.MoreVert,
                        contentDescription = "More",
                        tint = Color.White,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // Main two-column area
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: large square artwork
                Box(
                    modifier =
                        Modifier
                            .fillMaxHeight(0.9f)
                            .aspectRatio(1f)
                            .shadow(24.dp, RoundedCornerShape(20.dp))
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    state.screenData.thumbnailURL?.let { url ->
                        AsyncImage(
                            model =
                                ImageRequest
                                    .Builder(LocalPlatformContext.current)
                                    .data(url)
                                    .crossfade(400)
                                    .build(),
                            contentDescription = state.screenData.nowPlayingTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Spacer(Modifier.width(48.dp))

                // Right: title, artist, action pills, Spotify-style queue / next-up card
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    verticalArrangement = if (showQueue) Arrangement.Top else Arrangement.Center,
                ) {
                    if (!showQueue) {
                        Text(
                            text = state.screenData.nowPlayingTitle,
                            style =
                                typo().headlineLarge.copy(
                                    fontSize = 36.sp,
                                    lineHeight = 42.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = state.screenData.artistName,
                            style = typo().titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Medium),
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(24.dp))
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        FilledTonalButton(
                            onClick = { actions.onShowFullscreenLyrics() },
                            colors =
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor =
                                        if (state.screenData.lyricsData != null) {
                                            focusColor.copy(alpha = 0.20f)
                                        } else {
                                            Color.White.copy(alpha = 0.12f)
                                        },
                                    contentColor = Color.White,
                                ),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                            modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(28.dp)),
                        ) {
                            Icon(SimpIcons.Lyrics, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = stringResource(Res.string.lyrics),
                                style = typo().labelLarge,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }

                        FilledTonalButton(
                            onClick = { showQueue = !showQueue },
                            colors =
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor =
                                        if (showQueue) {
                                            focusColor
                                        } else {
                                            Color.White.copy(alpha = 0.12f)
                                        },
                                    contentColor = if (showQueue) Color(0xFF101012) else Color.White,
                                ),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                            modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(28.dp)),
                        ) {
                            Icon(SimpIcons.QueueMusic, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = stringResource(Res.string.queue),
                                style = typo().labelLarge,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }

                        FilledTonalButton(
                            onClick = { actions.onShowInfo() },
                            colors =
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = Color.White.copy(alpha = 0.12f),
                                    contentColor = Color.White,
                                ),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                            modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(28.dp)),
                        ) {
                            Icon(SimpIcons.Info, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                    }

                    Spacer(Modifier.height(22.dp))

                    if (showQueue) {
                        // Spotify-style Queue: pinned "Now Playing" + strictly upcoming tracks below
                        LazyColumn(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (currentTrack != null) {
                                item(key = "now_playing_header") {
                                    Text(
                                        text = stringResource(Res.string.now_playing),
                                        style = typo().labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White.copy(alpha = 0.9f),
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                }
                                item(key = "now_playing_track") {
                                    SpotifyQueueRow(
                                        track = currentTrack,
                                        isCurrent = true,
                                        accentColor = focusColor,
                                        onClick = { showQueue = false },
                                    )
                                    Spacer(Modifier.height(14.dp))
                                }
                            }
                            if (upcomingTracks.isNotEmpty()) {
                                item(key = "up_next_header") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = stringResource(Res.string.queue),
                                            style = typo().labelMedium.copy(fontWeight = FontWeight.Bold),
                                            color = Color.White.copy(alpha = 0.9f),
                                        )
                                        Text(
                                            text = "${upcomingTracks.size}",
                                            style = typo().bodySmall,
                                            color = Color.White.copy(alpha = 0.55f),
                                        )
                                    }
                                }
                                itemsIndexed(
                                    items = upcomingTracks,
                                    key = { idx, t -> "up_${upcomingStartIndex + idx}_${t.videoId}" },
                                ) { offset, track ->
                                    val absoluteIndex = upcomingStartIndex + offset
                                    SpotifyQueueRow(
                                        track = track,
                                        isCurrent = false,
                                        accentColor = focusColor,
                                        onClick = { actions.onSeekToQueueIndex(absoluteIndex) },
                                    )
                                }
                            }
                        }
                    } else if (nextTrack != null) {
                        Text(
                            text = stringResource(Res.string.queue),
                            style = typo().labelMedium,
                            color = Color.White.copy(alpha = 0.60f),
                        )
                        Spacer(Modifier.height(8.dp))
                        SpotifyQueueRow(
                            track = nextTrack,
                            isCurrent = false,
                            accentColor = focusColor,
                            onClick = { actions.onSeekToQueueIndex(upcomingStartIndex) },
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Bottom full-width seek bar & transport controls
            LeftToRight {
                Column(modifier = Modifier.fillMaxWidth()) {
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                        ValueSlider(
                            value = sliderFraction,
                            onValueChange = { fraction ->
                                actions.onUIEvent(UIEvent.UpdateProgress((fraction * 100f).coerceIn(0f, 100f)))
                            },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .tvFocusRing(shape = RoundedCornerShape(10.dp))
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown) {
                                            when (event.key) {
                                                Key.DirectionLeft -> {
                                                    seekTvByDelta(timeline, -TV_PLAYER_SEEK_STEP_MS, actions.onUIEvent)
                                                    true
                                                }

                                                Key.DirectionRight -> {
                                                    seekTvByDelta(timeline, TV_PLAYER_SEEK_STEP_MS, actions.onUIEvent)
                                                    true
                                                }

                                                Key.DirectionCenter,
                                                Key.Enter,
                                                -> {
                                                    actions.onUIEvent(UIEvent.PlayPause)
                                                    true
                                                }

                                                else -> false
                                            }
                                        } else {
                                            false
                                        }
                                    },
                            track = { sliderState ->
                                SliderDefaults.Track(
                                    modifier = Modifier.height(6.dp),
                                    enabled = true,
                                    sliderState = sliderState,
                                    colors =
                                        SliderDefaults.colors().copy(
                                            thumbColor = focusColor,
                                            activeTrackColor = focusColor,
                                            inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                                        ),
                                    thumbTrackGapSize = 0.dp,
                                    drawTick = { _, _ -> },
                                    drawStopIndicator = null,
                                )
                            },
                            thumb = {
                                SliderDefaults.Thumb(
                                    modifier = Modifier.size(16.dp),
                                    thumbSize = DpSize(16.dp, 16.dp),
                                    interactionSource = remember { MutableInteractionSource() },
                                    colors =
                                        SliderDefaults.colors().copy(
                                            thumbColor = Color.White,
                                            activeTrackColor = focusColor,
                                            inactiveTrackColor = Color.Transparent,
                                        ),
                                    enabled = true,
                                )
                            },
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (timeline.isLive) "" else formatDuration(timeline.current),
                            style = typo().bodyMedium,
                            color = Color.White.copy(alpha = 0.8f),
                        )
                        Text(
                            text = timeline.lengthLabel(),
                            style = typo().bodyMedium,
                            color = Color.White.copy(alpha = 0.8f),
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { actions.onUIEvent(UIEvent.Shuffle) },
                            modifier = Modifier.size(48.dp).tvFocusRing(shape = CircleShape),
                        ) {
                            Icon(
                                imageVector = SimpIcons.Shuffle,
                                contentDescription = "Shuffle",
                                tint = if (controller.isShuffle) focusColor else Color.White.copy(alpha = 0.65f),
                                modifier = Modifier.size(28.dp),
                            )
                        }

                        IconButton(
                            onClick = { actions.onUIEvent(UIEvent.Previous) },
                            enabled = controller.isPreviousAvailable,
                            modifier = Modifier.size(52.dp).tvFocusRing(shape = CircleShape),
                        ) {
                            Icon(
                                imageVector = SimpIcons.SkipPrevious,
                                contentDescription = "Previous",
                                tint = if (controller.isPreviousAvailable) Color.White else Color.White.copy(alpha = 0.35f),
                                modifier = Modifier.size(34.dp),
                            )
                        }

                        Column(
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .tvFocusRing(shape = RoundedCornerShape(14.dp))
                                    .clickable { seekTvByDelta(timeline, -TV_PLAYER_SEEK_STEP_MS, actions.onUIEvent) }
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = SimpIcons.FastRewind,
                                contentDescription = "Rewind 10s",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                            Text("-10s", style = typo().bodySmall.copy(fontWeight = FontWeight.SemiBold), color = Color.White.copy(alpha = 0.85f))
                        }

                        FilledIconButton(
                            onClick = { actions.onUIEvent(UIEvent.PlayPause) },
                            colors =
                                IconButtonDefaults.filledIconButtonColors(
                                    containerColor = Color.White,
                                    contentColor = Color.Black,
                                ),
                            modifier =
                                Modifier
                                    .size(72.dp)
                                    .focusRequester(playPauseFocus)
                                    .tvFocusRing(shape = CircleShape, ringWidth = 3.5.dp),
                        ) {
                            Icon(
                                imageVector = if (controller.isPlaying) SimpIcons.Pause else SimpIcons.PlayArrow,
                                contentDescription = if (controller.isPlaying) "Pause" else "Play",
                                modifier = Modifier.size(40.dp),
                            )
                        }

                        Column(
                            modifier =
                                Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .tvFocusRing(shape = RoundedCornerShape(14.dp))
                                    .clickable { seekTvByDelta(timeline, TV_PLAYER_SEEK_STEP_MS, actions.onUIEvent) }
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = SimpIcons.FastForward,
                                contentDescription = "Forward 10s",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                            Text("+10s", style = typo().bodySmall.copy(fontWeight = FontWeight.SemiBold), color = Color.White.copy(alpha = 0.85f))
                        }

                        IconButton(
                            onClick = { actions.onUIEvent(UIEvent.Next) },
                            enabled = controller.isNextAvailable,
                            modifier = Modifier.size(52.dp).tvFocusRing(shape = CircleShape),
                        ) {
                            Icon(
                                imageVector = SimpIcons.SkipNext,
                                contentDescription = "Next",
                                tint = if (controller.isNextAvailable) Color.White else Color.White.copy(alpha = 0.35f),
                                modifier = Modifier.size(34.dp),
                            )
                        }

                        IconButton(
                            onClick = { actions.onUIEvent(UIEvent.Repeat) },
                            modifier = Modifier.size(48.dp).tvFocusRing(shape = CircleShape),
                        ) {
                            Icon(
                                imageVector = if (controller.repeatState == RepeatState.One) SimpIcons.RepeatOne else SimpIcons.Repeat,
                                contentDescription = "Repeat",
                                tint = if (controller.repeatState == RepeatState.None) Color.White.copy(alpha = 0.65f) else focusColor,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Spotify-style queue row: crisp cover thumbnail, title, artist, active EQ icon, and duration. */
@Composable
private fun SpotifyQueueRow(
    track: Track,
    isCurrent: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val durationLabel = remember(track.duration, track.durationSeconds) { formatTrackDuration(track) }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (isCurrent) {
                        Color.White.copy(alpha = 0.14f)
                    } else {
                        Color.White.copy(alpha = 0.06f)
                    },
                )
                .border(
                    width = if (isCurrent) 1.dp else 0.dp,
                    color = if (isCurrent) accentColor.copy(alpha = 0.7f) else Color.Transparent,
                    shape = RoundedCornerShape(12.dp),
                )
                .tvFocusRing(shape = RoundedCornerShape(12.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            track.thumbnails?.lastOrNull()?.url?.let { url ->
                AsyncImage(
                    model =
                        ImageRequest
                            .Builder(LocalPlatformContext.current)
                            .data(url)
                            .crossfade(250)
                            .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (isCurrent) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SimpIcons.GraphicEq,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style =
                    typo().titleSmall.copy(
                        fontSize = 15.sp,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    ),
                color = if (isCurrent) accentColor else Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = track.artists?.map { it.name }?.connectArtists().orEmpty(),
                style = typo().bodySmall.copy(fontSize = 13.sp),
                color = Color.White.copy(alpha = 0.68f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (durationLabel != null) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = durationLabel,
                style = typo().bodySmall.copy(fontSize = 13.sp),
                color = Color.White.copy(alpha = 0.60f),
                maxLines = 1,
            )
        }
    }
}
