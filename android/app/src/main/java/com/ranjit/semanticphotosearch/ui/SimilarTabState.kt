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
    private var scanJob: Job? = null
    private var pending: LongArray?
        get() = saved["pendingTrash"]
        set(value) { saved["pendingTrash"] = value }

    var state by mutableStateOf<ScanState>(ScanState.Idle)
        private set
    val report get() = (state as? ScanState.Ready)?.report
    var tier by mutableStateOf(SimilarityTier.EXACT)
    var selectedIds by mutableStateOf<Set<Long>>(emptySet())
        private set
    var processing by mutableStateOf(pending != null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    fun cancel() {
        scanJob?.cancel()
        state = ScanState.Idle
        selectedIds = emptySet()
        notice = null
    }

    fun galleryChanged(photos: Map<Long, GalleryMediaItem>) {
        if (state is ScanState.Scanning) cancel()
        val result = report ?: return
        val removed = result.photos.keys.filterTo(hashSetOf()) { id ->
            val photo = photos[id]
            val old = result.photos.getValue(id)
            photo == null || photo.dateModified != old.dateModified || photo.fileSize != old.fileSize ||
                photo.contentUri.toString() != old.contentUri
        }
        prune(removed)
    }

    private fun prune(ids: Set<Long>) {
        val previous = report ?: return
        val remaining = previous.without(ids.intersect(previous.photos.keys))
        state = ScanState.Ready(remaining)
        selectedIds = selectedIds.intersect(remaining.photos.keys)
        if (remaining.groupsFor(tier).isEmpty()) remaining.groups.firstOrNull()?.let { tier = it.tier }
    }

    fun scan(photos: List<GalleryMediaItem>) {
        if (processing) return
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
                tier = result.groups.firstOrNull()?.tier ?: SimilarityTier.EXACT
                selectedIds = result.suggestedIds
                state = ScanState.Ready(result)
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
        selectedIds = if (select) report?.suggestedIds.orEmpty() else emptySet()
        notice = null
    }

    fun toggle(id: Long) {
        if (processing) return
        val result = report ?: return
        if (id !in result.photos) return
        val next = if (id in selectedIds) selectedIds - id else selectedIds + id
        if (result.groups.any { group -> group.items.all { it.mediaId in next } }) {
            notice = "Keep at least one photo in each group. Uncheck another photo first."
            return
        }
        notice = null
        selectedIds = next
    }

    fun requestTrash(launch: (IntentSenderRequest) -> Unit) {
        val result = report ?: return
        if (processing || selectedIds.isEmpty()) return
        if (!MediaTrashHelper.supported) {
            notice = MediaTrashHelper.MANUAL
            return
        }
        val ids = selectedIds.toLongArray()
        processing = true
        scope.launch {
            try {
                // Confirm the selected files AND their retained counterparts still match the review.
                val fresh = withContext(Dispatchers.IO) { MediaStoreScanner.scanAll(app).associateBy { it.mediaId } }
                val changed = result.photos.any { (id, item) ->
                    val current = fresh[id]
                    current == null || current.contentUri.toString() != item.contentUri ||
                        item.fileSize != current.fileSize || item.dateModified != current.dateModified
                }
                if (changed || result !== report) {
                    processing = false
                    notice = "Your gallery changed. Review the photos again before cleanup."
                    refresh()
                    return@launch
                }
                val request = MediaTrashHelper.request(app.contentResolver, ids.map { fresh.getValue(it).contentUri })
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
        prune(ids.toSet())
        selectedIds = emptySet()
        scope.launch {
            try {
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
