package com.ranjit.semanticphotosearch

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.WorkInfo
import com.ranjit.semanticphotosearch.data.db.AppDatabase
import com.ranjit.semanticphotosearch.media.MediaPermissionGate
import com.ranjit.semanticphotosearch.ml.ClipEncoderManager
import com.ranjit.semanticphotosearch.ml.cosineSimilarity
import com.ranjit.semanticphotosearch.worker.IndexScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import kotlin.math.abs

private val assetsToCheck = listOf(
    "clip_image_xnnpack.pte", "clip_text_xnnpack.pte", "vocab.json", "merges.txt",
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            var lastRestartedId: UUID? = null
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // Read once per foreground entry. REPLACE itself emits a new ENQUEUED ID.
                val job = IndexScheduler.observeWorkInfo(applicationContext).first()
                if (job?.state == WorkInfo.State.ENQUEUED && job.id != lastRestartedId) {
                    lastRestartedId = job.id
                    IndexScheduler.restartIncrementalIndex(applicationContext)
                }
            }
        }
        setContent {
            val colors = if (isSystemInDarkTheme()) {
                darkColorScheme(primary = Color(0xFF81DACE), surface = Color(0xFF192322))
            } else {
                lightColorScheme(primary = Color(0xFF006B60), surface = Color.White)
            }
            MaterialTheme(colorScheme = colors) { AssetScreen() }
        }
    }
}

@Composable
private fun AssetScreen() {
    val app = LocalContext.current.applicationContext
    val assets = app.assets
    val work by remember(app) { IndexScheduler.observeWorkInfo(app) }
        .collectAsStateWithLifecycle(initialValue = null)
    val indexing = work?.state?.isFinished == false
    val sizes by produceState<Map<String, Long>>(emptyMap(), assets) {
        value = withContext(Dispatchers.IO) {
            assetsToCheck.associateWith { name ->
                try {
                    AssetUtils.size(assets, name)
                } catch (_: IOException) {
                    0L
                }
            }
        }
    }
    Scaffold { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 36.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Semantic Photo Search", style = MaterialTheme.typography.headlineMedium)
            MediaPermissionGate { galleryCount, selectedIds ->
                IndexControls(galleryCount, selectedIds, work)
            }
            Text("CLIP ViT-B/32  ·  ExecuTorch 1.6.0", color = MaterialTheme.colorScheme.primary)
            if (sizes.isEmpty()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                return@Column
            }
            val ready = sizes.values.count { it > 0 }
            Text("$ready of ${sizes.size} assets available", style = MaterialTheme.typography.titleMedium)
            ParitySelfTest(ready == sizes.size && !indexing)
            OutlinedCard(Modifier.fillMaxWidth()) {
                sizes.entries.forEachIndexed { index, (name, bytes) ->
                    if (index > 0) HorizontalDivider()
                    ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = {
                            if (bytes > 0) {
                                val size = if (bytes >= 1048576) "%.2f MiB".format(bytes / 1048576.0)
                                           else "%.1f KiB".format(bytes / 1024.0)
                                Text(size, color = MaterialTheme.colorScheme.primary)
                            } else {
                                Text("Missing or unreadable", color = MaterialTheme.colorScheme.error)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun IndexControls(galleryCount: Int, selectedIds: Set<Long>?, work: WorkInfo?) {
    val app = LocalContext.current.applicationContext
    val indexedCount by remember(app, selectedIds) {
        val dao = AppDatabase.getInstance(app).photoEmbeddingDao()
        if (selectedIds == null) dao.observeCount()
        else dao.observeIds().map { ids -> ids.count { it in selectedIds } }
    }.collectAsStateWithLifecycle(initialValue = null)
    Text("${indexedCount ?: "…"} / $galleryCount photos indexed")

    val active = work?.state?.isFinished == false
    val data = if (active) work?.progress else work?.outputData
    val total = data?.getInt("total", 0) ?: 0
    val processed = data?.getInt("processed", 0) ?: 0
    val skipped = data?.getInt("skipped", 0) ?: 0
    if (active) {
        if (total > 0) {
            LinearProgressIndicator(
                progress = { processed.toFloat() / total },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("$processed / $total processed · $skipped skipped")
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(if (work?.state == WorkInfo.State.RUNNING) "Checking for changes…" else "Indexing queued")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (work?.state == WorkInfo.State.ENQUEUED) {
                Button(onClick = { IndexScheduler.restartIncrementalIndex(app) }) { Text("Resume now") }
            }
            OutlinedButton(onClick = { IndexScheduler.cancelIndexing(app) }) { Text("Stop") }
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            var asked by rememberSaveable { mutableStateOf(false) }
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                asked = true
            }
            if (!asked) {
                TextButton(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                    Text("Show progress in notifications")
                }
            }
        }
    } else {
        when (work?.state) {
            WorkInfo.State.SUCCEEDED -> Text(
                if (total == 0) "Last scan found no photos to encode."
                else "Last run saved ${processed - skipped} photos · $skipped skipped",
            )
            WorkInfo.State.CANCELLED -> Text("Stopped. Index again to resume from saved photos.")
            WorkInfo.State.FAILED -> Text(
                data?.getString("error") ?: "Indexing failed. Try again.",
                color = MaterialTheme.colorScheme.error,
            )
            else -> Unit
        }
        Button(onClick = { IndexScheduler.enqueueIncrementalIndex(app) }) { Text("Index Gallery") }
    }
}

@Composable
private fun ParitySelfTest(available: Boolean) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    Button(
        enabled = available && !running,
        onClick = {
            running = true
            result = null
            scope.launch {
                try {
                    result = withContext(Dispatchers.IO) { runParity(app) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    result = "Self-test failed. ${error.message ?: error.javaClass.simpleName}"
                } catch (error: LinkageError) {
                    result = "Could not load ExecuTorch. ${error.message}"
                } finally {
                    running = false
                }
            }
        },
    ) {
        Text(if (running) "Checking image and text encoders…" else "Run Parity Self-Test")
    }
    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
    result?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
}

private fun runParity(app: Context): String {
    val fixture = app.assets.open("parity_fixture.json").bufferedReader().use { JSONObject(it.readText()) }
    val queries = fixture.getJSONArray("queries")
    val dog = (0 until queries.length()).map { queries.getJSONObject(it) }
        .first { it.getString("query") == "a dog" }
    val expected = dog.getDouble("image_cosine").toFloat()
    val bitmap = app.assets.open(fixture.getString("image")).use {
        checkNotNull(BitmapFactory.decodeStream(it)) { "Cannot decode sample photo" }
    }
    val manager = ClipEncoderManager(app)
    try {
        // Warm each tower separately so first-use extraction and model loading
        // do not dominate the displayed on-device timings.
        manager.encodeImage(bitmap)
        val start = SystemClock.elapsedRealtime()
        val image = manager.encodeImage(bitmap)
        val imageMs = SystemClock.elapsedRealtime() - start
        manager.releaseImageEncoder()
        manager.encodeText("a dog")
        val textStart = SystemClock.elapsedRealtime()
        val text = manager.encodeText("a dog")
        val textMs = SystemClock.elapsedRealtime() - textStart
        val score = cosineSimilarity(image, text)
        val status = if (abs(score - expected) <= 0.01f) "Passed" else "Outside tolerance"
        return "$status · “a dog”\n" +
            "Cosine %.5f · Expected %.5f (±0.01)\n".format(score, expected) +
            "Warm inference including preprocessing\nImage $imageMs ms · Text $textMs ms"
    } finally {
        bitmap.recycle()
        manager.releaseAll()
    }
}
