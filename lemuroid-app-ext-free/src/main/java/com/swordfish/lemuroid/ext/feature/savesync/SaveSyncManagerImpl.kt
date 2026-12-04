package com.swordfish.lemuroid.ext.feature.savesync

import android.app.Activity
import android.content.Context
import com.swordfish.lemuroid.common.kotlin.SharedPreferencesDelegates
import com.swordfish.lemuroid.ext.R
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat

/**
 * Save sync backed by Microsoft OneDrive (app folder), for the "free" flavor.
 *
 * Remote layout (OneDrive: Apps/<app name>/):
 *   saves/...           <-> DirectoriesManager.getSavesDirectory()
 *   states/...          <-> DirectoriesManager.getStatesDirectory()
 *   state-previews/...  <-> DirectoriesManager.getStatesPreviewDirectory()
 *
 * Conflict policy (same as the Google Drive implementation): the most recently
 * modified copy wins.
 */
class SaveSyncManagerImpl(
    private val appContext: Context,
    private val directoriesManager: DirectoriesManager,
) : SaveSyncManager() {
    private val auth = OneDriveAuth(appContext)
    private val client = OneDriveClient(auth)

    private var lastSyncTimestamp: Long by SharedPreferencesDelegates.LongDelegate(
        SharedPreferencesHelper.getSharedPreferences(appContext),
        appContext.getString(com.swordfish.lemuroid.lib.R.string.pref_key_last_save_sync),
        0L,
    )

    override fun getProvider(): String = "OneDrive"

    override fun getSettingsActivity(): Class<out Activity>? = ActivateOneDriveActivity::class.java

    // Hidden when the build has no Azure client id (see gradle.properties).
    override fun isSupported(): Boolean = auth.isClientConfigured()

    override fun isConfigured(): Boolean = auth.isClientConfigured() && auth.isSignedIn()

    override fun getLastSyncInfo(): String {
        val dateString =
            if (lastSyncTimestamp > 0) {
                SimpleDateFormat.getDateTimeInstance().format(lastSyncTimestamp)
            } else {
                "-"
            }
        return appContext.getString(R.string.onedrive_last_sync_completed, dateString)
    }

    override fun getConfigInfo(): String {
        if (!auth.isSignedIn()) {
            return appContext.getString(R.string.onedrive_connected_none_summary)
        }
        val account = auth.getAccountName() ?: getProvider()
        return appContext.getString(R.string.onedrive_connected_summary, account)
    }

    override suspend fun sync(cores: Set<CoreID>): Unit =
        withContext(Dispatchers.IO) {
            synchronized(SYNC_LOCK) {
                runCatching { performSaveSyncForCores(cores) }
                    .onFailure { Timber.e(it, "Error while performing OneDrive save sync.") }
            }
        }

    private fun performSaveSyncForCores(cores: Set<CoreID>) {
        if (!isConfigured()) return

        syncFolder(REMOTE_SAVES, directoriesManager.getSavesDirectory(), null)

        if (cores.isNotEmpty()) {
            val prefixes = cores.map { it.coreName }.toSet()
            syncFolder(REMOTE_STATES, directoriesManager.getStatesDirectory(), prefixes)
            syncFolder(REMOTE_STATE_PREVIEWS, directoriesManager.getStatesPreviewDirectory(), prefixes)
        }

        lastSyncTimestamp = System.currentTimeMillis()
    }

    private fun syncFolder(
        remoteFolder: String,
        localFolder: File,
        prefixes: Set<String>?,
    ) {
        val remoteFiles = client.listFiles(remoteFolder)
        val localFiles = buildLocalFileMap(localFolder)

        filterKeys(remoteFiles.keys + localFiles.keys, prefixes).forEach { path ->
            runCatching {
                handleFileSync(remoteFolder, localFolder, path, remoteFiles[path], localFiles[path])
            }.onFailure {
                Timber.e(it, "OneDrive sync failed for $remoteFolder/$path")
            }
        }
    }

    private fun handleFileSync(
        remoteFolder: String,
        localFolder: File,
        path: String,
        remoteFile: OneDriveClient.RemoteFile?,
        localFile: File?,
    ) {
        when {
            remoteFile != null && localFile == null -> {
                Timber.i("OneDrive: remote only, downloading $path")
                client.download(remoteFile, File(localFolder, path))
            }
            remoteFile == null && localFile != null -> {
                Timber.i("OneDrive: local only, uploading $path")
                client.upload(remoteFolder, path, localFile)
            }
            remoteFile != null && localFile != null -> {
                val localSeconds = localFile.lastModified() / 1000
                val remoteSeconds = remoteFile.lastModifiedSeconds
                when {
                    localSeconds > remoteSeconds -> {
                        Timber.i("OneDrive: local newer, uploading $path")
                        client.upload(remoteFolder, path, localFile)
                    }
                    remoteSeconds > localSeconds -> {
                        Timber.i("OneDrive: remote newer, downloading $path")
                        client.download(remoteFile, localFile)
                    }
                    // Same timestamp: considered identical.
                }
            }
        }
    }

    private fun filterKeys(
        keys: Set<String>,
        prefixes: Set<String>?,
    ): Set<String> {
        if (prefixes == null) return keys
        return keys.filter { key -> prefixes.any { key.startsWith(it) } }.toSet()
    }

    private fun buildLocalFileMap(folder: File): Map<String, File> {
        return folder
            .walkBottomUp()
            .filter { it.exists() && !it.isDirectory && it.length() > 0 }
            .filter { !it.name.endsWith(".onedrive.tmp") }
            // Always use "/" as separator so keys match the remote paths.
            .map { it.toRelativeString(folder).replace(File.separatorChar, '/') to it }
            .toMap()
    }

    override fun computeSavesSpace() = getSizeHumanReadable(directoriesManager.getSavesDirectory())

    override fun computeStatesSpace(core: CoreID) =
        getSizeHumanReadable(File(directoriesManager.getStatesDirectory(), core.coreName))

    private fun getSizeHumanReadable(directory: File): String {
        val size = directory.walkBottomUp().fold(0L) { acc, file -> acc + file.length() }
        return android.text.format.Formatter.formatShortFileSize(appContext, size)
    }

    companion object {
        private const val REMOTE_SAVES = "saves"
        private const val REMOTE_STATES = "states"
        private const val REMOTE_STATE_PREVIEWS = "state-previews"
        private val SYNC_LOCK = Object()
    }
}
