package com.ranjit.semanticphotosearch.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.WorkInfo
import coil.compose.AsyncImage
import com.ranjit.semanticphotosearch.media.MediaPermissionGate
import com.ranjit.semanticphotosearch.media.PhotoAccess
import com.ranjit.semanticphotosearch.search.SearchResultItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    vm: SearchViewModel = viewModel(),
    diagnostics: @Composable (Boolean) -> Unit,
) {
    val work by vm.work.collectAsStateWithLifecycle()
    val indexed by vm.indexedCount.collectAsStateWithLifecycle()
    var showDiagnostics by rememberSaveable { mutableStateOf(false) }
    var manageSelection by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(vm) {
        vm.refreshGallery()
        onPauseOrDispose { }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = {
                Text("Semantic Photo Search", style = MaterialTheme.typography.titleLarge)
                Text("●  Offline · On this device", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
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
        ModalBottomSheet(onDismissRequest = { showDiagnostics = false }) {
            diagnostics(work?.state?.isFinished == false)
        }
    }
    if (vm.galleryCount != null && vm.access != PhotoAccess.DENIED) {
        vm.selectedResult?.let { Preview(it) { vm.preview(null) } }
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
    val ready = vm.galleryCount != null && indexed != null
    val outcome = vm.outcome.takeIf { ready }
    val results = outcome?.results.orEmpty()
    val focus = LocalFocusManager.current
    fun submit(text: String) {
        focus.clearFocus()
        vm.submit(text)
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                OutlinedTextField(
                    value = vm.query, onValueChange = vm::edit,
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Describe a photo…") },
                    shape = RoundedCornerShape(20.dp),
                    leadingIcon = {
                        IconButton(onClick = { submit(vm.query) }, enabled = ready) {
                            Icon(Icons.Default.Search, "Search")
                        }
                    },
                    trailingIcon = {
                        if (vm.query.isNotEmpty()) IconButton(onClick = { vm.edit("") }) {
                            Icon(Icons.Default.Close, "Clear search")
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit(vm.query) }),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    for (label in listOf("Dog", "Sunset", "Screenshot", "Food", "Documents")) {
                        SuggestionChip(onClick = { submit(label) }, label = { Text(label) }, enabled = ready)
                    }
                }
                if (vm.access == PhotoAccess.SELECTED) {
                    TextButton(onClick = manage) { Text("Selected photos only · Manage access") }
                }
                IndexBar(vm, indexed, work)
                if (vm.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                val message = when {
                    vm.scanFailed -> "Couldn’t read your gallery. Check photo access and re-scan."
                    !ready -> "Checking your photo library…"
                    vm.searching -> "Searching on this device…"
                    vm.statusMessage != null -> vm.statusMessage
                    vm.galleryCount == 0 -> "No photos available. Add photos or check access."
                    indexed == 0 -> "No photos indexed yet. Tap Index to get started."
                    outcome == null -> "Try a description like “a dog on the beach”."
                    else -> null
                }
                message?.let {
                    Text(it, Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyLarge)
                }
                if (outcome != null && outcome.searchedCount > 0) {
                    Text("${results.size} results · ${outcome.searchedCount} searched · ${outcome.latencyMs} ms",
                        Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(results, key = { it.mediaId }, contentType = { "photo_result" }) { photo ->
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant).clickable { vm.preview(photo) }) {
                AsyncImage(
                    model = photo.contentUri, contentDescription = "Photo with similarity %.3f".format(photo.score),
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop,
                )
                Text("%.3f".format(photo.score),
                    Modifier.align(Alignment.BottomEnd).padding(5.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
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
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${indexed ?: "…"} / ${vm.galleryCount ?: "…"} indexed", Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge)
                if (active) {
                    if (work?.state == WorkInfo.State.ENQUEUED) {
                        TextButton(onClick = vm::resume) { Text("Resume") }
                    }
                    OutlinedButton(onClick = vm::stop) { Text("Stop") }
                } else {
                    TextButton(onClick = vm::refreshGallery) { Text("Re-scan") }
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
                WorkInfo.State.SUCCEEDED -> if (skipped > 0) "Finished · $skipped skipped" else null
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

@Composable
private fun Preview(photo: SearchResultItem, close: () -> Unit) {
    val context = LocalContext.current
    var error by remember(photo) { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = close) { Icon(Icons.Default.Close, "Close preview", tint = Color.White) }
                Text("Similarity %.4f".format(photo.score), color = Color.White)
            }
            AsyncImage(model = photo.contentUri, contentDescription = "Selected photo",
                modifier = Modifier.fillMaxWidth().weight(1f), contentScale = ContentScale.Fit,
                onError = { error = "Photo unavailable. Check access and re-scan." })
            error?.let { Text(it, color = Color.White) }
            Button(modifier = Modifier.fillMaxWidth(), onClick = {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(photo.contentUri), "image/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    context.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    error = "No gallery app available."
                } catch (_: SecurityException) {
                    error = "Photo access changed. Please re-scan."
                }
            }) { Text("Open in Gallery") }
        }
    }
}
