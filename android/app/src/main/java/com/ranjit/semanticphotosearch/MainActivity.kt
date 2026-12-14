package com.ranjit.semanticphotosearch

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.WorkInfo
import com.ranjit.semanticphotosearch.ml.ClipEncoderManager
import com.ranjit.semanticphotosearch.ml.cosineSimilarity
import com.ranjit.semanticphotosearch.ui.SearchScreen
import com.ranjit.semanticphotosearch.worker.IndexScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
        installSplashScreen()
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
            val dark = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(this)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(this)
                dark -> darkColorScheme(primary = Color(0xFF81DACE), surface = Color(0xFF192322))
                else -> lightColorScheme(primary = Color(0xFF006B60), surface = Color.White)
            }
            MaterialTheme(colorScheme = colors) {
                SearchScreen(
                    optionsHeader = { VisoraOptionsHeader() },
                    diagnostics = { indexing -> DiagnosticsSection(indexing) },
                )
            }
        }
    }
}

@Composable
private fun VisoraOptionsHeader() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(
            painter = painterResource(R.drawable.ic_visora_mark),
            contentDescription = null,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
        )
        Column {
            Text("Visora", style = MaterialTheme.typography.titleLarge)
            Text("Offline · On this device", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DiagnosticsSection(indexing: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Diagnostics", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null,
            modifier = Modifier.rotate(if (expanded) 180f else 0f))
    }
    if (expanded) ModelDiagnostics(indexing)
}

@Composable
private fun ModelDiagnostics(indexing: Boolean) {
    val assets = LocalContext.current.assets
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        if (indexing) Text("The self-test is available after indexing stops.")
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

internal fun parityTolerance(precision: String): Float = when (precision) {
    "8da8w" -> 0.05f
    "fp32" -> 0.01f
    else -> error("Unknown CLIP precision: $precision")
}

private fun runParity(app: Context): String {
    val fixture = app.assets.open("parity_fixture.json").bufferedReader().use { JSONObject(it.readText()) }
    val precision = fixture.getString("precision")
    val tolerance = parityTolerance(precision)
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
        val status = if (abs(score - expected) <= tolerance) "Passed" else "Outside tolerance"
        return "$status · $precision · “a dog”\n" +
            "Cosine %.5f · Expected %.5f (±$tolerance)\n".format(score, expected) +
            "Warm inference including preprocessing\nImage $imageMs ms · Text $textMs ms"
    } finally {
        bitmap.recycle()
        manager.releaseAll()
    }
}
