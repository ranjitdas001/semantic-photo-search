package com.ranjit.semanticphotosearch

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssetUtilsTest {
    @Test
    fun extractionReusesCompleteFilesAndRepairsTruncatedCopies() {
        val context = RuntimeEnvironment.getApplication()
        val name = "sample_parity.jpg"
        val expected = AssetUtils.size(context.assets, name)
        val file = File(AssetUtils.assetFilePath(context, name))
        assertEquals(context.filesDir.canonicalFile, file.parentFile)
        assertEquals(expected, file.length())
        assertTrue(file.setLastModified(1000000000000L))
        val timestamp = file.lastModified()
        assertEquals(file.path, AssetUtils.assetFilePath(context, name))
        assertEquals(timestamp, file.lastModified())
        file.writeBytes(byteArrayOf(1))
        AssetUtils.assetFilePath(context, name)
        assertEquals(expected, file.length())
    }
}
