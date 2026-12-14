package com.ranjit.semanticphotosearch.ui

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.SavedStateHandle
import com.ranjit.semanticphotosearch.data.db.AppDatabase
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.media.MediaStoreScanner
import com.ranjit.semanticphotosearch.media.PhotoAccess
import com.ranjit.semanticphotosearch.media.photoAccess
import com.ranjit.semanticphotosearch.ml.ClipEncoderManager
import com.ranjit.semanticphotosearch.search.*
import com.ranjit.semanticphotosearch.worker.IndexScheduler
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class SearchViewModel(private val app: Application, savedState: SavedStateHandle) : AndroidViewModel(app) {
    private val encoder = ClipEncoderManager(app)
    private val visibleIds = MutableStateFlow<Set<Long>>(emptySet())
    private val dao = AppDatabase.getInstance(app).photoEmbeddingDao()
    internal val cleanup = SimilarTabState(app, dao, viewModelScope, savedState, ::refreshGallery)
    private val repository = SemanticSearchRepository(
        rows = dao.observeAll(),
        scope = viewModelScope,
        visibleIds = visibleIds,
        validator = { QueryValidator.fromAssets(app.assets) },
        encodeText = encoder::encodeText,
    )
    val indexedCount = repository.indexedCount
    val work = IndexScheduler.observeWorkInfo(app).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    internal var access by mutableStateOf(app.photoAccess())
        private set
    var galleryItems by mutableStateOf<List<GalleryMediaItem>>(emptyList())
        private set
    internal var sections by mutableStateOf<List<DateSection>>(emptyList())
        private set
    private var byId: Map<Long, GalleryMediaItem> = emptyMap()
    private var scanned by mutableStateOf(false)
    val galleryCount: Int? get() = if (scanned) galleryItems.size else null
    var showScores by mutableStateOf(false)
    var scanFailed by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var searching by mutableStateOf(false)
        private set
    private var textOutcome by mutableStateOf<SearchOutcome?>(null)
    private var similarOutcome by mutableStateOf<SearchOutcome?>(null)
    var similarSource by mutableStateOf<GalleryMediaItem?>(null)
        private set
    val outcome get() = if (similarSource == null) textOutcome else similarOutcome
    val browsing get() = similarSource == null && query.isBlank() && !searching && textOutcome == null
    val displayItems by derivedStateOf {
        if (browsing) galleryItems else outcome?.results.orEmpty().mapNotNull { byId[it.mediaId] }
    }
    var previewIndex by mutableStateOf<Int?>(null)
        private set

    private var scanJob: Job? = null
    private var searchJob: Job? = null

    init {
        // Wait for any cancelled native forward to finish before destroying its module.
        viewModelScope.coroutineContext.job.invokeOnCompletion { encoder.releaseAll() }
    }

    fun refreshGallery() {
        scanJob?.cancel()
        access = app.photoAccess()
        scanned = false
        scanFailed = false
        if (access == PhotoAccess.DENIED) {
            resetGallery()
            return
        }
        scanJob = viewModelScope.launch {
            try {
                // Recheck both full and partial grants. A photo can disappear while the app is paused.
                val (items, lookup, groups) = withContext(Dispatchers.IO) {
                    val photos = MediaStoreScanner.scanAll(app)
                    Triple(photos, photos.associateBy { it.mediaId }, dateSections(photos) { it.dateModified })
                }
                if (galleryItems != items) {
                    // Clear any stale source, preview or ranked result after a permission or library change.
                    edit("")
                    galleryItems = items
                    cleanup.galleryChanged(lookup)
                    byId = lookup
                    visibleIds.value = lookup.keys
                }
                sections = groups
                scanned = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                resetGallery()
                access = app.photoAccess()
                scanFailed = true
            }
        }
    }

    private fun resetGallery() {
        cleanup.cancel()
        edit("")
        galleryItems = emptyList()
        sections = emptyList()
        byId = emptyMap()
        visibleIds.value = emptySet()
    }

    fun edit(value: String) {
        clearSimilar()
        query = value
        textOutcome = null
    }

    fun submit(value: String = query) {
        edit(value)
        if (scanned) runSearch { repository.search(value) }
    }

    fun findSimilar(item: GalleryMediaItem) {
        if (!scanned || item.mediaId !in visibleIds.value) return
        clearSimilar()
        similarSource = item
        runSearch { repository.findSimilar(item.mediaId) }
    }

    fun clearSimilar() {
        searchJob?.cancel()
        searching = false
        previewIndex = null
        similarSource = null
        similarOutcome = null
    }

    private fun runSearch(search: suspend () -> SearchOutcome) {
        searching = true
        searchJob = viewModelScope.launch {
            val result = try {
                search()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                SearchOutcome(emptyList(), 0, 0, false, "Search failed. Check Model & Diagnostics and try again.")
            } catch (_: LinkageError) {
                SearchOutcome(emptyList(), 0, 0, false, "Could not load ExecuTorch on this device.")
            }
            ensureActive()
            if (similarSource == null) textOutcome = result else similarOutcome = result
            searching = false
        }
    }

    fun preview(index: Int?) { previewIndex = index }
    fun index() { IndexScheduler.enqueueIncrementalIndex(app) }
    fun resume() { IndexScheduler.restartIncrementalIndex(app) }
    fun stop() { IndexScheduler.cancelIndexing(app) }
}
