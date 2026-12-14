package com.ranjit.semanticphotosearch.similarity

enum class SimilarityTier { EXACT, COMPRESSED, BURST_SIMILAR }

data class SimilarPhotoItem(
    val mediaId: Long,
    val contentUri: String,
    val displayName: String,
    val dateModified: Long,
    val fileSize: Long,
    val width: Int,
    val height: Int,
    val isRecommendedKeep: Boolean,
    val similarityHint: String,
)

data class SimilarityGroup(
    val id: String,
    val tier: SimilarityTier,
    val items: List<SimilarPhotoItem>,
    val reclaimableBytes: Long,
)

data class SimilarityScanProgress(val stage: String, val completed: Int, val total: Int)

data class SimilarityReport(
    val exactGroups: List<SimilarityGroup>,
    val compressedGroups: List<SimilarityGroup>,
    val burstGroups: List<SimilarityGroup>,
    val totalReclaimableBytes: Long,
    val scannedPhotos: Int,
    val durationMs: Long,
) {
    val groups = exactGroups + compressedGroups + burstGroups
    val photos = groups.flatMap { it.items }.associateBy { it.mediaId }
    // A representative may also appear in a weaker tier. Never preselect a Best photo.
    val keepIds = groups.mapTo(hashSetOf()) { it.items.first().mediaId }
    val suggestedIds = photos.keys - keepIds

    fun groupsFor(tier: SimilarityTier) = when (tier) {
        SimilarityTier.EXACT -> exactGroups
        SimilarityTier.COMPRESSED -> compressedGroups
        SimilarityTier.BURST_SIMILAR -> burstGroups
    }

    fun idsFor(tier: SimilarityTier): Set<Long> =
        groupsFor(tier).flatMap { it.items }.mapTo(hashSetOf()) { it.mediaId }

    fun suggestionsFor(tier: SimilarityTier): Set<Long> = idsFor(tier) - keepIds

    fun visibleOnly(visibleIds: Set<Long>) = without(photos.keys - visibleIds)

    fun without(ids: Set<Long>): SimilarityReport {
        if (ids.isEmpty()) return this
        val retained = groups.mapNotNull { group ->
            val left = group.items.filterNot { it.mediaId in ids }
            if (left.size < 2) return@mapNotNull null
            // The analyzer orders members by keeper priority. Only exact equality is transitive.
            val items = if (left.first().isRecommendedKeep) left else left.mapIndexed { i, photo ->
                photo.copy(isRecommendedKeep = i == 0, similarityHint = if (group.tier == SimilarityTier.EXACT)
                    photo.similarityHint else "Reference changed · Scan to update")
            }
            group.copy(items = items, reclaimableBytes = items.drop(1).sumOf { it.fileSize })
        }
        return from(retained, (scannedPhotos - ids.size).coerceAtLeast(0), durationMs)
    }

    companion object {
        internal fun from(groups: List<SimilarityGroup>, scanned: Int, duration: Long): SimilarityReport {
            val sorted = groups.sortedByDescending { it.reclaimableBytes }
            val keep = sorted.mapTo(hashSetOf()) { it.items.first().mediaId }
            val bytes = sorted.flatMap { it.items }.distinctBy { it.mediaId }
                .filterNot { it.mediaId in keep }.sumOf { it.fileSize }
            return SimilarityReport(
                sorted.filter { it.tier == SimilarityTier.EXACT },
                sorted.filter { it.tier == SimilarityTier.COMPRESSED },
                sorted.filter { it.tier == SimilarityTier.BURST_SIMILAR },
                bytes, scanned, duration,
            )
        }
    }
}
