package com.maxrave.simpmusic.expect.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CancellationException

@Composable
internal actual fun PlatformBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) {
    PredictiveBackHandler(enabled = enabled) { progress ->
        try {
            progress.collect { }
            onBack()
        } catch (_: CancellationException) {
            // User cancelled the predictive back gesture; keep the current screen open.
        }
    }
}
