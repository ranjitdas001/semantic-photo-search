package com.ranjit.semanticphotosearch.ui

import android.app.Application
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.*
import androidx.lifecycle.SavedStateHandle
import com.ranjit.semanticphotosearch.data.db.PhotoEmbeddingDao
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.media.MediaStoreScanner
import com.ranjit.semanticphotosearch.media.MediaTrashHelper
import com.ranjit.semanticphotosearch.similarity.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal sealed interface ScanState {
    data object Idle : ScanState
    data class Scanning(val progress: SimilarityScanProgress) : ScanState
    data class Ready(val report: SimilarityReport) : ScanState
    data class Error(val message: String) : ScanState
}

/** Owned by SearchViewModel. A pending platform request survives activity recreation. */
internal class SimilarTabState(
    private val app: Application,
    private val dao: PhotoEmbeddingDao,
    private val scope: CoroutineScope,
    private val saved: SavedStateHandle,
    private val refresh: () -> Unit,
) {
    private val analyzer = SimilarityAnalyzer(dao, app.contentResolver)
    private val cache = SimilarityReportCache(app)
    private val cacheLock = Mutex()
    private var restoreJob: Job? = null
    private var cached by mutableStateOf<CachedReport?>(null)
    val savedAtEpochMs get() = cached?.savedAtEpochMs
    var libraryChanged by mutableStateOf(false)
        private set
    private var scanJob: Job? = null
    private var pending: LongArray?
        get() = saved["pendingTrash"]
        set(value) { saved["pendingTrash"] = value }

    var state by mutableStateOf<ScanState>(ScanState.Idle)
        private set
    val report get() = (state as? ScanState.Ready)?.report
    var tier by mutableStateOf(SimilarityTier.EXACT)
    var selectedByTier by mutableStateOf<Map<SimilarityTier, Set<Long>>>(emptyMap())
        private set
    val selectedIds get() = selectedByTier[tier].orEmpty()

    private fun select(ids: Set<Long>) {
        selectedByTier = selectedByTier + (tier to ids)
    }

    var processing by mutableStateOf(pending != null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    fun cancel() {
        scanJob?.cancel()
        state = cached?.let { ScanState.Ready(it.report) } ?: ScanState.Idle
        notice = null
    }

    fun reset() {
        restoreJob?.cancel()
        cached = null
        selectedByTier = emptyMap()
        cancel()
    }

    private fun present(entry: CachedReport, fresh: Boolean) {
        val result = entry.report
        cached = entry
        state = ScanState.Ready(result)
        if (fresh) {
            tier = result.groups.firstOrNull()?.tier ?: SimilarityTier.EXACT
            selectedByTier = mapOf(SimilarityTier.EXACT to result.suggestionsFor(SimilarityTier.EXACT))
        } else {
            selectedByTier = selectedByTier.mapValues { (category, ids) ->
                val available = result.idsFor(category)
                val retained = ids.intersect(available)
                // If a group shrank, never retain an old selection covering every survivor.
                val unsafe = result.groupsFor(category).filter { g -> g.items.all { it.mediaId in retained } }
                retained - unsafe.map { it.items.first().mediaId }.toSet()
            }
        }
    }

    private fun persist(entry: CachedReport) {
        scope.launch {
            try {
                cacheLock.withLock { withContext(Dispatchers.IO) { cache.save(entry) } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "Couldn’t save the scan. Check available storage."
            }
        }
    }

    fun galleryChanged(photos: Map<Long, GalleryMediaItem>) {
        if (state is ScanState.Scanning) cancel()
        restoreJob?.cancel()
        val previous = cached
        fun visible(entry: CachedReport): CachedReport {
            val invalid = entry.report.photos.filter { (id, old) ->
                val photo = photos[id]
                photo == null || photo.dateModified != old.dateModified || photo.fileSize != old.fileSize ||
                    photo.contentUri.toString() != old.contentUri
            }.keys
            return entry.copy(report = entry.report.without(invalid))
        }
        if (previous != null) {
            val pruned = visible(previous)
            libraryChanged = photos.size != previous.galleryCount || pruned.report !== previous.report || libraryChanged
            present(pruned, fresh = false)
            if (pruned.report !== previous.report) persist(pruned)
            return
        }
        restoreJob = scope.launch {
            val entry = cacheLock.withLock { withContext(Dispatchers.IO) { cache.load() } } ?: return@launch
            val pruned = withContext(Dispatchers.Default) { visible(entry) }
            libraryChanged = photos.size != entry.galleryCount || pruned.report !== entry.report
            present(pruned, fresh = true)
            if (pruned.report !== entry.report) persist(pruned)
        }
    }

    fun scan(photos: List<GalleryMediaItem>, indexedCount: Int = photos.size) {
        if (processing) return
        restoreJob?.cancel()
        cancel()
        state = ScanState.Scanning(SimilarityScanProgress("Reading index", 0, photos.size))
        scanJob = scope.launch {
            val updates = Channel<SimilarityScanProgress>(Channel.CONFLATED)
            val collector = launch {
                for (progress in updates) state = ScanState.Scanning(progress)
            }
            try {
                val result = analyzer.analyze(photos) { updates.trySend(it) }
                collector.cancelAndJoin()
                ensureActive()
                val entry = CachedReport(result, System.currentTimeMillis(), photos.size, indexedCount)
                libraryChanged = false
                present(entry, fresh = true)
                persist(entry)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state = ScanState.Error("Couldn’t finish the scan. Check photo access and try again.")
            } finally {
                updates.cancel()
                collector.cancel()
            }
        }
    }

    fun selectSuggested(select: Boolean) {
        if (processing) return
        select(if (select) report?.suggestionsFor(tier).orEmpty() else emptySet())
        notice = null
    }

    fun toggle(id: Long) {
        if (processing) return
        val result = report ?: return
        if (id !in result.idsFor(tier)) return
        val next = if (id in selectedIds) selectedIds - id else selectedIds + id
        if (result.groups.any { group -> group.items.all { it.mediaId in next } }) {
            notice = "Keep at least one photo in each group. Uncheck another photo first."
            return
        }
        notice = null
        select(next)
    }

    fun requestTrash(launch: (IntentSenderRequest) -> Unit) {
        val result = report ?: return
        if (processing || selectedIds.isEmpty()) return
        if (!MediaTrashHelper.supported) {
            notice = MediaTrashHelper.MANUAL
            return
        }
        val category = tier
        val ids = selectedIds.intersect(result.idsFor(category)).toLongArray()
        if (ids.isEmpty()) return
        processing = true
        scope.launch {
            try {
                // Confirm the selected files AND their retained counterparts still match the review.
                val fresh = withContext(Dispatchers.IO) { MediaStoreScanner.scanAll(app).associateBy { it.mediaId } }
                val changed = result.groupsFor(category).flatMap { it.items }.any { item ->
                    val current = fresh[item.mediaId]
                    current == null || current.contentUri.toString() != item.contentUri ||
                        item.fileSize != current.fileSize || item.dateModified != current.dateModified
                }
                if (changed || result !== report || category != tier) {
                    processing = false
                    notice = "Your gallery changed. Review the photos again before cleanup."
                    refresh()
                    return@launch
                }
                val request = MediaTrashHelper.request(app.contentResolver, ids.map { fresh.getValue(it).contentUri })
                saved["pendingTier"] = category.name
                pending = ids
                launch(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pending = null
                processing = false
                notice = "Couldn’t open Trash. Check access or select fewer photos."
            }
        }
    }

    fun finishTrash(approved: Boolean) {
        val ids = pending ?: return
        pending = null
        if (!approved) {
            processing = false
            notice = "Trash request cancelled."
            return
        }
        val category = saved.get<String>("pendingTier")?.let { SimilarityTier.valueOf(it) } ?: tier
        selectedByTier = selectedByTier - category
        applyTrash(ids.toSet())
    }

    fun applyTrash(ids: Set<Long>) {
        if (ids.isEmpty()) return
        processing = true
        restoreJob?.cancel()
        cancel()
        scope.launch {
            try {
                val entry = cached ?: cacheLock.withLock { withContext(Dispatchers.IO) { cache.load() } }
                if (entry != null) {
                    // Exact checks and Photos can include files that never had a Room row.
                    val removedIndexed = dao.observeIds().first().count { it in ids }
                    val updated = entry.copy(
                        report = entry.report.without(ids.intersect(entry.report.photos.keys)),
                        galleryCount = (entry.galleryCount - ids.size).coerceAtLeast(0),
                        indexedCount = (entry.indexedCount - removedIndexed).coerceAtLeast(0),
                    )
                    if (cached != null) present(updated, fresh = false)
                    persist(updated)
                }
                for (batch in ids.toList().chunked(500)) dao.deleteByIds(batch)
                notice = "Moved ${ids.size} photos to Trash."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = "Photos moved to Trash. Run Index to reconcile the local index."
            } finally {
                processing = false
                refresh()
            }
        }
    }
}
