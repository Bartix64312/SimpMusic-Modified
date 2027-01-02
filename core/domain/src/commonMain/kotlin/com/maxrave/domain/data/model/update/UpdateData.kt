package com.maxrave.domain.data.model.update

data class UpdateAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

data class UpdateData(
    val tagName: String,
    val releaseTime: String?,
    val body: String,
    val htmlUrl: String? = null,
    val assets: List<UpdateAsset> = emptyList(),
)