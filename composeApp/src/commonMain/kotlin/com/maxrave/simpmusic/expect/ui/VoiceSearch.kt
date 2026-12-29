package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

/**
 * Launches system speech recognition (e.g. Android TV remote microphone) and delivers the
 * recognized query to [onResult]. Returns a no-op stub on platforms without voice search.
 */
@Composable
expect fun VoiceSearchActionButton(
    onResult: (String) -> Unit,
)
