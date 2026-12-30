package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

@Composable
actual fun TvBackupPickerDialog(
    onSelectUri: (String) -> Unit,
    onSystemPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    // iOS always uses the system document picker.
    LaunchedEffect(Unit) { onDismiss() }
}
