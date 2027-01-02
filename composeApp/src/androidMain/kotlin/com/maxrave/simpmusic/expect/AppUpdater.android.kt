package com.maxrave.simpmusic.expect

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.maxrave.domain.data.model.update.UpdateAsset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.koin.mp.KoinPlatform.getKoin
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

private fun isTvRuntime(context: Context): Boolean {
    val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTvMode = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    val hasLeanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    return isTvMode || hasLeanback
}

actual fun pickRecommendedUpdateAsset(assets: List<UpdateAsset>): UpdateAsset? {
    val context: Context = runCatching { getKoin().get<Context>() }.getOrNull() ?: return assets.firstOrNull { it.name.endsWith(".apk", true) }
    val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
    if (apks.isEmpty()) return null
    val tv = isTvRuntime(context)
    val abis = Build.SUPPORTED_ABIS.map { it.lowercase() }
    val prefersArmV7 = tv || (abis.contains("armeabi-v7a") && !abis.contains("arm64-v8a"))
    val prefersArm64 = !tv && abis.contains("arm64-v8a")

    if (prefersArmV7) {
        apks.firstOrNull { it.name.contains("TV", true) || it.name.contains("armeabi-v7a", true) }?.let { return it }
    }
    if (prefersArm64) {
        apks.firstOrNull { it.name.contains("Smartphone", true) || it.name.contains("arm64-v8a", true) }?.let { return it }
    }
    return apks.firstOrNull { it.name.contains("universal", true) } ?: apks.first()
}

actual suspend fun downloadUpdateAsset(
    asset: UpdateAsset,
    onProgress: (AppUpdateDownloadState.Downloading) -> Unit,
): Result<String> =
    withContext(Dispatchers.IO) {
        runCatching {
            require(isAllowedUpdateUrl(asset.downloadUrl)) { "Niedozwolony adres pobierania" }
            val context: Context = getKoin().get()
            val safeName = File(asset.name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            require(safeName.isNotBlank()) { "Nieprawidłowa nazwa pliku" }
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Keep cache tidy by clearing older downloaded installers.
            updatesDir.listFiles()?.forEach { old -> if (old.isFile && old.name != safeName) old.delete() }
            val targetFile = File(updatesDir, safeName)
            val tempFile = File(updatesDir, "$safeName.part")
            if (tempFile.exists()) tempFile.delete()

            val conn = openGitHubHttpsConnection(asset.downloadUrl)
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
                if (asset.sizeBytes > 0L) {
                    check(downloaded == asset.sizeBytes) {
                        "Niekompletny plik (${formatBytesMb(downloaded)} / ${formatBytesMb(asset.sizeBytes)})"
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                check(tempFile.renameTo(targetFile)) { "Nie udało się zapisać pliku aktualizacji" }
                targetFile.absolutePath
            } finally {
                conn.disconnect()
                if (tempFile.exists()) tempFile.delete()
            }
        }
    }

private fun openGitHubHttpsConnection(initialUrl: String): HttpURLConnection {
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
    val context: Context = runCatching { getKoin().get<Context>() }.getOrNull() ?: return false
    val file = File(filePath)
    if (!file.exists()) return false

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
        val permIntent =
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(permIntent) }
        return false
    }

    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val installIntent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    return runCatching {
        context.startActivity(installIntent)
        true
    }.getOrDefault(false)
}

actual fun isDirectInstallSupported(): Boolean = true
