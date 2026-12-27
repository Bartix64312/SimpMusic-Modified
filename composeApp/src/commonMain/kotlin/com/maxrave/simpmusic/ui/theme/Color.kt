package com.maxrave.simpmusic.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color

// ===== Brand =====

/**
 * Brand seed color. The whole Material 3 ColorScheme is generated from this
 * color at runtime — see [AppTheme].
 */
val seed = Color(0xFF8ECAE6)

// ===== Semantic colors (not derivable from the color scheme) =====

/** Primary accent requested for D-pad/keyboard focus, likes, active lyric line, and highlights. */
val accentPink = Color(0xFFFF4081)

/** Secondary accent shade for subtle layered states where a second pink tone is needed. */
val accentPinkSecondary = Color(0xFFEC4899)

/** Liked/favorite state (heart buttons, favorite tiles). */
val favoriteColor = accentPink

/** Default D-pad / remote / keyboard focus highlight color (`#FF4081`). */
val tvFocusColor = accentPink

/** Soft outer glow & frosted tint for D-pad focused elements on dark backgrounds. */
val tvFocusGlowColor = Color(0x66FF4081)
val tvFocusTintColor = Color(0x22FF4081)

/** Currently playing lyric line. */
val lyricActiveColor = accentPink

val shimmerBackground = Color(0x7E383737)
val shimmerLine = Color(0xFF4D4848)

// Light-theme counterparts of the shimmer tokens.
val shimmerBackgroundLight = Color(0x7EDCD8D8)
val shimmerLineLight = Color(0xFFCFC8C8)

val overlay = Color(0x32242424)
val blackMoreOverlay = Color(0x8f242424)

// ===== Desktop shell =====
// Spotify-style layering for the desktop window: the window itself takes the extreme, panels
// step one shade back towards the middle so they read as raised. The light panel is not here —
// it comes from colorScheme.surfaceContainer, which already sits at the right distance.

val desktopWindowDark = Color(0xFF000000)
val desktopWindowLight = Color(0xFFFFFFFF)
// Under the AMOLED theme the panels go pure black with the window, like every other page.
val desktopPanelDark: Color
    @Composable @ReadOnlyComposable
    get() = if (LocalIsAmoled.current) Color.Black else Color(0xFF121212)

// ===== Legacy — do not add new usages =====

/**
 * Old M3 primary (lavender). Kept only for the SettingScreen storage bar,
 * which stays untouched by owner's decision.
 */
@Deprecated("Legacy storage bar color only — use MaterialTheme.colorScheme.primary in new code")
val md_theme_dark_primary = Color(0xFFB2C5FF)
