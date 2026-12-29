package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

const val LAN_HANDOFF_PIN_PREF_KEY = "lan_handoff_pin"

/**
 * Discovered SimpMusic device on the same local Wi-Fi network that can receive playback handoff,
 * remote queue edits, remote volume changes, and share what it is currently playing.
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
    val volumePercent: Int = -1,
    val pinRequired: Boolean = false,
)

data class LanQueueItem(
    val index: Int,
    val videoId: String,
    val title: String,
    val artist: String,
    val isCurrent: Boolean,
)

data class LanQueueSnapshot(
    val currentIndex: Int,
    val items: List<LanQueueItem>,
    val volumePercent: Int,
    val pinRequired: Boolean = false,
)

enum class LanControlAction {
    PLAY_PAUSE,
    NEXT,
    PREVIOUS,
}

/** Updates the optional LAN control PIN enforced by this device's HTTP server (blank disables PIN). */
expect fun setLocalLanHandoffPin(pin: String)

/** Stores the PIN entered by the user for controlling a specific remote [deviceId]. */
expect fun setSavedLanPeerPin(
    deviceId: String,
    pin: String,
)

/** Returns the saved PIN for a remote [deviceId], or empty string if none. */
expect fun getSavedLanPeerPin(deviceId: String): String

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

/** Sets the remote device volume (`0..100`). */
expect suspend fun setLanDeviceVolume(
    device: LanHandoffDevice,
    percent: Int,
): Boolean

/** Fetches the current queue snapshot and volume level from [device]. */
expect suspend fun fetchLanDeviceQueue(device: LanHandoffDevice): LanQueueSnapshot?

/** Edits the remote device's queue: `action` is `"remove"`, `"move"`, or `"play"`. */
expect suspend fun mutateLanDeviceQueue(
    device: LanHandoffDevice,
    action: String,
    index: Int,
    videoId: String = "",
    toIndex: Int = -1,
): Boolean
