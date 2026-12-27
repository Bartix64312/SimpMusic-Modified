package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier

@Composable
actual fun TvQrLoginContent(
    onCookieReceived: suspend (cookie: String) -> Boolean,
    onLoginSuccess: () -> Unit,
    onSwitchToWebView: () -> Unit,
    modifier: Modifier,
) {
    LaunchedEffect(Unit) {
        onSwitchToWebView()
    }
}
