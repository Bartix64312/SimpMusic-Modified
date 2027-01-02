package com.maxrave.simpmusic.expect

import com.maxrave.domain.data.model.update.UpdateAsset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.awt.Desktop
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

actual fun pickRecommendedUpdateAsset(assets: List<UpdateAsset>): UpdateAsset? {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    return when {
        os.contains("win") -> {
            assets.firstOrNull { it.name.contains("windows", true) && (it.name.endsWith(".zip", true) || it.name.endsWith(".msix", true)) }
        }

        os.contains("linux") -> {
            assets.firstOrNull { it.name.contains("linux", true) && it.name.endsWith(".deb", true) }
                ?: assets.firstOrNull { it.name.contains("linux", true) && it.name.endsWith(".tar.gz", true) }
        }

        else -> assets.firstOrNull()
    }
}

actual suspend fun downloadUpdateAsset(
    asset: UpdateAsset,
    onProgress: (AppUpdateDownloadState.Downloading) -> Unit,
): Result<String> =
    withContext(Dispatchers.IO) {
        runCatching {
            require(isAllowedUpdateUrl(asset.downloadUrl)) { "Niedozwolony adres pobierania" }
            val safeName = File(asset.name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            require(safeName.isNotBlank()) { "Nieprawidłowa nazwa pliku" }
            val downloadsDir = File(System.getProperty("user.home"), "Downloads").apply { mkdirs() }
            val targetFile = File(downloadsDir, safeName)
            val tempFile = File(downloadsDir, "$safeName.part")
            if (tempFile.exists()) tempFile.delete()

            val conn = openGitHubHttpsConnectionJvm(asset.downloadUrl)
            try {
                val code = conn.responseCode
                check(code in 200..299) { "HTTP $code" }
                val total =
                    conn.contentLengthLong.takeIf { it > 0L }
                        ?: asset.sizeBytes.takeIf { it > 0L }
                        ?: -1L
                var downloaded = 0L
                var lastReportMs = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 100L || (total > 0L && downloaded >= total)) {
                                lastReportMs = now
                                val progress = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                                onProgress(
                                    AppUpdateDownloadState.Downloading(
                                        progress = progress,
                                        downloadedBytes = downloaded,
                                        totalBytes = if (total > 0L) total else downloaded,
                                    ),
                                )
                            }
                        }
                        output.flush()
                    }
                }
                check(downloaded > 0L) { "Pobrany plik jest pusty" }
                if (targetFile.exists()) targetFile.delete()
                check(tempFile.renameTo(targetFile)) { "Nie udało się zapisać pliku aktualizacji" }
                targetFile.absolutePath
            } finally {
                conn.disconnect()
                if (tempFile.exists()) tempFile.delete()
            }
        }
    }

private fun openGitHubHttpsConnectionJvm(initialUrl: String): HttpURLConnection {
    var currentUrl = initialUrl
    repeat(6) {
        require(isAllowedUpdateUrl(currentUrl)) { "Niedozwolone przekierowanie HTTPS" }
        val conn =
            (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 60_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "SimpMusic-Modified-Updater")
                setRequestProperty("Accept", "application/octet-stream")
            }
        val code = conn.responseCode
        if (code in 301..308) {
            val loc = conn.getHeaderField("Location")
            conn.disconnect()
            require(!loc.isNullOrBlank()) { "Brak nagłówka Location w przekierowaniu" }
            currentUrl = URL(URL(currentUrl), loc).toString()
        } else {
            return conn
        }
    }
    error("Zbyt wiele przekierowań")
}

actual fun installDownloadedUpdate(filePath: String): Boolean {
    val file = File(filePath)
    if (!file.exists()) return false
    val os = System.getProperty("os.name").orEmpty().lowercase()
    return runCatching {
        if (os.contains("win")) {
            ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
            true
        } else if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().open(file.parentFile ?: file)
            true
        } else {
            false
        }
    }.getOrDefault(false)
}

actual fun isDirectInstallSupported(): Boolean = false
