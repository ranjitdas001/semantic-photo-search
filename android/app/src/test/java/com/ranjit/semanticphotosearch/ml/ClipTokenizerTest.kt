package com.ranjit.semanticphotosearch.ml

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ClipTokenizerTest {
    private val assets = RuntimeEnvironment.getApplication().assets
    private val tokenizer by lazy { ClipTokenizer(assets) }

    @Test
    fun tokenIdsAndMasksMatchExport() {
        val fixture = assets.open("parity_fixture.json").bufferedReader().use { JSONObject(it.readText()) }
        val queries = fixture.getJSONArray("queries")
        assertEquals(3, queries.length())
        for (i in 0 until queries.length()) {
            val item = queries.getJSONObject(i)
            val query = item.getString("query")
            val tokens = tokenizer.encode(query)
            val ids = item.getJSONArray("input_ids")
            val mask = item.getJSONArray("attention_mask")
            assertArrayEquals(query, LongArray(ids.length(), ids::getLong), tokens.inputIds)
            assertArrayEquals(query, LongArray(mask.length(), mask::getLong), tokens.attentionMask)
        }
    }

    @Test
    fun handlesWhitespaceUnicodeAndTruncation() {
        assertArrayEquals(tokenizer.encode("a dog").inputIds, tokenizer.encode("  A\t DOG\n").inputIds)
        assertArrayEquals(tokenizer.encode("café").inputIds, tokenizer.encode("CAFE\u0301").inputIds)
        val long = tokenizer.encode("dog ".repeat(100))
        assertEquals(49406L, long.inputIds.first())
        assertEquals(1929L, long.inputIds[75])
        assertEquals(49407L, long.inputIds.last())
        assertArrayEquals(LongArray(77) { 1L }, long.attentionMask)
    }
}
