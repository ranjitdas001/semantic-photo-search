package com.ranjit.semanticphotosearch.similarity

import android.content.ContentResolver
import com.ranjit.semanticphotosearch.data.db.*
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.media.MediaStoreScanner
import kotlinx.coroutines.*
import java.util.BitSet
import kotlin.math.abs

private val oldest = compareBy<GalleryMediaItem> { it.dateModified }.thenBy { it.mediaId }
private val quality = compareByDescending<GalleryMediaItem> { it.width.toLong() * it.height }
    .thenByDescending { it.fileSize }.then(oldest)

class SimilarityAnalyzer(
    private val dao: PhotoEmbeddingDao,
    private val resolver: ContentResolver,
) {
    suspend fun analyze(
        gallery: List<GalleryMediaItem>,
        onProgress: (SimilarityScanProgress) -> Unit = {},
    ): SimilarityReport = withContext(Dispatchers.Default) {
        val start = System.nanoTime()
        val rows = HashMap<Long, PhotoEmbeddingEntity>()
        val progress = { stage: String, done: Int, total: Int ->
            onProgress(SimilarityScanProgress(stage, done, total))
        }
        val visible = gallery.associateBy { it.mediaId }
        progress("Reading index", 0, visible.size)
        for (ids in visible.keys.chunked(400)) {
            ensureActive()
            for (row in dao.getForScan(ids)) {
                val photo = visible.getValue(row.mediaId)
                if (row.modelVersion == MODEL_VERSION && row.dateModified == photo.dateModified &&
                    row.fileSize == photo.fileSize && row.contentUri == photo.contentUri.toString()
                ) rows[row.mediaId] = row
            }
        }

        val groups = mutableListOf<SimilarityGroup>()
        val buckets = gallery.groupBy { it.fileSize }.values.filter { it.size > 1 }
        val total = buckets.sumOf { it.size }
        val pending = ArrayList<PhotoEmbeddingEntity>()
        suspend fun save(row: PhotoEmbeddingEntity) {
            rows[row.mediaId] = row
            pending.add(row)
            if (pending.size >= 128) {
                dao.saveHashes(pending)
                pending.clear()
            }
        }
        var done = 0
        progress("Checking exact copies", 0, total)
        for (bucket in buckets) {
            val matches = mutableMapOf<String, MutableList<GalleryMediaItem>>()
            for (photo in bucket) {
                ensureActive()
                val row = rows[photo.mediaId]
                val sha = row?.sha256 ?: withContext(Dispatchers.IO) {
                    FileHasher.computeSha256(resolver, photo.contentUri)
                }
                if (sha != null) {
                    if (row != null && row.sha256 == null) save(row.copy(sha256 = sha))
                    matches.getOrPut(sha) { mutableListOf() }.add(photo)
                }
                progress("Checking exact copies", ++done, total)
            }
            matches.values.filter { it.size > 1 }.forEach {
                groups += group(SimilarityTier.EXACT, it.sortedWith(oldest), "Identical file")
            }
        }
        if (pending.isNotEmpty()) dao.saveHashes(pending.toList())
        pending.clear()

        val indexed = gallery.filter { it.mediaId in rows }.sortedWith(quality)
        val missing = indexed.filter { rows.getValue(it.mediaId).dHash == null }
        progress("Hashing thumbnails", 0, missing.size)
        for ((i, photo) in missing.withIndex()) {
            ensureActive()
            val hash = withContext(Dispatchers.IO) thumbnail@ {
                val bitmap = MediaStoreScanner.decodeSampledBitmap(resolver, photo.contentUri, 64)
                    ?: return@thumbnail null
                try {
                    PerceptualHash.computeDHash(bitmap)
                } finally {
                    bitmap.recycle()
                }
            }
            if (hash != null) save(rows.getValue(photo.mediaId).copy(dHash = hash))
            progress("Hashing thumbnails", i + 1, missing.size)
        }
        if (pending.isNotEmpty()) dao.saveHashes(pending)
        // Only one representative of an earlier group goes into the next comparison.
        val assigned = groups.flatMap { it.items.drop(1) }.mapTo(hashSetOf()) { it.mediaId }
        val hashed = indexed.filter { it.mediaId !in assigned && rows.getValue(it.mediaId).dHash != null }
        val hashes = LongArray(hashed.size) { rows.getValue(hashed[it].mediaId).dHash!! }
        progress("Comparing thumbnails", 0, hashed.size)
        for (i in hashed.indices) {
            ensureActive()
            if (hashed[i].mediaId !in assigned) {
                val members = mutableListOf(hashed[i])
                for (j in i + 1 until hashed.size) {
                    if (j % 512 == 0) ensureActive()
                    if (PerceptualHash.hammingDistance(hashes[i], hashes[j]) <= 6 &&
                        assigned.add(hashed[j].mediaId)
                    ) members += hashed[j]
                }
                if (members.size > 1) groups += group(SimilarityTier.COMPRESSED, members, "Similar thumbnail")
            }
            if (i % 32 == 0 || i == hashed.lastIndex) progress("Comparing thumbnails", i + 1, hashed.size)
        }

        val candidates = indexed.filter { it.mediaId !in assigned && rows.getValue(it.mediaId).embedding.size == 2048 }
        val vectors = Array(candidates.size) { EmbeddingCodec.decode(rows.getValue(candidates[it].mediaId).embedding) }
        rows.clear()
        groups += burstGroups(candidates, vectors) { n -> progress("Comparing photos", n, candidates.size) }
        ensureActive()
        SimilarityReport.from(groups, gallery.size, (System.nanoTime() - start) / 1_000_000)
    }

    private fun group(
        tier: SimilarityTier,
        members: List<GalleryMediaItem>,
        hint: String,
    ): SimilarityGroup {
        val items = members.mapIndexed { i, photo ->
            SimilarPhotoItem(photo.mediaId, photo.contentUri.toString(), photo.displayName, photo.dateModified,
                photo.fileSize, photo.width, photo.height, i == 0, hint)
        }
        return SimilarityGroup("$tier-${members.first().mediaId}", tier, items, members.drop(1).sumOf { it.fileSize })
    }

    // Compute a bounded window of pairwise rows in parallel, then claim members in quality
    // order. Only the first (anchor) row can add members. No transitive edges or N² matrix.
    private suspend fun burstGroups(
        photos: List<GalleryMediaItem>,
        vectors: Array<FloatArray>,
        progress: (Int) -> Unit,
    ): List<SimilarityGroup> = coroutineScope {
        val result = mutableListOf<SimilarityGroup>()
        val taken = BooleanArray(photos.size)
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val window = 32
        progress(0)
        for (start in photos.indices step window) {
            ensureActive()
            val end = minOf(start + window, photos.size)
            val edges = Array(end - start) { BitSet() }
            List(workers) { worker ->
                launch(Dispatchers.Default) {
                    for (i in start + worker until end step workers) {
                        if (taken[i]) continue
                        val a = vectors[i]
                        val timestamp = photos[i].dateModified
                        for (j in i + 1 until photos.size) {
                            if (j % 128 == 0) ensureActive()
                            if (taken[j]) continue
                            val b = vectors[j]
                            var dot = 0f
                            for (k in 0 until 512) dot += a[k] * b[k]
                            if (dot >= .93f || (dot >= .89f && abs(timestamp - photos[j].dateModified) <= 300L)) {
                                edges[i - start].set(j)
                            }
                        }
                    }
                }
            }.joinAll()
            for (i in start until end) {
                if (taken[i]) continue
                val matches = edges[i - start]
                val members = mutableListOf(photos[i])
                var j = matches.nextSetBit(i + 1)
                while (j >= 0) {
                    if (!taken[j]) {
                        taken[j] = true
                        members.add(photos[j])
                    }
                    j = matches.nextSetBit(j + 1)
                }
                if (members.size > 1) result += group(SimilarityTier.BURST_SIMILAR, members, "Similar content")
            }
            progress(end)
        }
        result
    }
}
