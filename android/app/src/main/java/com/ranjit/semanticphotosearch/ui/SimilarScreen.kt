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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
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
    skipped: Int,
    indexing: Boolean,
    diagnostics: () -> Unit,
    requestTrash: () -> Unit,
    findSimilar: (GalleryMediaItem) -> Unit,
) {
    val tab = vm.cleanup
    val state = tab.state
    val report = tab.report
    val selected = tab.selectedIds
    val categoryName = when (tab.tier) {
        SimilarityTier.EXACT -> if (selected.size == 1) "Exact copy" else "Exact copies"
        SimilarityTier.COMPRESSED -> if (selected.size == 1) "Compressed copy" else "Compressed copies"
        SimilarityTier.BURST_SIMILAR -> if (selected.size == 1) "Burst photo" else "Burst photos"
    }
    val scanning = state is ScanState.Scanning
    val ready = vm.galleryCount != null
    var preview by remember(report) { mutableStateOf<Pair<SimilarityGroup, Int>?>(null) }
    var confirming by remember(report, tab.tier) { mutableStateOf(false) }

    Column(modifier) {
        LazyColumn(
            Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "summary") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Clean up", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                        if (scanning) OutlinedButton(onClick = tab::cancel) { Text("Cancel") }
                        else Button(
                            onClick = { tab.scan(vm.galleryItems, indexed ?: 0) },
                            enabled = ready && !tab.processing && vm.galleryItems.isNotEmpty(),
                        ) { Text("Scan") }
                        IconButton(onClick = diagnostics) {
                            Icon(Icons.Default.Info, "Model & Diagnostics")
                        }
                    }
                    if (!ready) {
                        if (vm.scanFailed) TextButton(onClick = vm::refreshGallery) { Text("Re-scan Gallery") }
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else if (vm.galleryItems.isEmpty()) {
                        Text("No accessible photos. Check your gallery permissions.")
                    } else if (indexed != null && !indexComplete(indexed, skipped, vm.galleryItems.size)) {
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
                        ) { Text("Move ${selected.size} $categoryName to Trash (${storage(bytes)})") }
                        TextButton(onClick = { tab.selectSuggested(false) }, enabled = !tab.processing) { Text("Clear") }
                    }
                }
            }
            if (confirming) {
                AlertDialog(
                    onDismissRequest = { confirming = false },
                    title = { Text("Move ${selected.size} $categoryName to Trash?") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (selected.any { it in report.keepIds }) {
                                Text("Your selection includes a Best photo.", color = MaterialTheme.colorScheme.error)
                            }
                            Text(if (tab.tier == SimilarityTier.EXACT) "Only the checked exact copies will move."
                                else "Similar photos may show different moments. Review the selected photos before confirming with Android.")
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
    Text("Find identical files, resized copies and bursts on this device.",
        style = MaterialTheme.typography.bodyLarge)
    Text("Only exact copies are preselected. Review each category before moving photos to Trash.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Summary(report: SimilarityReport, tab: SimilarTabState) {
    val any = tab.selectedIds.isNotEmpty()
    val saved = tab.savedAtEpochMs ?: return
    val age by produceState(0L, saved) {
        while (true) {
            value = (System.currentTimeMillis() - saved).coerceAtLeast(0L) / 60_000
            delay(60_000)
        }
    }
    val elapsed = when {
        age == 0L -> "just now"
        age < 60 -> "${age}m ago"
        age < 1440 -> "${age / 60}h ago"
        else -> "${age / 1440}d ago"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${storage(report.totalReclaimableBytes)} reclaimable · ${report.groups.size} groups",
                style = MaterialTheme.typography.labelLarge)
            Text("Scanned $elapsed" + if (tab.libraryChanged) " · Library changed · Scan to update" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (report.groupsFor(tab.tier).isNotEmpty()) {
            TextButton(onClick = { tab.selectSuggested(!any) }, enabled = !tab.processing) {
                Text(if (any) "Clear" else "Select suggested", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        val tiers = SimilarityTier.entries
        tiers.forEachIndexed { index, tier ->
            SegmentedButton(
                selected = tier == tab.tier, onClick = { tab.tier = tier },
                enabled = !tab.processing,
                shape = SegmentedButtonDefaults.itemShape(index, tiers.size),
                icon = {},
            ) {
                Text("${tier.label} (${report.groupsFor(tier).size})", style = MaterialTheme.typography.labelSmall,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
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
                    val dimensions = if (photo.width > 0 && photo.height > 0)
                        "${photo.width}×${photo.height}" else "Unknown size"
                    Column {
                        Text(dimensions, style = MaterialTheme.typography.labelMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(storage(photo.fileSize), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
