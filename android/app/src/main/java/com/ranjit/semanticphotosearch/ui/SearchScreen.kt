package com.ranjit.semanticphotosearch.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.WorkInfo
import coil.compose.AsyncImage
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.media.MediaPermissionGate
import com.ranjit.semanticphotosearch.media.PhotoAccess

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: SearchViewModel = viewModel(),
    diagnostics: @Composable (Boolean) -> Unit,
) {
    var similarTab by rememberSaveable { mutableStateOf(false) }
    val trash = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.cleanup.finishTrash(it.resultCode == Activity.RESULT_OK)
    }
    val work by vm.work.collectAsStateWithLifecycle()
    val indexed by vm.indexedCount.collectAsStateWithLifecycle()
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var manageSelection by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(vm) {
        vm.refreshGallery()
        onPauseOrDispose { }
    }

    Scaffold(bottomBar = {
        if (vm.access != PhotoAccess.DENIED) {
            NavigationBar {
                NavigationBarItem(selected = !similarTab, onClick = { similarTab = false },
                    icon = { Icon(Icons.Default.Home, null) }, label = { Text("Photos") })
                NavigationBarItem(selected = similarTab, onClick = { similarTab = true },
                    icon = { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Similar") })
            }
        }
    }, topBar = {
        TopAppBar(
            title = {
                Column {
                    Text("Semantic Photo Search", style = MaterialTheme.typography.titleLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Offline · On this device", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            actions = {
                IconButton(onClick = { showDiagnostics = true }) {
                    Icon(Icons.Default.Info, contentDescription = "Model & Diagnostics")
                }
            },
        )
    }) { padding ->
        val content = Modifier.padding(padding).imePadding().fillMaxSize()
        if (vm.access == PhotoAccess.DENIED) {
            Column(content.verticalScroll(rememberScrollState()).padding(16.dp)) {
                MediaPermissionGate { _, _ -> LaunchedEffect(Unit) { vm.refreshGallery() } }
            }
        } else if (similarTab) {
            SimilarScreen(content, vm, indexed, work?.state?.isFinished == false,
                requestTrash = { vm.cleanup.requestTrash { trash.launch(it) } },
                findSimilar = { photo ->
                    similarTab = false
                    vm.findSimilar(photo)
                })
        } else {
            Gallery(content, vm, indexed, work) { manageSelection = true }
        }
    }

    if (manageSelection && vm.access == PhotoAccess.SELECTED) {
        ModalBottomSheet(onDismissRequest = { manageSelection = false; vm.refreshGallery() }) {
            Column(Modifier.padding(16.dp)) {
                MediaPermissionGate()
                Button(onClick = { manageSelection = false; vm.refreshGallery() }) { Text("Done") }
            }
        }
    }
    if (showDiagnostics) {
        ModalBottomSheet(
            onDismissRequest = { showDiagnostics = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Model & Diagnostics", style = MaterialTheme.typography.headlineSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show similarity scores", Modifier.weight(1f))
                    Switch(checked = vm.showScores, onCheckedChange = { vm.showScores = it })
                }
                if (vm.access != PhotoAccess.DENIED) {
                    Text("${indexed ?: "…"} / ${vm.galleryCount ?: "…"} photos indexed")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = vm::refreshGallery) { Text("Re-scan Gallery") }
                        FilledTonalButton(
                            onClick = { vm.index(); showDiagnostics = false },
                            enabled = vm.galleryCount != null && work?.state?.isFinished != false,
                        ) { Text(if ((indexed ?: 0) > 0) "Re-index" else "Index") }
                    }
                }
                HorizontalDivider()
                diagnostics(work?.state?.isFinished == false)
            }
        }
    }
    BackHandler(enabled = similarTab) { similarTab = false }
    BackHandler(enabled = !similarTab && vm.similarSource != null && vm.previewIndex == null) { vm.clearSimilar() }
    if (!similarTab && vm.galleryCount != null && vm.access != PhotoAccess.DENIED) {
        vm.previewIndex?.let { index ->
            Preview(vm.displayItems, index, vm.outcome?.results.orEmpty(), vm::preview, vm::findSimilar)
        }
    }
}

