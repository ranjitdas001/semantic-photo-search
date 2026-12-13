package com.ranjit.semanticphotosearch

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object AssetUtils {
    private const val BUFFER_SIZE = 64 * 1024

    internal fun size(assets: AssetManager, name: String): Long {
        try {
            assets.openFd(name).use { if (it.length >= 0) return it.length }
        } catch (error: IOException) {
            // Compressed tokenizer files have no file descriptor.
            if (name.endsWith(".pte")) throw error
        }
        return assets.open(name, AssetManager.ACCESS_STREAMING).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
            }
            total
        }
    }

    /** Call on an IO dispatcher before passing the result to Module.load. */
    @Synchronized
    fun assetFilePath(context: Context, assetName: String): String {
        require(assetName.isNotBlank() && File(assetName).name == assetName)
        val directory = context.filesDir.canonicalFile
        val target = File(directory, assetName).canonicalFile
        require(target.parentFile == directory)
        val expected = size(context.assets, assetName)
        if (expected <= 0) throw IOException("Empty asset: $assetName")
        if (target.isFile && target.length() == expected) return target.path

        val staging = File.createTempFile("asset-", ".tmp", directory)
        try {
            context.assets.open(assetName, AssetManager.ACCESS_STREAMING).use { input ->
                staging.outputStream().use { output ->
                    input.copyTo(output, BUFFER_SIZE)
                    output.fd.sync()
                }
            }
            if (staging.length() != expected) throw IOException("Incomplete copy: $assetName")
            Files.move(staging.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target.path
        } finally {
            staging.delete()
        }
    }
}
