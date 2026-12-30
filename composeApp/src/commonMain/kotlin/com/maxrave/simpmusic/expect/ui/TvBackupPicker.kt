package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

/**
 * Built-in local backup picker for Android TV (where system `DocumentsUI` is replaced by a stub
 * that throws "No app to handle this action"). Lists `.zip` / `.backup` files found in the app's
 * backup folder and Downloads, calling [onSelectUri] with a `file://` URI or [onSystemPicker] to
 * fall back to the OS picker.
 */
@Composable
expect fun TvBackupPickerDialog(
    onSelectUri: (String) -> Unit,
    onSystemPicker: () -> Unit,
    onDismiss: () -> Unit,
)
