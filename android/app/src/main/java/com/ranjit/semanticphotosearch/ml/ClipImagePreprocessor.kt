package com.ranjit.semanticphotosearch.ml

import android.graphics.Bitmap
import org.pytorch.executorch.Tensor
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

object ClipImagePreprocessor {
    private const val SIZE = 224
    private const val PLANE = SIZE * SIZE
    private val mean = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val std = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)

    fun preprocess(bitmap: Bitmap): FloatArray {
        val rgb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
                  else checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false))
        val shortSide = minOf(rgb.width, rgb.height)
        val width = (rgb.width.toLong() * SIZE / shortSide).toInt()
        val height = (rgb.height.toLong() * SIZE / shortSide).toInt()
        return try {
            resizeAndNormalize(rgb, width, height)
        } finally {
            if (rgb !== bitmap) rgb.recycle()
        }
    }

    private data class Filter(val start: Int, val weights: FloatArray)

    // Bilinear interpolation with a widened triangle when shrinking. Android's
    // four-pixel sampler otherwise skips source pixels and aliases fine detail.
    private fun filters(source: Int, resized: Int): Array<Filter> {
        val scale = source.toDouble() / resized
        val radius = maxOf(1.0, scale)
        val crop = (resized - SIZE) / 2
        return Array(SIZE) { position ->
            val center = (position + crop + 0.5) * scale - 0.5
            val start = maxOf(0, floor(center - radius).toInt() + 1)
            val end = minOf(source, ceil(center + radius).toInt())
            val weights = FloatArray(end - start) { i ->
                (1.0 - abs(start + i - center) / radius).toFloat()
            }
            val total = weights.sum()
            for (i in weights.indices) weights[i] /= total
            Filter(start, weights)
        }
    }

    private fun resizeAndNormalize(rgb: Bitmap, width: Int, height: Int): FloatArray {
        val horizontal = filters(rgb.width, width)
        val vertical = filters(rgb.height, height)
        val row = IntArray(rgb.width)
        val sums = FloatArray(SIZE * 3)
        val chw = FloatArray(3 * PLANE)
        for ((y, fy) in vertical.withIndex()) {
            sums.fill(0f)
            for (j in fy.weights.indices) {
                rgb.getPixels(row, 0, rgb.width, 0, fy.start + j, rgb.width, 1)
                for ((x, fx) in horizontal.withIndex()) {
                    for (channel in 0..2) {
                        val shift = 16 - 8 * channel
                        var value = 0f
                        for (i in fx.weights.indices) {
                            val pixel = (row[fx.start + i] ushr shift) and 255
                            value += pixel * fx.weights[i]
                        }
                        sums[channel * SIZE + x] += value.roundToInt() * fy.weights[j]
                    }
                }
            }
            for (channel in 0..2) {
                for (x in 0 until SIZE) {
                    val scaled = sums[channel * SIZE + x].roundToInt() / 255f
                    chw[channel * PLANE + y * SIZE + x] = (scaled - mean[channel]) / std[channel]
                }
            }
        }
        return chw
    }

    fun toTensor(bitmap: Bitmap): Tensor =
        Tensor.fromBlob(preprocess(bitmap), longArrayOf(1, 3, 224, 224))
}
