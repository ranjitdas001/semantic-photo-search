package com.ranjit.semanticphotosearch.similarity

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

data class CachedReport(
    val report: SimilarityReport,
    val savedAtEpochMs: Long,
    val galleryCount: Int,
    val indexedCount: Int,
) {
    fun visibleOnly(ids: Set<Long>) = copy(report = report.visibleOnly(ids))
}

/** Blocking file operations. The caller serializes reads and writes on Dispatchers.IO. */
class SimilarityReportCache(private val directory: File) {
    constructor(context: Context) : this(context.filesDir)

    private val file = File(directory, "similarity_report_cache.json")

    fun save(entry: CachedReport) {
        val root = JSONObject().apply {
            put("version", 1)
            put("savedAtEpochMs", entry.savedAtEpochMs)
            put("galleryCount", entry.galleryCount)
            put("indexedCount", entry.indexedCount)
            put("scannedPhotos", entry.report.scannedPhotos)
            put("durationMs", entry.report.durationMs)
            put("groups", JSONArray().apply {
                for (group in entry.report.groups) {
                    val items = JSONArray()
                    for (photo in group.items) items.put(JSONObject().apply {
                        put("mediaId", photo.mediaId)
                        put("contentUri", photo.contentUri)
                        put("displayName", photo.displayName)
                        put("dateModified", photo.dateModified)
                        put("fileSize", photo.fileSize)
                        put("width", photo.width)
                        put("height", photo.height)
                        put("keep", photo.isRecommendedKeep)
                        put("hint", photo.similarityHint)
                    })
                    put(JSONObject().put("id", group.id).put("tier", group.tier.name).put("items", items))
                }
            })
        }
        val temp = File.createTempFile("similarity-", ".tmp", directory)
        try {
            temp.outputStream().use {
                it.write(root.toString().toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    fun load(): CachedReport? {
        if (!file.isFile) return null
        return try {
            val root = JSONObject(file.readText())
            require(root.getInt("version") == 1)
            val groups = root.getJSONArray("groups")
            val restored = List(groups.length()) { i ->
                val group = groups.getJSONObject(i)
                val array = group.getJSONArray("items")
                val items = List(array.length()) { j ->
                    val item = array.getJSONObject(j)
                    SimilarPhotoItem(
                        item.getLong("mediaId"), item.getString("contentUri"), item.getString("displayName"),
                        item.getLong("dateModified"), item.getLong("fileSize"), item.getInt("width"),
                        item.getInt("height"), item.getBoolean("keep"), item.getString("hint"),
                    )
                }
                require(items.size >= 2 && items.first().isRecommendedKeep && items.count { it.isRecommendedKeep } == 1)
                require(items.distinctBy { it.mediaId }.size == items.size)
                SimilarityGroup(group.getString("id"), SimilarityTier.valueOf(group.getString("tier")),
                    items, items.drop(1).sumOf { it.fileSize })
            }
            require(restored.distinctBy { it.id }.size == restored.size)
            val report = SimilarityReport.from(restored, root.getInt("scannedPhotos"), root.getLong("durationMs"))
            CachedReport(report, root.getLong("savedAtEpochMs"), root.getInt("galleryCount"), root.getInt("indexedCount"))
        } catch (_: Exception) {
            // Missing, corrupt and unsupported cache files must never block a fresh scan.
            null
        }
    }
}
