package com.maxrave.simpmusic.ui.theme

import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TvFocusPreset(
    val id: String,
    val label: String,
    val previewColor: Color?,
)

/**
 * Shared preference holder for the Android TV / D-pad tile focus highlight color.
 * Default is Apple TV pure white (`#FFFFFF`); users can pick a custom accent or follow the app theme.
 */
object TvFocusColorPrefs {
    const val KEY = "tv_focus_color_preset"
    const val PRESET_WHITE = "white"
    const val PRESET_CYAN = "cyan"
    const val PRESET_PINK = "pink"
    const val PRESET_GREEN = "green"
    const val PRESET_AMBER = "amber"
    const val PRESET_VIOLET = "violet"
    const val PRESET_THEME = "theme"

    val presets =
        listOf(
            TvFocusPreset(PRESET_PINK, "Pink (#FF4081)", Color(0xFFFF4081)),
            TvFocusPreset(PRESET_WHITE, "Apple TV (White)", Color(0xFFFFFFFF)),
            TvFocusPreset(PRESET_CYAN, "Ice Cyan", Color(0xFF00E5FF)),
            TvFocusPreset(PRESET_GREEN, "Spotify Mint", Color(0xFF00E676)),
            TvFocusPreset(PRESET_AMBER, "Amber Gold", Color(0xFFFFC107)),
            TvFocusPreset(PRESET_VIOLET, "Electric Violet", Color(0xFFA855F7)),
            TvFocusPreset(PRESET_THEME, "Follow theme color", null),
        )

    private val _preset = MutableStateFlow(PRESET_PINK)
    val preset: StateFlow<String> = _preset.asStateFlow()

    fun init(stored: String?) {
        if (!stored.isNullOrBlank() && presets.any { it.id == stored }) {
            _preset.value = stored
        }
    }

    fun setPreset(value: String) {
        if (presets.any { it.id == value }) {
            _preset.value = value
        }
    }

    fun labelFor(presetId: String): String =
        presets.firstOrNull { it.id == presetId }?.label ?: presets.first().label

    fun resolveColor(
        presetId: String,
        themeAccent: Color,
    ): Color =
        when (presetId) {
            PRESET_WHITE -> Color(0xFFFFFFFF)
            PRESET_CYAN -> Color(0xFF00E5FF)
            PRESET_GREEN -> Color(0xFF00E676)
            PRESET_AMBER -> Color(0xFFFFC107)
            PRESET_VIOLET -> Color(0xFFA855F7)
            PRESET_THEME -> themeAccent
            else -> Color(0xFFFF4081)
        }
}
