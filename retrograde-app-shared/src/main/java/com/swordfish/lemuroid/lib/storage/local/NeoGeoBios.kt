package com.swordfish.lemuroid.lib.storage.local

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.swordfish.lemuroid.lib.R
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import timber.log.Timber
import java.io.File

/**
 * Geolith (.neo games) reads neogeo.zip from the root of the system folder and only says "cannot
 * load" when it is not there. The library scan copies it, but only when a scan ran after the file
 * was added: before a .neo game starts, this looks for it (system/fbneo, then the games folder).
 */
object NeoGeoBios {
    const val FILE_NAME = "neogeo.zip"

    /** True when neogeo.zip is in [systemDirectory] (copied there if needed). */
    fun ensure(
        context: Context,
        systemDirectory: File,
    ): Boolean {
        val target = File(systemDirectory, FILE_NAME)
        if (target.length() > 0) return true

        val fbneo = File(File(systemDirectory, "fbneo"), FILE_NAME)
        if (fbneo.length() > 0) {
            return runCatching { fbneo.copyTo(target, overwrite = true); true }.getOrDefault(false)
        }

        val uri = findInGamesFolder(context) ?: return false
        return runCatching {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
            Timber.i("Copied $uri to $target")
            target.length() > 0
        }.getOrElse {
            Timber.e(it, "Cannot copy $uri")
            target.delete()
            false
        }
    }

    private fun findInGamesFolder(context: Context): Uri? {
        val folder =
            SharedPreferencesHelper.getLegacySharedPreferences(context)
                .getString(context.getString(R.string.pref_key_extenral_folder), null)
                ?: return null
        val treeUri = Uri.parse(folder)
        val pending = ArrayDeque<String>()
        DocumentsContract.getTreeDocumentId(treeUri)?.let { pending.add(it) }
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
        while (pending.isNotEmpty()) {
            val parent = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parent)
            runCatching {
                context.contentResolver.query(children, projection, null, null, null)?.use {
                    while (it.moveToNext()) {
                        val id = it.getString(0)
                        val name = it.getString(1).orEmpty()
                        if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                            pending.add(id)
                        } else if (name.equals(FILE_NAME, ignoreCase = true)) {
                            return DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                        }
                    }
                }
            }.onFailure { Timber.e(it, "Cannot list $children") }
        }
        return null
    }
}
