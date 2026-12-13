package com.ranjit.semanticphotosearch.media

import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class PhotoAccess { FULL, SELECTED, DENIED }

private fun photoPermissions() = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES)
    else -> arrayOf(READ_EXTERNAL_STORAGE)
}

internal fun Context.photoAccess(): PhotoAccess {
    fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    return when {
        granted(photoPermissions().first()) -> PhotoAccess.FULL
        Build.VERSION.SDK_INT >= 34 && granted(READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoAccess.SELECTED
        else -> PhotoAccess.DENIED
    }
}

@Composable
fun MediaPermissionGate(
    controls: @Composable (galleryCount: Int, selectedIds: Set<Long>?) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    var access by remember { mutableStateOf(context.photoAccess()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }

    fun refresh() {
        access = context.photoAccess()
        revision++
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        requested = true
        refresh()
    }
    // The selected set can change in Settings even if the grant stays partial.
    LifecycleResumeEffect(context) {
        refresh()
        onPauseOrDispose { }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Photo library", style = MaterialTheme.typography.titleMedium)
            if (access == PhotoAccess.DENIED) {
                Text("All photo indexing and search runs offline on your device. Allow access to count your photos.")
                Button(onClick = { launcher.launch(photoPermissions()) }) {
                    Text("Allow photo access")
                }
                if (requested) {
                    TextButton(onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)),
                        )
                    }) { Text("Open app settings") }
                }
            } else {
                if (access == PhotoAccess.SELECTED) {
                    Text("Only selected photos are visible.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { launcher.launch(photoPermissions()) }) {
                        Text("Manage selected photos")
                    }
                }
                var count by remember(revision) { mutableStateOf<Int?>(null) }
                var selectedIds by remember(revision) { mutableStateOf<Set<Long>?>(null) }
                var failed by remember(revision) { mutableStateOf(false) }
                LaunchedEffect(revision) {
                    try {
                        val selection = if (access == PhotoAccess.SELECTED) mutableSetOf<Long>() else null
                        val scanned = withContext(Dispatchers.IO) {
                            if (selection == null) MediaStoreScanner.scan(context.contentResolver)
                            else MediaStoreScanner.scan(context.contentResolver) { selection.add(it.mediaId) }
                        }
                        selectedIds = selection
                        count = scanned
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: RuntimeException) {
                        access = context.photoAccess()
                        failed = true
                    }
                }
                Text(when {
                    failed -> "Couldn’t scan your photos. Check access and try again."
                    count == null -> "Scanning photos…"
                    count == 1 -> "1 photo available"
                    else -> "$count photos available"
                })
                TextButton(onClick = { refresh() }, enabled = failed || count != null) {
                    Text("Re-scan")
                }
                count?.let { controls(it, selectedIds) }
            }
        }
    }
}
