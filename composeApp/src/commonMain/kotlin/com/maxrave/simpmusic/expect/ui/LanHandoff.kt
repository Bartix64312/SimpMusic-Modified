package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

/**
 * Discovered SimpMusic device on the same local Wi-Fi network that can receive playback handoff
 * and share what it is currently playing.
 */
data class LanHandoffDevice(
    val id: String,
    val name: String,
    val kind: String, // "tv" | "phone" | "desktop"
    val ip: String,
    val port: Int,
    val nowPlayingVideoId: String = "",
    val nowPlayingTitle: String = "",
    val nowPlayingArtist: String = "",
    val nowPlayingIsPlaying: Boolean = false,
    val nowPlayingPositionMs: Long = 0L,
    val nowPlayingDurationMs: Long = 0L,
)

enum class LanControlAction {
    PLAY_PAUSE,
    NEXT,
    PREVIOUS,
}

/** Starts the local LAN handoff HTTP server, live state publisher, and multicast discovery responder (idempotent). */
@Composable
expect fun LanHandoffHostEffect(
    onPlayVideo: (videoId: String, positionMs: Long) -> Unit = { _, _ -> },
    onQueueTrack: (videoId: String, title: String, artist: String, thumbnail: String, durationSeconds: Int) -> Unit = { _, _, _, _, _ -> },
)

/** Discovers other SimpMusic devices on the same Wi-Fi (including what they are playing) while [discover] is true. */
@Composable
expect fun rememberLanHandoffDevices(discover: Boolean): List<LanHandoffDevice>

/** Sends playback of [videoId] (starting at [positionMs]) to [device] so it opens in SimpMusic. */
expect suspend fun sendPlaybackToLanDevice(
    device: LanHandoffDevice,
    videoId: String,
    title: String,
    artist: String,
    positionMs: Long,
): Boolean

/** Adds [videoId] to the Spotify-style FIFO queue on [device] without interrupting what is currently playing there. */
expect suspend fun sendQueueToLanDevice(
    device: LanHandoffDevice,
    videoId: String,
    title: String,
    artist: String,
    thumbnail: String = "",
    durationSeconds: Int = 0,
): Boolean

/** Sends a playback control command (`PLAY_PAUSE`, `NEXT`, `PREVIOUS`) to [device]. */
expect suspend fun sendControlToLanDevice(
    device: LanHandoffDevice,
    action: LanControlAction,
): Boolean
