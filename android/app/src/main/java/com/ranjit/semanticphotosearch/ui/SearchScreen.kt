package com.ranjit.semanticphotosearch.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.widget.Toast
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.WorkInfo
import coil.compose.AsyncImage
import com.ranjit.semanticphotosearch.R
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.media.MediaPermissionGate
import com.ranjit.semanticphotosearch.media.PhotoAccess
import com.ranjit.semanticphotosearch.media.MediaTrashHelper

@Composable
internal fun OptionsButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(Icons.Default.MoreVert, contentDescription = "Options", modifier = Modifier.rotate(90f))
    }
}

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
    val photoTrash = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.finishPhotoTrash(it.resultCode == Activity.RESULT_OK)
    }
    val work by vm.work.collectAsStateWithLifecycle()
    val skipped = work?.takeIf { it.state == WorkInfo.State.SUCCEEDED }?.outputData?.getInt("skipped", 0) ?: 0
    val indexed by vm.indexedCount.collectAsStateWithLifecycle()
    var showOptions by rememberSaveable { mutableStateOf(false) }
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
                NavigationBarItem(selected = similarTab, onClick = { vm.clearPhotoSelection(); similarTab = true },
                    icon = { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Similar") })
            }
        }
    }) { padding ->
        val content = Modifier.padding(padding).imePadding().fillMaxSize()
        if (vm.access == PhotoAccess.DENIED) {
            Column(content.verticalScroll(rememberScrollState()).padding(16.dp)) {
                OptionsButton(onClick = { showOptions = true }, modifier = Modifier.align(Alignment.End))
                MediaPermissionGate { _, _ -> LaunchedEffect(Unit) { vm.refreshGallery() } }
            }
        } else if (similarTab) {
            SimilarScreen(content, vm, indexed, skipped, work?.state?.isFinished == false,
                onOptions = { showOptions = true },
                requestTrash = { vm.cleanup.requestTrash { trash.launch(it) } },
                findSimilar = { photo ->
                    similarTab = false
                    vm.findSimilar(photo)
                })
        } else {
            Gallery(content, vm, indexed, skipped, work,
                onOptions = { showOptions = true },
                manage = { manageSelection = true },
                trash = { photoTrash.launch(it) })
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
    if (showOptions) {
        ModalBottomSheet(
            onDismissRequest = { showOptions = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Image(painterResource(R.drawable.ic_visora_mark), contentDescription = null,
                        modifier = Modifier.size(40.dp))
                    Column {
                        Text("Visora", style = MaterialTheme.typography.titleLarge)
                        Text("Offline · On this device", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (vm.access != PhotoAccess.DENIED) {
                    Text("${indexed ?: "…"} / ${vm.galleryCount ?: "…"} photos indexed")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = vm::refreshGallery) { Text("Re-scan Gallery") }
                        FilledTonalButton(
                            onClick = { vm.index(); showOptions = false },
                            enabled = vm.galleryCount != null && work?.state?.isFinished != false,
                        ) { Text(if ((indexed ?: 0) > 0) "Re-index" else "Index") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show similarity scores", Modifier.weight(1f))
                    Switch(checked = vm.showScores, onCheckedChange = { vm.showScores = it })
                }
                HorizontalDivider()
                diagnostics(work?.state?.isFinished == false)
            }
        }
    }
    BackHandler(enabled = similarTab) { similarTab = false }
    BackHandler(enabled = !similarTab && vm.similarSource != null && vm.previewIndex == null) { vm.clearSimilar() }
    BackHandler(enabled = vm.selectedPhotoIds.isNotEmpty()) { vm.clearPhotoSelection() }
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
    skipped: Int,
    work: WorkInfo?,
    onOptions: () -> Unit,
    manage: () -> Unit,
    trash: (androidx.activity.result.IntentSenderRequest) -> Unit,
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
        if (vm.selectedPhotoIds.isNotEmpty() && ready) {
            SelectionBar(vm, trash)
        } else if (source == null) {
            SearchControls(vm, onOptions, manage)
        } else if (ready) {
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
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item(key = "controls", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    IndexBar(vm, indexed, skipped, work)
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
                        Thumbnail(vm, photos[position], null) { vm.preview(position) }
                    }
                }
            } else {
                itemsIndexed(photos, key = { _, photo -> photo.mediaId }, contentType = { _, _ -> "photo" }) { i, photo ->
                    Thumbnail(vm, photo, if (showScores) scores[photo.mediaId] else null) { vm.preview(i) }
                }
            }
        }
    }
}

