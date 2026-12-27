package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * TV-friendly QR code login screen backed by a temporary LAN HTTP server on Android.
 * Non-Android platforms keep their existing login flows and can fall back to [onSwitchToWebView].
 */
@Composable
expect fun TvQrLoginContent(
    onCookieReceived: suspend (cookie: String) -> Boolean,
    onLoginSuccess: () -> Unit,
    onSwitchToWebView: () -> Unit,
    modifier: Modifier = Modifier,
)
