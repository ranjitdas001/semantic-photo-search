package com.ranjit.semanticphotosearch.ml

import android.graphics.BitmapFactory
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ranjit.semanticphotosearch.parityTolerance
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.sqrt

@RunWith(AndroidJUnit4::class)
class ClipParityInstrumentedTest {
    @Test
    fun sampleAndPromptsMatchPythonCosines() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = app.assets.open("parity_fixture.json").bufferedReader().use {
            JSONObject(it.readText())
        }
        val tolerance = parityTolerance(fixture.getString("precision"))
        val queries = fixture.getJSONArray("queries")
        val bitmap = app.assets.open(fixture.getString("image")).use {
            checkNotNull(BitmapFactory.decodeStream(it))
        }
        val manager = ClipEncoderManager(app)
        try {
            val image = manager.encodeImage(bitmap)
            manager.releaseImageEncoder()
            val vectors = mutableListOf(image)
            for (i in 0 until queries.length()) {
                val item = queries.getJSONObject(i)
                val prompt = item.getString("query")
                val text = manager.encodeText(prompt)
                val expected = item.getDouble("image_cosine").toFloat()
                val actual = cosineSimilarity(image, text)
                Log.i("ClipParity", "$prompt cosine=$actual reference=$expected")
                assertEquals(prompt, expected, actual, tolerance)
                vectors.add(text)
            }
            val matrix = fixture.getJSONArray("expected_pairwise_cosines")
            assertEquals(matrix.length(), vectors.size)
            var maxError = 0f
            for ((i, vector) in vectors.withIndex()) {
                assertEquals(512, vector.size)
                assertEquals(1.0, sqrt(vector.sumOf { it.toDouble() * it }), 0.0001)
                for (j in 0 until i) {
                    val expected = matrix.getJSONArray(i).getDouble(j).toFloat()
                    val actual = cosineSimilarity(vector, vectors[j])
                    maxError = maxOf(maxError, abs(actual - expected))
                    assertEquals("Pair ($i, $j)", expected, actual, tolerance)
                }
            }
            Log.i("ClipParity", "Maximum pairwise cosine error=$maxError")
        } finally {
            bitmap.recycle()
            manager.releaseAll()
        }
    }
}
