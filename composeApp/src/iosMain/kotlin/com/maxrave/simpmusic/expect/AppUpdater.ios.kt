package com.maxrave.simpmusic.expect

import com.maxrave.domain.data.model.update.UpdateAsset

actual fun pickRecommendedUpdateAsset(assets: List<UpdateAsset>): UpdateAsset? = null

actual suspend fun downloadUpdateAsset(
    asset: UpdateAsset,
    onProgress: (AppUpdateDownloadState.Downloading) -> Unit,
): Result<String> = Result.failure(UnsupportedOperationException("In-app download is not supported on iOS"))

actual fun installDownloadedUpdate(filePath: String): Boolean = false

actual fun isDirectInstallSupported(): Boolean = false