@Composable
private fun Gallery(
    modifier: Modifier,
    vm: SearchViewModel,
    indexed: Int?,
    work: WorkInfo?,
    manage: () -> Unit,
) {
    val ready = vm.galleryCount != null
    val source = vm.similarSource
    val outcome = vm.outcome
    val photos = vm.displayItems
    val sections = if (vm.browsing) vm.sections else null
    val homeGrid = rememberLazyGridState()
    val textGrid = rememberLazyGridState()
    val similarGrid = key(source?.mediaId) { rememberLazyGridState() }
    val grid = when {
        source != null -> similarGrid
        vm.browsing -> homeGrid
        else -> textGrid
    }
    val scores = remember(outcome) { outcome?.results.orEmpty().associate { it.mediaId to it.score } }
    val showScores = vm.showScores && !vm.browsing
    Column(modifier) {
        if (source != null && ready) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AsyncImage(model = source.contentUri, contentDescription = "Source photo",
                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop)
                Column(Modifier.weight(1f)) {
                    Text("Similar photos", style = MaterialTheme.typography.titleMedium)
                    Text(if (outcome == null) "Finding matches…" else "${photos.size} results · ${outcome.latencyMs} ms",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = vm::clearSimilar) { Text("Clear") }
            }
        }
        if (!ready) {
            if (vm.scanFailed) {
                Text("Couldn’t read your gallery. Check photo access and re-scan.", Modifier.padding(16.dp))
                TextButton(onClick = vm::refreshGallery) { Text("Re-scan Gallery") }
            } else LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = grid,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            item(key = "controls", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    if (source == null) SearchControls(vm, manage)
                    IndexBar(vm, indexed, work)
                    if (vm.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                    val message = when {
                        vm.searching -> null
                        outcome != null -> outcome.statusMessage
                        vm.galleryCount == 0 -> "No photos available. Add photos or check access."
                        !vm.browsing -> "Press Search to find photos on this device."
                        else -> null
                    }
                    message?.let { Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
                    if (source == null && outcome != null && outcome.searchedCount > 0) {
                        Text("${photos.size} results · ${outcome.searchedCount} searched · ${outcome.latencyMs} ms",
                            Modifier.padding(12.dp), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (sections != null) {
                for (section in sections) {
                    // A future-dated file can split a month into two sections around Today.
                    item(
                        key = "date-${section.title}-${photos[section.start].mediaId}",
                        contentType = "date", span = { GridItemSpan(maxLineSpan) },
                    ) {
                        Text(section.title, Modifier.padding(start = 12.dp, top = 14.dp, bottom = 7.dp),
                            style = MaterialTheme.typography.titleMedium)
                    }
                    items(section.count, key = { photos[section.start + it].mediaId }, contentType = { "photo" }) {
                        val position = section.start + it
                        Thumbnail(photos[position], null) { vm.preview(position) }
                    }
                }
            } else {
                itemsIndexed(photos, key = { _, photo -> photo.mediaId }, contentType = { _, _ -> "photo" }) { i, photo ->
                    Thumbnail(photo, if (showScores) scores[photo.mediaId] else null) { vm.preview(i) }
                }
            }
        }
    }
}

@Composable
private fun SearchControls(vm: SearchViewModel, manage: () -> Unit) {
    val focus = LocalFocusManager.current
    fun submit(text: String) {
        focus.clearFocus()
        vm.submit(text)
    }
    OutlinedTextField(
        value = vm.query, onValueChange = vm::edit,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), singleLine = true,
        placeholder = { Text("Describe a photo…") },
        shape = RoundedCornerShape(28.dp),
        leadingIcon = {
            IconButton(onClick = { submit(vm.query) }) { Icon(Icons.Default.Search, "Search") }
        },
        trailingIcon = {
            if (vm.query.isNotEmpty()) IconButton(onClick = { vm.edit("") }) {
                Icon(Icons.Default.Close, "Clear search")
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit(vm.query) }),
    )
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (label in listOf("Dog", "Sunset", "Screenshot", "Food", "Documents")) {
            item(key = label) {
                SuggestionChip(onClick = { submit(label) }, label = { Text(label) }, shape = RoundedCornerShape(20.dp))
            }
        }
    }
    if (vm.access == PhotoAccess.SELECTED) {
        TextButton(onClick = manage) { Text("Selected photos only · Manage access") }
    }
}

@Composable
private fun Thumbnail(photo: GalleryMediaItem, score: Float?, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(6.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick)) {
        AsyncImage(model = photo.contentUri, contentDescription = photo.displayName,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop)
        if (score != null) {
            Text("%.3f".format(score),
                Modifier.align(Alignment.BottomEnd).padding(5.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun IndexBar(vm: SearchViewModel, indexed: Int?, work: WorkInfo?) {
    val context = LocalContext.current
    val active = work?.state?.isFinished == false
    val data = if (active) work?.progress else work?.outputData
    val total = data?.getInt("total", 0) ?: 0
    val processed = data?.getInt("processed", 0) ?: 0
    val skipped = data?.getInt("skipped", 0) ?: 0
    val count = indexed ?: return
    val pending = (vm.galleryCount ?: 0) - count
    val skippedOnly = work?.state == WorkInfo.State.SUCCEEDED && pending == skipped
    if (!active && work?.state != WorkInfo.State.FAILED && work?.state != WorkInfo.State.CANCELLED &&
        (pending <= 0 || skippedOnly)
    ) return
    Surface(Modifier.padding(horizontal = 12.dp), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$count / ${vm.galleryCount ?: "…"} indexed", Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge)
                if (active) {
                    if (work?.state == WorkInfo.State.ENQUEUED) {
                        TextButton(onClick = vm::resume) { Text("Resume") }
                    }
                    OutlinedButton(onClick = vm::stop) { Text("Stop") }
                } else {
                    FilledTonalButton(onClick = vm::index, enabled = vm.galleryCount != null) {
                        Text(if (work?.state == WorkInfo.State.CANCELLED) "Resume" else "Index")
                    }
                }
            }
            val status = when (work?.state) {
                WorkInfo.State.ENQUEUED -> "Indexing queued"
                WorkInfo.State.RUNNING -> if (total == 0) "Checking for changes…"
                    else "$processed / $total processed · $skipped skipped"
                WorkInfo.State.CANCELLED -> "Stopped · Progress saved"
                WorkInfo.State.FAILED -> data?.getString("error") ?: "Indexing failed. Try again."
                else -> null
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (active) {
                val bar = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                if (total == 0) LinearProgressIndicator(bar)
                else LinearProgressIndicator(progress = { processed.toFloat() / total }, modifier = bar)
                if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    var asked by rememberSaveable { mutableStateOf(false) }
                    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                        asked = true
                    }
                    if (!asked) TextButton(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("Show progress in notifications")
                    }
                }
            }
        }
    }
}
