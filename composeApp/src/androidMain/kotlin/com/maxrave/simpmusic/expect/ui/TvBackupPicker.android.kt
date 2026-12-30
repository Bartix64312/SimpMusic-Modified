package com.maxrave.simpmusic.expect.ui

import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maxrave.simpmusic.ui.component.tvFocusRing
import com.maxrave.simpmusic.ui.theme.typo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class LocalBackupEntry(
    val file: File,
    val displayName: String,
    val details: String,
)

@Composable
actual fun TvBackupPickerDialog(
    onSelectUri: (String) -> Unit,
    onSystemPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val backups =
        remember {
            val dirs =
                listOfNotNull(
                    context.getExternalFilesDir("backups"),
                    context.getExternalFilesDir(null),
                    File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SimpMusic"),
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                ).distinctBy { it.absolutePath }
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            dirs
                .flatMap { dir ->
                    runCatching {
                        dir.listFiles()?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                }.filter { f ->
                    f.isFile && f.canRead() &&
                        (f.name.endsWith(".zip", ignoreCase = true) || f.name.endsWith(".backup", ignoreCase = true))
                }.distinctBy { it.absolutePath }
                .sortedByDescending { it.lastModified() }
                .map { f ->
                    val kb = (f.length() / 1024L).coerceAtLeast(1L)
                    LocalBackupEntry(
                        file = f,
                        displayName = f.name,
                        details = "${sdf.format(Date(f.lastModified()))} • $kb KB • ${f.parentFile?.name.orEmpty()}",
                    )
                }
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Wybierz kopię zapasową (TV)",
                style = typo().titleMedium,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            if (backups.isEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Nie znaleziono żadnych plików .zip / .backup w folderze aplikacji ani Download/SimpMusic.",
                        style = typo().bodySmall,
                    )
                    Text(
                        text = "Ścieżka aplikacji: Android/data/${context.packageName}/files/backups/",
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(backups, key = { it.file.absolutePath }) { entry ->
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .tvFocusRing(shape = RoundedCornerShape(10.dp))
                                    .clickable {
                                        onSelectUri(Uri.fromFile(entry.file).toString())
                                    }.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = entry.displayName,
                                style = typo().labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = entry.details,
                                style = typo().bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onSystemPicker,
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp)),
                ) {
                    Text("Systemowy")
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp)),
                ) {
                    Text("Anuluj")
                }
            }
        },
    )
}
