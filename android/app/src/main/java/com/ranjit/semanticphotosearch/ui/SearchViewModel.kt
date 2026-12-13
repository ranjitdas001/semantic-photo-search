package com.ranjit.semanticphotosearch.ui

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ranjit.semanticphotosearch.data.db.AppDatabase
import com.ranjit.semanticphotosearch.media.MediaStoreScanner
import com.ranjit.semanticphotosearch.media.PhotoAccess
import com.ranjit.semanticphotosearch.media.photoAccess
import com.ranjit.semanticphotosearch.ml.ClipEncoderManager
import com.ranjit.semanticphotosearch.search.*
import com.ranjit.semanticphotosearch.worker.IndexScheduler
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class SearchViewModel(private val app: Application) : AndroidViewModel(app) {
    private val encoder = ClipEncoderManager(app)
    private val visibleIds = MutableStateFlow<Set<Long>>(emptySet())
    private val repository = SemanticSearchRepository(
        rows = AppDatabase.getInstance(app).photoEmbeddingDao().observeAll(),
        scope = viewModelScope,
        visibleIds = visibleIds,
        validator = { QueryValidator.fromAssets(app.assets) },
        encodeText = encoder::encodeText,
    )
    val indexedCount = repository.indexedCount
    val work = IndexScheduler.observeWorkInfo(app).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    internal var access by mutableStateOf(app.photoAccess())
        private set
    var galleryCount by mutableStateOf<Int?>(null)
        private set
    var scanFailed by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var searching by mutableStateOf(false)
        private set
    var outcome by mutableStateOf<SearchOutcome?>(null)
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set
    var selectedResult by mutableStateOf<SearchResultItem?>(null)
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
        galleryCount = null
        scanFailed = false
        if (access == PhotoAccess.DENIED) {
            visibleIds.value = emptySet()
            edit("")
            return
        }
        scanJob = viewModelScope.launch {
            try {
                // Recheck both full and partial grants. A photo can disappear while the app is paused.
                val ids = withContext(Dispatchers.IO) {
                    buildSet<Long> { MediaStoreScanner.scan(app.contentResolver) { add(it.mediaId) } }
                }
                if (ids != visibleIds.value) {
                    visibleIds.value = ids
                    edit(query)
                }
                galleryCount = ids.size
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                visibleIds.value = emptySet()
                edit(query)
                access = app.photoAccess()
                scanFailed = true
            }
        }
    }

    fun edit(value: String) {
        searchJob?.cancel()
        query = value
        searching = false
        outcome = null
        statusMessage = null
        selectedResult = null
    }

    fun submit(value: String = query) {
        edit(value)
        if (galleryCount == null) return
        searching = true
        searchJob = viewModelScope.launch {
            try {
                val result = repository.search(value)
                outcome = result
                statusMessage = result.statusMessage
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                statusMessage = "Search failed. Check Model & Diagnostics and try again."
            } catch (_: LinkageError) {
                statusMessage = "Could not load ExecuTorch on this device."
            } finally {
                if (isActive) searching = false
            }
        }
    }

    fun preview(item: SearchResultItem?) { selectedResult = item }
    fun index() { IndexScheduler.enqueueIncrementalIndex(app) }
    fun resume() { IndexScheduler.restartIncrementalIndex(app) }
    fun stop() { IndexScheduler.cancelIndexing(app) }
}
