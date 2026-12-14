package com.ranjit.semanticphotosearch.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.ranjit.semanticphotosearch.media.GalleryMediaItem
import com.ranjit.semanticphotosearch.search.SearchResultItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun Preview(
    photos: List<GalleryMediaItem>,
    initialIndex: Int,
    scores: List<SearchResultItem>,
    onPage: (Int?) -> Unit,
    onSimilar: (GalleryMediaItem) -> Unit,
) {
    if (initialIndex !in photos.indices) return
    val context = LocalContext.current
    val pager = rememberPagerState(initialPage = initialIndex) { photos.size }
    val photo = photos[pager.currentPage]
    val metadata = remember(photo, scores) {
        val date = Instant.ofEpochSecond(photo.dateModified).atZone(ZoneId.systemDefault())
        val formatted = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(date)
        val score = scores.firstOrNull { it.mediaId == photo.mediaId }?.score
        "$formatted · ${Formatter.formatShortFileSize(context, photo.fileSize)}" +
            (score?.let { " · Cosine %.3f".format(it) } ?: "")
    }
    var overlays by remember { mutableStateOf(true) }
    var error by remember(photo.mediaId) { mutableStateOf<String?>(null) }
    LaunchedEffect(pager.settledPage) { onPage(pager.settledPage) }

    fun open(share: Boolean) {
        try {
            openPhoto(context, photo, share)
        } catch (_: ActivityNotFoundException) {
            error = "No compatible app available."
        } catch (_: SecurityException) {
            error = "Photo access changed. Please re-scan."
        }
    }

    Dialog(
        onDismissRequest = { onPage(null) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val shade = Color.Black.copy(alpha = 0.72f)
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pager, modifier = Modifier.fillMaxSize(),
                key = { photos[it].mediaId },
            ) { page ->
                ZoomPhoto(photos[page], active = page == pager.settledPage) { overlays = !overlays }
            }
            if (overlays) {
                Row(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().background(shade)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = { onPage(null) }) {
                        Icon(Icons.Default.Close, "Close preview", tint = Color.White)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(photo.displayName, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall)
                        Text(metadata, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("${pager.currentPage + 1} / ${photos.size}", color = Color.White,
                        style = MaterialTheme.typography.labelSmall)
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(shade)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
                ) {
                    error?.let { Text(it, Modifier.padding(12.dp), color = Color.White) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        ViewerAction(Icons.Default.Search, "Find Similar") { onSimilar(photo) }
                        ViewerAction(Icons.Default.Share, "Share") { open(true) }
                        ViewerAction(Icons.AutoMirrored.Filled.ArrowForward, "Open in Gallery") { open(false) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ViewerAction(icon: ImageVector, label: String, action: () -> Unit) {
    Column(
        Modifier.weight(1f).clickable(onClick = action).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White)
        Text(label, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoomPhoto(photo: GalleryMediaItem, active: Boolean, toggleChrome: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var imageSize by remember { mutableStateOf(IntSize.Zero) }
    var failed by remember { mutableStateOf(false) }
    fun transform(newScale: Float, translation: Offset) {
        scale = newScale.coerceIn(1f, 5f)
        // Bound panning by the fitted photo, excluding the empty margins around it.
        val fit = minOf(size.width.toFloat() / imageSize.width.coerceAtLeast(1),
            size.height.toFloat() / imageSize.height.coerceAtLeast(1))
        val dx = ((imageSize.width * fit * scale - size.width) / 2).coerceAtLeast(0f)
        val dy = ((imageSize.height * fit * scale - size.height) / 2).coerceAtLeast(0f)
        offset = Offset(translation.x.coerceIn(-dx, dx), translation.y.coerceIn(-dy, dy))
    }
    LaunchedEffect(active) { if (!active) transform(1f, Offset.Zero) }
    val gestures = rememberTransformableState { zoom, pan, _ ->
        transform(scale * zoom, offset * zoom + pan)
    }
    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
            // Hand single-finger drags to the pager at 1x. Two fingers can still start a pinch.
            .transformable(state = gestures, canPan = { scale > 1f }, enabled = active)
            .pointerInput(photo.mediaId) {
                detectTapGestures(
                    onTap = { toggleChrome() },
                    onDoubleTap = { point ->
                        if (scale > 1f) transform(1f, Offset.Zero)
                        else transform(2.5f, (Offset(size.width / 2f, size.height / 2f) - point) * 1.5f)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = photo.contentUri, contentDescription = photo.displayName,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
            contentScale = ContentScale.Fit,
            onSuccess = { state ->
                val drawable = state.result.drawable
                imageSize = IntSize(drawable.intrinsicWidth, drawable.intrinsicHeight)
                transform(scale, offset)
            },
            onError = { failed = true },
        )
        if (failed) Text("Photo unavailable. Check access and re-scan.", color = Color.White)
    }
}

private fun openPhoto(context: Context, photo: GalleryMediaItem, share: Boolean) {
    val uri = photo.contentUri
    val type = context.contentResolver.getType(uri) ?: "image/*"
    val intent = if (share) {
        Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
    } else {
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
    }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(if (share) Intent.createChooser(intent, "Share photo") else intent)
}
