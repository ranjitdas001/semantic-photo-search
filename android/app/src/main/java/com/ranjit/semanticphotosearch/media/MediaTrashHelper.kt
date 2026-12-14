package com.ranjit.semanticphotosearch.media

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest

object MediaTrashHelper {
    const val MANUAL = "Moving photos to Trash requires Android 11 or later. Use your Gallery app for manual cleanup."
    val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun request(resolver: ContentResolver, uris: List<Uri>): IntentSenderRequest {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) { MANUAL }
        require(uris.isNotEmpty())
        val pending = MediaStore.createTrashRequest(resolver, uris, true)
        return IntentSenderRequest.Builder(pending.intentSender).build()
    }
}
