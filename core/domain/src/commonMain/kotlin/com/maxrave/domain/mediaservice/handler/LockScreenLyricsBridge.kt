package com.maxrave.domain.mediaservice.handler

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LockScreenLyric(
    val videoId: String,
    val line: String,
)

enum class LockScreenLyricsMode(
    val prefValue: String,
) {
    /** Active synced lyric line replaces the subtitle/title on the bottom lock screen card. */
    SUBTITLE("subtitle"),

    /** Active synced lyric line is rendered in place of the album cover; bottom keeps song title & artist. */
    ARTWORK("artwork"),

    /** Keep normal album cover and normal song title & artist. */
    OFF("off"),
    ;

    companion object {
        fun fromPref(value: String?): LockScreenLyricsMode = entries.firstOrNull { it.prefValue == value } ?: SUBTITLE
    }
}

/**
 * Carries the single currently active synced lyric line and display mode from the player/ViewModel
 * to Android's `SimpleMediaService` so the phone lock screen media card shows live lyrics either
 * in the subtitle slot or rendered in place of the album artwork without interrupting playback.
 */
object LockScreenLyricsBridge {
    const val PREF_KEY = "lock_screen_lyrics_mode"

    private val _current = MutableStateFlow<LockScreenLyric?>(null)
    val current: StateFlow<LockScreenLyric?> = _current.asStateFlow()

    private val _mode = MutableStateFlow(LockScreenLyricsMode.SUBTITLE)
    val mode: StateFlow<LockScreenLyricsMode> = _mode.asStateFlow()

    fun setMode(mode: LockScreenLyricsMode) {
        if (_mode.value != mode) {
            _mode.value = mode
        }
    }

    fun update(
        videoId: String,
        line: String?,
    ) {
        val cleaned = line?.trim()?.takeIf { it.isNotEmpty() }
        val next = if (videoId.isNotBlank() && cleaned != null) LockScreenLyric(videoId, cleaned) else null
        if (_current.value != next) {
            _current.value = next
        }
    }

    fun clear() {
        if (_current.value != null) {
            _current.value = null
        }
    }
}
