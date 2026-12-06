package com.swordfish.lemuroid.ext.onedrive

import android.app.Activity
import android.content.Context
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.savesync.SaveSyncDirection
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors

/**
 * Save sync engine backed by Microsoft OneDrive (app folder). Shared by the "free" flavor
 * (OneDrive only) and the "play" flavor (Google Drive + OneDrive).
 *
 * Remote layout (OneDrive: Apps/<app name>/):
 *   saves/...           <-> DirectoriesManager.getSavesDirectory()
 *   states/...          <-> DirectoriesManager.getStatesDirectory()
 *   state-previews/...  <-> DirectoriesManager.getStatesPreviewDirectory()
 *
 * Conflict policy: by default the most recently modified copy wins; a manual sync can instead
 * force the device copy or the cloud copy (see SaveSyncDirection). Files whose content is identical
 * (same QuickXorHash) are never transferred again.
 */
class OneDriveSync(
    private val appContext: Context,
    private val directoriesManager: DirectoriesManager,
) {
    private val auth = OneDriveAuth(appContext)
    private val client = OneDriveClient(auth)

    /** False when the build has no Azure client id (lemuroid.onedriveClientId). */
    fun isAvailable(): Boolean = auth.isClientConfigured()

    fun isConfigured(): Boolean = isAvailable() && auth.isSignedIn()

    fun getSettingsActivity(): Class<out Activity> = ActivateOneDriveActivity::class.java

    fun getConfigInfo(): String {
        if (!isAvailable()) {
            return appContext.getString(R.string.onedrive_missing_client_id_short)
        }
        if (!auth.isSignedIn()) {
            return appContext.getString(R.string.onedrive_connected_none_summary)
        }
        val account = auth.getAccountName() ?: PROVIDER_NAME
        return appContext.getString(R.string.onedrive_connected_summary, account)
    }

    /** Blocking. Returns true when the sync completed without a global failure. */
    fun sync(
        cores: Set<CoreID>,
        direction: SaveSyncDirection = SaveSyncDirection.NEWEST,
    ): Boolean {
        if (!isConfigured()) return false
        return runCatching { performSync(cores, direction) }
            .onFailure { Timber.e(it, "Error while performing OneDrive save sync.") }
            .isSuccess
    }

    private class SyncedFolder(
        val remoteFolder: String,
        val localFolder: File,
        val prefixes: Set<String>?,
    )

    private fun performSync(
        cores: Set<CoreID>,
        direction: SaveSyncDirection,
    ) {
        val folders = mutableListOf(SyncedFolder(REMOTE_SAVES, directoriesManager.getSavesDirectory(), null))
        if (cores.isNotEmpty()) {
            val prefixes = cores.map { it.coreName }.toSet()
            folders.add(SyncedFolder(REMOTE_STATES, directoriesManager.getStatesDirectory(), prefixes))
            folders.add(SyncedFolder(REMOTE_STATE_PREVIEWS, directoriesManager.getStatesPreviewDirectory(), prefixes))
        }

        // One listing for all folders, then transfer several files at the same time.
        val remoteListing = client.listAll(folders.map { it.remoteFolder })

        val tasks =
            folders.flatMap { folder ->
                val remoteFiles = remoteListing[folder.remoteFolder].orEmpty()
                val localFiles = buildLocalFileMap(folder.localFolder)

                filterKeys(remoteFiles.keys + localFiles.keys, folder.prefixes).map { path ->
                    {
                        handleFileSync(
                            folder.remoteFolder,
                            folder.localFolder,
                            path,
                            remoteFiles[path],
                            localFiles[path],
                            direction,
                        )
                    }
                }
            }

        runInParallel(tasks)
    }

    private fun runInParallel(tasks: List<() -> Unit>) {
        if (tasks.isEmpty()) return

        val executor = Executors.newFixedThreadPool(minOf(PARALLEL_TRANSFERS, tasks.size))
        try {
            tasks
                .map { task ->
                    executor.submit(
                        Runnable {
                            runCatching { task() }
                                .onFailure { Timber.e(it, "OneDrive file sync failed") }
                        },
                    )
                }
                .forEach { it.get() }
        } finally {
            executor.shutdown()
        }
    }

    private fun handleFileSync(
        remoteFolder: String,
        localFolder: File,
        path: String,
        remoteFile: OneDriveClient.RemoteFile?,
        localFile: File?,
        direction: SaveSyncDirection,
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
                if (direction == SaveSyncDirection.NEWEST && localSeconds == remoteSeconds) return

                if (hasSameContent(remoteFile, localFile)) {
                    // Only the timestamp changed (e.g. the emulator rewrote an identical save):
                    // align the local time instead of transferring the file again.
                    if (localSeconds != remoteSeconds) localFile.setLastModified(remoteSeconds * 1000)
                    return
                }

                if (direction.shouldUpload(localSeconds, remoteSeconds)) {
                    Timber.i("OneDrive: uploading $path ($direction)")
                    client.upload(remoteFolder, path, localFile)
                } else {
                    Timber.i("OneDrive: downloading $path ($direction)")
                    client.download(remoteFile, localFile)
                }
            }
        }
    }

    private fun hasSameContent(
        remoteFile: OneDriveClient.RemoteFile,
        localFile: File,
    ): Boolean {
        val remoteHash = remoteFile.quickXorHash ?: return false
        if (remoteFile.size != localFile.length()) return false
        return runCatching { QuickXorHash.of(localFile) == remoteHash }.getOrDefault(false)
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

    companion object {
        const val PROVIDER_NAME = "OneDrive"
        private const val REMOTE_SAVES = "saves"
        private const val REMOTE_STATES = "states"
        private const val REMOTE_STATE_PREVIEWS = "state-previews"
        private const val PARALLEL_TRANSFERS = 4
    }
}
