package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

@Composable
actual fun VoiceSearchActionButton(onResult: (String) -> Unit) {
    // Desktop JVM has no system speech recognizer intent.
}
