package com.swordfish.lemuroid.lib.storage.local

import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File

/**
 * Like RetroArch, games are read straight from their folder when the app may read the storage
 * ("All files access", or the storage permission before Android 11): no copy to the cache first.
 * Maps a document of the system file picker to its real path; null when that is not possible
 * (cloud providers, no permission), and the game is then copied as before.
 */
object DirectGameFiles {
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val DOWNLOADS_AUTHORITY = "com.android.providers.downloads.documents"

    fun resolve(uri: Uri): File? {
        val file = runCatching { pathOf(uri) }.getOrNull() ?: return null
        return file.takeIf { it.isFile && it.canRead() }
    }

    private fun pathOf(uri: Uri): File? {
        val documentId = DocumentsContract.getDocumentId(uri) ?: return null
        return when (uri.authority) {
            EXTERNAL_STORAGE_AUTHORITY -> {
                val volume = documentId.substringBefore(':')
                val path = documentId.substringAfter(':', "")
                val root =
                    if (volume.equals("primary", ignoreCase = true)) {
                        Environment.getExternalStorageDirectory()
                    } else {
                        File("/storage/$volume") // SD card or USB drive
                    }
                File(root, path)
            }
            DOWNLOADS_AUTHORITY -> if (documentId.startsWith("raw:")) File(documentId.removePrefix("raw:")) else null
            else -> null
        }
    }
}
