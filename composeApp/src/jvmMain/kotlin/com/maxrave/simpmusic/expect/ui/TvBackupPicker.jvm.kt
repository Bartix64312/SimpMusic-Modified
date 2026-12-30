package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

@Composable
actual fun TvBackupPickerDialog(
    onSelectUri: (String) -> Unit,
    onSystemPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Desktop always has a native file chooser.
    LaunchedEffect(Unit) { onDismiss() }
}
