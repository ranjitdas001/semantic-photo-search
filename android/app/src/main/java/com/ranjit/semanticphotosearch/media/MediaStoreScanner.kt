package com.ranjit.semanticphotosearch.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
import java.io.IOException

data class GalleryMediaItem(
    val mediaId: Long,
    val contentUri: Uri,
    val dateModified: Long,
    val fileSize: Long,
    val displayName: String,
    val width: Int = 0,
    val height: Int = 0,
)

object MediaStoreScanner {
    /** Blocking. Supply a visitor to consume one row at a time, or omit it for a count only. */
    fun scan(resolver: ContentResolver, onItem: ((GalleryMediaItem) -> Unit)? = null): Int =
        consume(query(resolver), onItem)

    /** A failed query must never be interpreted as confirmation of mass deletion. */
    fun scanAll(context: Context): List<GalleryMediaItem> = buildList {
        val cursor = query(context.contentResolver) ?: throw IOException("Gallery unavailable")
        consume(cursor) { add(it) }
    }

    private fun query(resolver: ContentResolver): Cursor? {
        val columns = arrayOf(Media._ID, Media.DATE_MODIFIED, Media.SIZE, Media.DISPLAY_NAME, Media.WIDTH, Media.HEIGHT)
        return resolver.query(
            Media.EXTERNAL_CONTENT_URI, columns, "${Media.SIZE} > 0", null, "${Media.DATE_MODIFIED} DESC",
        )
    }

    internal fun consume(cursor: Cursor?, onItem: ((GalleryMediaItem) -> Unit)? = null): Int {
        if (cursor == null) return 0
        cursor.use {
            if (onItem == null || it.count == 0) return it.count
            val idColumn = it.getColumnIndexOrThrow(Media._ID)
            val modifiedColumn = it.getColumnIndexOrThrow(Media.DATE_MODIFIED)
            val sizeColumn = it.getColumnIndexOrThrow(Media.SIZE)
            val nameColumn = it.getColumnIndexOrThrow(Media.DISPLAY_NAME)
            val widthColumn = it.getColumnIndex(Media.WIDTH)
            val heightColumn = it.getColumnIndex(Media.HEIGHT)
            var count = 0
            while (it.moveToNext()) {
                val id = it.getLong(idColumn)
                onItem(
                    GalleryMediaItem(
                        mediaId = id,
                        contentUri = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, id),
                        dateModified = it.getLong(modifiedColumn),
                        fileSize = it.getLong(sizeColumn),
                        displayName = it.getString(nameColumn).orEmpty(),
                        width = if (widthColumn >= 0) it.getInt(widthColumn).coerceAtLeast(0) else 0,
                        height = if (heightColumn >= 0) it.getInt(heightColumn).coerceAtLeast(0) else 0,
                    ),
                )
                count++
            }
            return count
        }
    }

    internal fun sampleSize(width: Int, height: Int, targetMinEdge: Int = 256): Int {
        require(targetMinEdge > 0)
        val ratio = minOf(width, height) / targetMinEdge
        var sample = Integer.highestOneBit(ratio.coerceAtLeast(1))
        // Also bound panoramas whose short edge alone would allow an enormous bitmap.
        while (maxOf(width, height) / sample > 4096) sample *= 2
        return sample
    }

    /** Blocking. The caller owns the resulting CPU-readable bitmap. */
    fun decodeSampledBitmap(
        contentResolver: ContentResolver,
        uri: Uri,
        targetMinEdge: Int = 256,
    ): Bitmap? {
        require(targetMinEdge > 0)
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                val source = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetSampleSize(sampleSize(info.size.width, info.size.height, targetMinEdge))
                }
            } else {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                if (options.outWidth <= 0 || options.outHeight <= 0) return null
                options.inSampleSize = sampleSize(options.outWidth, options.outHeight, targetMinEdge)
                options.inJustDecodeBounds = false
                options.inPreferredConfig = Bitmap.Config.ARGB_8888
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            }
        } catch (_: IOException) {
            // Includes FileNotFoundException and ImageDecoder.DecodeException.
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
