package com.ranjit.semanticphotosearch

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

private val assetsToCheck = listOf(
    "clip_image_xnnpack.pte", "clip_text_xnnpack.pte", "vocab.json", "merges.txt",
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
    Scaffold { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 36.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Semantic Photo Search", style = MaterialTheme.typography.headlineMedium)
            Text("CLIP ViT-B/32  ·  ExecuTorch 1.6.0", color = MaterialTheme.colorScheme.primary)
            if (sizes.isEmpty()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                return@Column
            }
            val ready = sizes.values.count { it > 0 }
            Text("$ready of ${sizes.size} assets available", style = MaterialTheme.typography.titleMedium)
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
