package com.ranjit.semanticphotosearch.data.db

data class MediaMetadataRow(
    val mediaId: Long,
    val dateModified: Long,
    val fileSize: Long,
    val modelVersion: String,
)
