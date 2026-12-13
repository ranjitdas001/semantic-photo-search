package com.ranjit.semanticphotosearch.ml

import android.content.Context
import android.graphics.Bitmap
import com.ranjit.semanticphotosearch.AssetUtils
import org.pytorch.executorch.EValue
import org.pytorch.executorch.Module
import org.pytorch.executorch.Tensor
import kotlin.math.sqrt

/** Blocking inference. Serialize each forward with release of the same native module. */
class ClipEncoderManager(context: Context) {
    private val app = context.applicationContext
    private val tokenizer by lazy { ClipTokenizer(app.assets) }
    private val imageLock = Any()
    private val textLock = Any()
    private var imageModule: Module? = null
    private var textModule: Module? = null

    fun encodeText(query: String): FloatArray = synchronized(textLock) {
        val tokens = tokenizer.encode(query)
        val shape = longArrayOf(1, 77)
        val ids = Tensor.fromBlob(tokens.inputIds, shape)
        val mask = Tensor.fromBlob(tokens.attentionMask, shape)
        val module = textModule ?: load("clip_text_xnnpack.pte").also { textModule = it }
        embedding(module.forward(EValue.from(ids), EValue.from(mask)).single())
    }

    fun encodeImage(bitmap: Bitmap): FloatArray = synchronized(imageLock) {
        val input = ClipImagePreprocessor.toTensor(bitmap)
        val module = imageModule ?: load("clip_image_xnnpack.pte").also { imageModule = it }
        embedding(module.forward(EValue.from(input)).single())
    }

    private fun load(name: String): Module =
        checkNotNull(Module.load(AssetUtils.assetFilePath(app, name))) { "Cannot load $name" }

    private fun embedding(output: EValue): FloatArray {
        val vector = output.toTensor().dataAsFloatArray
        check(vector.size == 512) { "Expected 512 CLIP features, received ${vector.size}" }
        val norm = sqrt(vector.sumOf { it.toDouble() * it }).toFloat()
        check(norm.isFinite() && norm > 0f) { "Invalid CLIP embedding" }
        if (norm != 1f) {
            for (i in vector.indices) vector[i] /= norm
        }
        return vector
    }

    fun releaseImageEncoder() = synchronized(imageLock) {
        imageModule?.destroy()
        imageModule = null
    }

    fun releaseAll() {
        try {
            releaseImageEncoder()
        } finally {
            synchronized(textLock) {
                textModule?.destroy()
                textModule = null
            }
        }
    }
}

fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    require(a.size == b.size && a.isNotEmpty())
    var dot = 0.0
    var aa = 0.0
    var bb = 0.0
    for (i in a.indices) {
        dot += a[i].toDouble() * b[i]
        aa += a[i].toDouble() * a[i]
        bb += b[i].toDouble() * b[i]
    }
    require(aa > 0 && bb > 0)
    return (dot / sqrt(aa * bb)).toFloat()
}