@Composable
private fun SearchControls(vm: SearchViewModel, onOptions: () -> Unit, manage: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun submit(text: String) {
        focus.clearFocus()
        vm.submit(text)
    }
    val colors = MaterialTheme.colorScheme
    TextField(
        value = vm.query, onValueChange = vm::edit,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .onFocusChanged { focused = it.isFocused },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh,
            unfocusedContainerColor = colors.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
        singleLine = true,
        placeholder = { Text("Search Visora…") },
        shape = RoundedCornerShape(28.dp),
        leadingIcon = {
            IconButton(onClick = { submit(vm.query) }) { Icon(Icons.Default.Search, "Search") }
        },
        trailingIcon = {
            if (vm.query.isNotEmpty()) IconButton(onClick = { vm.edit("") }) {
                Icon(Icons.Default.Close, "Clear search")
            } else OptionsButton(onClick = {
                focus.clearFocus()
                onOptions()
            })
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit(vm.query) }),
    )
    if (focused || vm.query.isNotBlank() || vm.outcome != null) LazyRow(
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
private fun SelectionBar(vm: SearchViewModel, trash: (androidx.activity.result.IntentSenderRequest) -> Unit) {
    val context = LocalContext.current
    fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = vm::clearPhotoSelection) { Icon(Icons.Default.Close, "Clear selection") }
        Text("${vm.selectedPhotoIds.size} selected", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = {
            try {
                val intent = photoShareIntent(vm.selectedPhotos.map { it.contentUri })
                context.startActivity(Intent.createChooser(intent, "Share photos"))
            } catch (_: Exception) {
                message("Couldn’t share these photos. Check access or select fewer photos.")
            }
        }) { Icon(Icons.Default.Share, "Share selected photos") }
        IconButton(enabled = !vm.cleanup.processing, onClick = {
            if (!MediaTrashHelper.supported) {
                message(MediaTrashHelper.MANUAL)
            } else try {
                val selected = vm.selectedPhotos
                val request = MediaTrashHelper.request(context.contentResolver, selected.map { it.contentUri })
                vm.rememberTrashRequest(selected.map { it.mediaId }.toLongArray())
                trash(request)
            } catch (_: Exception) {
                vm.finishPhotoTrash(false)
                message("Couldn’t open Trash. Check access or select fewer photos.")
            }
        }) { Icon(Icons.Default.Delete, "Move to Trash") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumbnail(vm: SearchViewModel, photo: GalleryMediaItem, score: Float?, onClick: () -> Unit) {
    val selected = photo.mediaId in vm.selectedPhotoIds
    val shape = RoundedCornerShape(4.dp)
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape)
        .background(colors.surfaceVariant)
        .combinedClickable(
            onLongClick = { vm.enterSelection(photo.mediaId) },
            onClick = {
                if (vm.selectedPhotoIds.isEmpty()) onClick() else vm.togglePhotoSelection(photo.mediaId)
            },
        )
        .then(if (selected) Modifier.border(2.dp, colors.primary, shape).padding(4.dp).clip(shape) else Modifier)) {
        AsyncImage(model = photo.contentUri, contentDescription = photo.displayName,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop)
        if (selected) {
            Icon(Icons.Default.Check, "Selected", tint = colors.onPrimary,
                modifier = Modifier.align(Alignment.TopEnd).padding(5.dp)
                    .background(colors.primary, androidx.compose.foundation.shape.CircleShape).padding(3.dp).size(18.dp))
        }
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
private fun IndexBar(vm: SearchViewModel, indexed: Int?, succeededSkips: Int, work: WorkInfo?) {
    val context = LocalContext.current
    val active = work?.state?.isFinished == false
    val data = if (active) work?.progress else work?.outputData
    val total = data?.getInt("total", 0) ?: 0
    val processed = data?.getInt("processed", 0) ?: 0
    val skipped = data?.getInt("skipped", 0) ?: 0
    val count = indexed ?: return
    if (!active && work?.state != WorkInfo.State.FAILED && work?.state != WorkInfo.State.CANCELLED &&
        indexComplete(count, succeededSkips, vm.galleryCount ?: 0)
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
