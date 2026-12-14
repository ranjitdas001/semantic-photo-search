package com.ranjit.semanticphotosearch.similarity

import android.graphics.Bitmap
import android.graphics.Color

object PerceptualHash {
    fun computeDHash(bitmap: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        val pixels = IntArray(72)
        try {
            scaled.getPixels(pixels, 0, 9, 0, 0, 9, 8)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        fun gray(rgb: Int) = .299f * Color.red(rgb) + .587f * Color.green(rgb) + .114f * Color.blue(rgb)
        var hash = 0L
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val i = y * 9 + x
                if (gray(pixels[i]) < gray(pixels[i + 1])) hash = hash or (1L shl (8 * y + x))
            }
        }
        return hash
    }

    fun hammingDistance(a: Long, b: Long) = java.lang.Long.bitCount(a xor b)
}
