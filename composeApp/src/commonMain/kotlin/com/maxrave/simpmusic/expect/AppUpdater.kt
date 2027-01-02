package com.maxrave.simpmusic.expect

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.maxrave.domain.data.model.update.UpdateAsset
import com.maxrave.domain.data.model.update.UpdateData
import com.maxrave.simpmusic.ui.component.tvFocusRing
import com.maxrave.simpmusic.ui.theme.typo
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val UpdaterAccentPink = Color(0xFFFF4081)

sealed interface AppUpdateDownloadState {
    data object Idle : AppUpdateDownloadState

    data class Downloading(
        val progress: Float?,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AppUpdateDownloadState

    data class ReadyToInstall(
        val filePath: String,
        val fileName: String,
        val needsInstallPermissionHint: Boolean = false,
    ) : AppUpdateDownloadState

    data class Error(
        val message: String,
    ) : AppUpdateDownloadState
}

/** Picks the best matching GitHub release asset for the current platform/device (e.g. TV armeabi-v7a vs Smartphone arm64-v8a). */
expect fun pickRecommendedUpdateAsset(assets: List<UpdateAsset>): UpdateAsset?

/** Downloads [asset] over HTTPS from GitHub release hosts and returns the local file path. */
expect suspend fun downloadUpdateAsset(
    asset: UpdateAsset,
    onProgress: (AppUpdateDownloadState.Downloading) -> Unit,
): Result<String>

/** Launches the platform installer (Android APK installer) or opens the downloaded file location (Desktop). Returns false if user must grant permission first. */
expect fun installDownloadedUpdate(filePath: String): Boolean

/** True on Android/TV (direct APK install), false on desktop (saves archive to Downloads). */
expect fun isDirectInstallSupported(): Boolean

fun isAllowedUpdateUrl(rawUrl: String): Boolean {
    if (!rawUrl.startsWith("https://", ignoreCase = true)) return false
    val host =
        rawUrl
            .removePrefix("https://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore(':')
            .lowercase()
    return host == "github.com" ||
        host == "api.github.com" ||
        host.endsWith(".githubusercontent.com")
}

fun formatBytesMb(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val tenths = ((bytes.toDouble() / (1024.0 * 1024.0)) * 10.0).toLong()
    return "${tenths / 10}.${tenths % 10} MB"
}

@Composable
fun InAppUpdateDialog(
    updateData: UpdateData,
    formattedDate: String,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = "Dostępna aktualizacja",
    changelogContent: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val selectableAssets =
        remember(updateData.assets) {
            updateData.assets.filter { a ->
                val lower = a.name.lowercase()
                (lower.endsWith(".apk") || lower.endsWith(".zip") || lower.endsWith(".deb") || lower.endsWith(".tar.gz") || lower.endsWith(".appimage") || lower.endsWith(".msix")) &&
                    isAllowedUpdateUrl(a.downloadUrl)
            }
        }
    val recommended = remember(selectableAssets) { pickRecommendedUpdateAsset(selectableAssets) }
    var selectedAsset by remember(selectableAssets, recommended) { mutableStateOf(recommended ?: selectableAssets.firstOrNull()) }
    var downloadState by remember(updateData.tagName) { mutableStateOf<AppUpdateDownloadState>(AppUpdateDownloadState.Idle) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    val releasePageUrl = updateData.htmlUrl?.takeIf { isAllowedUpdateUrl(it) } ?: "https://github.com/Bartix64312/SimpMusic-Modified/releases/latest"

    AlertDialog(
        properties =
            DialogProperties(
                dismissOnBackPress = downloadState !is AppUpdateDownloadState.Downloading,
                dismissOnClickOutside = false,
            ),
        onDismissRequest = {
            if (downloadState !is AppUpdateDownloadState.Downloading) onDismiss()
        },
        title = {
            Text(
                text = title,
                style = typo().titleMedium,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${updateData.tagName} • $formattedDate",
                    style = typo().labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (selectableAssets.isNotEmpty()) {
                    Text(
                        text = "Wybierz plik do pobrania:",
                        style = typo().labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    selectableAssets.forEach { asset ->
                        val isSelected = selectedAsset?.downloadUrl == asset.downloadUrl
                        val isRec = recommended?.downloadUrl == asset.downloadUrl
                        val isBusy = downloadState is AppUpdateDownloadState.Downloading
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .tvFocusRing(shape = RoundedCornerShape(10.dp))
                                    .background(
                                        if (isSelected) UpdaterAccentPink.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f),
                                    ).border(
                                        width = if (isSelected) 1.dp else 0.5.dp,
                                        color = if (isSelected) UpdaterAccentPink else Color.White.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(10.dp),
                                    ).clickable(enabled = !isBusy) {
                                        selectedAsset = asset
                                        if (downloadState !is AppUpdateDownloadState.Idle) {
                                            downloadState = AppUpdateDownloadState.Idle
                                        }
                                    }.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = asset.name,
                                    style = typo().labelSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        if (asset.sizeBytes > 0L) append(formatBytesMb(asset.sizeBytes))
                                        if (isRec) {
                                            if (isNotEmpty()) append(" • ")
                                            append("zalecane dla tego urządzenia")
                                        }
                                    },
                                    style = typo().bodySmall,
                                    color = if (isRec) UpdaterAccentPink else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Brak bezpośrednich plików w tym wydaniu — użyj przycisku GitHub.",
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                AnimatedVisibility(visible = downloadState !is AppUpdateDownloadState.Idle) {
                    when (val st = downloadState) {
                        is AppUpdateDownloadState.Downloading -> {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (st.progress != null) {
                                    LinearProgressIndicator(
                                        progress = { st.progress.coerceIn(0f, 1f) },
                                        color = UpdaterAccentPink,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Text(
                                        text = "Pobieranie: ${formatBytesMb(st.downloadedBytes)} / ${formatBytesMb(st.totalBytes)} (${(st.progress * 100).toInt()}%)",
                                        style = typo().bodySmall,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        color = UpdaterAccentPink,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Text(
                                        text = "Pobieranie: ${formatBytesMb(st.downloadedBytes)}",
                                        style = typo().bodySmall,
                                    )
                                }
                            }
                        }

                        is AppUpdateDownloadState.ReadyToInstall -> {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Pobrano: ${st.fileName}",
                                    style = typo().bodySmall,
                                    color = UpdaterAccentPink,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (st.needsInstallPermissionHint) {
                                    Text(
                                        text = "Włącz „Zainstaluj nieznane aplikacje” dla SimpMusic, a potem naciśnij „Zainstaluj”.",
                                        style = typo().bodySmall,
                                    )
                                }
                            }
                        }

                        is AppUpdateDownloadState.Error -> {
                            Text(
                                text = "Błąd pobierania: ${st.message}",
                                style = typo().bodySmall,
                                color = Color(0xFFFF6B6B),
                            )
                        }

                        AppUpdateDownloadState.Idle -> Unit
                    }
                }

                Spacer(Modifier.height(4.dp))
                changelogContent()
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { onOpenUrl(releasePageUrl) },
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp)),
                ) {
                    Text("GitHub", style = typo().bodySmall)
                }
                TextButton(
                    onClick = {
                        downloadJob?.cancel()
                        downloadJob = null
                        onDismiss()
                    },
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp)),
                ) {
                    Text("Anuluj", style = typo().bodySmall)
                }
            }
        },
        confirmButton = {
            val st = downloadState
            val asset = selectedAsset
            when {
                st is AppUpdateDownloadState.ReadyToInstall -> {
                    TextButton(
                        onClick = {
                            val ok = installDownloadedUpdate(st.filePath)
                            if (!ok && isDirectInstallSupported()) {
                                downloadState = st.copy(needsInstallPermissionHint = true)
                            }
                        },
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp)),
                    ) {
                        Text(
                            text = if (isDirectInstallSupported()) "Zainstaluj" else "Otwórz folder",
                            style = typo().bodySmall,
                            color = UpdaterAccentPink,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                st is AppUpdateDownloadState.Downloading -> {
                    TextButton(
                        onClick = {
                            downloadJob?.cancel()
                            downloadJob = null
                            downloadState = AppUpdateDownloadState.Idle
                        },
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp)),
                    ) {
                        Text("Przerwij", style = typo().bodySmall)
                    }
                }

                asset != null -> {
                    TextButton(
                        onClick = {
                            downloadJob?.cancel()
                            downloadState = AppUpdateDownloadState.Downloading(0f, 0L, asset.sizeBytes)
                            downloadJob =
                                scope.launch {
                                    val result =
                                        downloadUpdateAsset(asset) { progress ->
                                            downloadState = progress
                                        }
                                    result
                                        .onSuccess { path ->
                                            val launched =
                                                if (isDirectInstallSupported() && asset.name.endsWith(".apk", ignoreCase = true)) {
                                                    installDownloadedUpdate(path)
                                                } else {
                                                    true
                                                }
                                            downloadState =
                                                AppUpdateDownloadState.ReadyToInstall(
                                                    filePath = path,
                                                    fileName = asset.name,
                                                    needsInstallPermissionHint =
                                                        isDirectInstallSupported() &&
                                                            asset.name.endsWith(".apk", ignoreCase = true) &&
                                                            !launched,
                                                )
                                        }.onFailure { err ->
                                            downloadState =
                                                AppUpdateDownloadState.Error(
                                                    err.message ?: "Nie udało się pobrać pliku",
                                                )
                                        }
                                }
                        },
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp)),
                    ) {
                        Text(
                            text = "Pobierz w aplikacji",
                            style = typo().bodySmall,
                            color = UpdaterAccentPink,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                else -> {
                    TextButton(
                        onClick = { onOpenUrl(releasePageUrl) },
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(8.dp)),
                    ) {
                        Text("Otwórz wydanie", style = typo().bodySmall, color = UpdaterAccentPink)
                    }
                }
            }
        },
    )
}
