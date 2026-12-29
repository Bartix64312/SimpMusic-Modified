package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

/**
 * In-app "Party / Jam Session" dialog backed by a local LAN HTTP server (port 48525) with QR code.
 * Friends scan the QR with ANY phone camera (no app install required), search songs, and queue
 * them directly onto the TV/PC with a per-guest rate limit (5 songs / 5 min).
 */
@Composable
expect fun JamSessionDialog(
    onDismiss: () -> Unit,
)
