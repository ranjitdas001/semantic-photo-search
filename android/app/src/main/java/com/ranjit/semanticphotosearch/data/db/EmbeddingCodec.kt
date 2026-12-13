package com.ranjit.semanticphotosearch.data.db

import java.nio.ByteBuffer
import java.nio.ByteOrder

object EmbeddingCodec {
    private const val DIMENSIONS = 512
    private const val BYTES = DIMENSIONS * Float.SIZE_BYTES

    fun encode(vector: FloatArray): ByteArray {
        require(vector.size == DIMENSIONS) { "Expected $DIMENSIONS floats, got ${vector.size}" }
        val buffer = ByteBuffer.allocate(BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(vector)
        return buffer.array()
    }

    fun decode(bytes: ByteArray): FloatArray {
        require(bytes.size == BYTES) { "Expected $BYTES bytes, got ${bytes.size}" }
        val values = FloatArray(DIMENSIONS)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(values)
        return values
    }
}
