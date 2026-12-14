package com.ranjit.semanticphotosearch.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.media.MediaTrashHelper
import com.ranjit.semanticphotosearch.similarity.*

private fun storage(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1e9)
    bytes in 1..9999 -> "<0.01 MB"
    else -> "%.2f MB".format(bytes / 1e6)
}

private val SimilarityTier.label get() = when (this) {
    SimilarityTier.EXACT -> "Exact"
    SimilarityTier.COMPRESSED -> "Compressed"
    SimilarityTier.BURST_SIMILAR -> "Bursts"
}

@Composable
internal fun SimilarScreen(
    modifier: Modifier,
    vm: SearchViewModel,
    indexed: Int?,
    indexing: Boolean,
    requestTrash: () -> Unit,
    findSimilar: (GalleryMediaItem) -> Unit,
) {
    val tab = vm.cleanup
    val state = tab.state
    val report = tab.report
    val selected = tab.selectedIds
    val scanning = state is ScanState.Scanning
    val ready = vm.galleryCount != null
    var preview by remember(report) { mutableStateOf<Pair<SimilarityGroup, Int>?>(null) }
    var confirming by remember(report) { mutableStateOf(false) }

    Column(modifier) {
        LazyColumn(
            Modifier.weight(1f), contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "summary") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Similar", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                        if (scanning) OutlinedButton(onClick = tab::cancel) { Text("Cancel") }
                        else Button(
                            onClick = { tab.scan(vm.galleryItems) },
                            enabled = ready && !tab.processing && vm.galleryItems.isNotEmpty(),
                        ) { Text("Scan for Similar") }
                    }
                    if (!ready) {
                        if (vm.scanFailed) TextButton(onClick = vm::refreshGallery) { Text("Re-scan Gallery") }
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else if (vm.galleryItems.isEmpty()) {
                        Text("No accessible photos. Check your gallery permissions.")
                    } else if (indexed != null && indexed < vm.galleryItems.size) {
                        Text("$indexed of ${vm.galleryItems.size} indexed. Exact checks cover all visible photos. " +
                            "Finish indexing for the other two checks.", style = MaterialTheme.typography.bodySmall)
                    }
                    when (state) {
                        is ScanState.Scanning -> {
                            val p = state.progress
                            Text("${p.stage}  ·  ${p.completed} / ${p.total}")
                            if (p.total == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else LinearProgressIndicator({ p.completed.toFloat() / p.total }, Modifier.fillMaxWidth())
                        }
                        is ScanState.Error -> Text(state.message, color = MaterialTheme.colorScheme.error)
                        ScanState.Idle -> if (ready) ScanGuide()
                        is ScanState.Ready -> if (ready) Summary(state.report, tab)
                    }
                    tab.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    if (!MediaTrashHelper.supported) Text(MediaTrashHelper.MANUAL)
                }
            }
            if (report != null && ready) {
                val groups = report.groupsFor(tab.tier)
                if (groups.isEmpty()) item { Text("No groups found in this category.") }
                items(groups, key = { it.id }, contentType = { "group" }) { group ->
                    GroupCard(group, selected, tab::toggle) { preview = group to it }
                }
            }
        }
        if (ready && report != null && selected.isNotEmpty() && MediaTrashHelper.supported) {
            val bytes = selected.sumOf { report.photos.getValue(it).fileSize }
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(if (indexing) "Wait for indexing to finish before cleanup."
                        else "Photos can usually be restored from Trash for 30 days.",
                        style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { confirming = true },
                            enabled = !tab.processing && !indexing,
                            modifier = Modifier.weight(1f),
                        ) { Text("Move ${selected.size} photos to Trash (${storage(bytes)})") }
                        TextButton(onClick = { tab.selectSuggested(false) }, enabled = !tab.processing) { Text("Clear") }
                    }
                }
            }
            if (confirming) {
                AlertDialog(
                    onDismissRequest = { confirming = false },
                    title = { Text("Review all categories") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (tier in SimilarityTier.entries) {
                                val count = report.groupsFor(tier).sumOf { g -> g.items.count { it.mediaId in selected } }
                                Text("${tier.label} · $count selected")
                            }
                            if (selected.any { it in report.keepIds }) {
                                Text("Your selection includes a Best photo.", color = MaterialTheme.colorScheme.error)
                            }
                            Text("Resized photos and bursts can include different moments. Check each group before confirming with Android.")
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = !indexing, onClick = { confirming = false; requestTrash() }) {
                            Text("Continue")
                        }
                    },
                    dismissButton = { TextButton(onClick = { confirming = false }) { Text("Go back") } },
                )
            }
        }
    }
    if (ready) preview?.let { (group, index) ->
        val photos = remember(group) {
            group.items.map {
                GalleryMediaItem(it.mediaId, Uri.parse(it.contentUri), it.dateModified, it.fileSize,
                    it.displayName, it.width, it.height)
            }
        }
        Preview(photos, index, emptyList(), { page -> preview = page?.let { group to it } }, findSimilar)
    }
}

@Composable
private fun ScanGuide() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Review your photos offline", style = MaterialTheme.typography.titleMedium)
            Text("Exact copies share the same file contents.")
            Text("Compressed copies look alike after resizing.")
            Text("Bursts show similar scenes or moments close together.")
            Text("The first scan also checks older thumbnails. You can cancel and reuse saved hashes later.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Summary(report: SimilarityReport, tab: SimilarTabState) {
    val any = tab.selectedIds.isNotEmpty()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${storage(report.totalReclaimableBytes)} reclaimable", style = MaterialTheme.typography.titleLarge)
            Text("${report.groups.size} groups · ${report.scannedPhotos} photos · %.1f s".format(report.durationMs / 1000f))
        }
    }
    if (report.groups.isNotEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Review all three categories", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { tab.selectSuggested(!any) }, enabled = !tab.processing) {
                Text(if (any) "Deselect all" else "Select suggested")
            }
        }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(SimilarityTier.entries.toList()) { tier ->
            FilterChip(selected = tier == tab.tier, onClick = { tab.tier = tier },
                label = { Text("${tier.label} (${report.groupsFor(tier).size})") })
        }
    }
}

@Composable
private fun GroupCard(
    group: SimilarityGroup,
    selected: Set<Long>,
    toggle: (Long) -> Unit,
    preview: (Int) -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Text("${group.items.size} photos · ${storage(group.reclaimableBytes)} reclaimable",
            Modifier.padding(start = 12.dp, top = 12.dp), style = MaterialTheme.typography.titleSmall)
        LazyRow(contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(group.items, key = { _, photo -> photo.mediaId }) { index, photo ->
                Column(Modifier.width(146.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).clickable { preview(index) }) {
                        AsyncImage(model = photo.contentUri, contentDescription = photo.displayName,
                            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        if (photo.isRecommendedKeep) {
                            Text("Best", Modifier.padding(7.dp).background(Color.Black.copy(alpha = .7f), CircleShape)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                                color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                        Checkbox(checked = photo.mediaId in selected, onCheckedChange = { toggle(photo.mediaId) },
                            modifier = Modifier.align(Alignment.TopEnd).background(Color.Black.copy(alpha = .42f),
                                RoundedCornerShape(bottomStart = 14.dp)),
                            colors = CheckboxDefaults.colors(uncheckedColor = Color.White))
                    }
                    val size = if (photo.width > 0 && photo.height > 0) "${photo.width}×${photo.height} · " else ""
                    Text(size + storage(photo.fileSize), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
