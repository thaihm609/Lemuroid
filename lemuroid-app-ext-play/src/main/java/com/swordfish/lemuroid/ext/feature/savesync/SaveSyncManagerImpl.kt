package com.swordfish.lemuroid.ext.feature.savesync

import android.app.Activity
import android.content.Context
import com.swordfish.lemuroid.common.kotlin.SharedPreferencesDelegates
import com.swordfish.lemuroid.ext.R
import com.swordfish.lemuroid.ext.onedrive.OneDriveSync
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import com.swordfish.lemuroid.lib.savesync.SaveSyncDirection
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat

/**
 * "play" flavor: save sync with Google Drive and/or OneDrive.
 *
 * Each linked provider is synchronized in turn against the local files (newest copy wins),
 * so linking both keeps the two clouds and the device converging over successive syncs.
 * When the build has no OneDrive client id, this behaves exactly like the original
 * Google Drive only implementation.
 */
class SaveSyncManagerImpl(
    private val appContext: Context,
    private val directoriesManager: DirectoriesManager,
) : SaveSyncManager() {
    private val googleDrive = GoogleDriveSync(appContext, directoriesManager)
    private val oneDrive = OneDriveSync(appContext, directoriesManager)

    private var lastSyncTimestamp: Long by SharedPreferencesDelegates.LongDelegate(
        SharedPreferencesHelper.getSharedPreferences(appContext),
        appContext.getString(com.swordfish.lemuroid.lib.R.string.pref_key_last_save_sync),
        0L,
    )

    override fun getProvider(): String {
        return if (oneDrive.isAvailable()) {
            "${GoogleDriveSync.PROVIDER_NAME} / ${OneDriveSync.PROVIDER_NAME}"
        } else {
            GoogleDriveSync.PROVIDER_NAME
        }
    }

    override fun getSettingsActivity(): Class<out Activity>? {
        return if (oneDrive.isAvailable()) {
            CloudSyncSettingsActivity::class.java
        } else {
            googleDrive.getSettingsActivity()
        }
    }

    override fun isSupported(): Boolean = true

    override fun isConfigured(): Boolean = googleDrive.isConfigured() || oneDrive.isConfigured()

    override fun getLastSyncInfo(): String {
        val dateString =
            if (lastSyncTimestamp > 0) {
                SimpleDateFormat.getDateTimeInstance().format(lastSyncTimestamp)
            } else {
                "-"
            }
        return appContext.getString(R.string.gdrive_last_sync_completed, dateString)
    }

    override fun getConfigInfo(): String {
        if (!oneDrive.isAvailable()) {
            return googleDrive.getConfigInfo()
        }
        return "${GoogleDriveSync.PROVIDER_NAME}: ${googleDrive.getConfigInfo()}\n" +
            "${OneDriveSync.PROVIDER_NAME}: ${oneDrive.getConfigInfo()}"
    }

    override suspend fun sync(cores: Set<CoreID>): Unit = sync(cores, SaveSyncDirection.NEWEST)

    override suspend fun sync(
        cores: Set<CoreID>,
        direction: SaveSyncDirection,
    ): Unit =
        withContext(Dispatchers.IO) {
            synchronized(SYNC_LOCK) {
                var success = false
                if (googleDrive.isConfigured()) {
                    success = googleDrive.sync(cores, direction) || success
                }
                if (oneDrive.isConfigured()) {
                    success = oneDrive.sync(cores, direction) || success
                }
                if (success) {
                    lastSyncTimestamp = System.currentTimeMillis()
                }
            }
        }

    override fun computeSavesSpace() = getSizeHumanReadable(directoriesManager.getSavesDirectory())

    override fun computeStatesSpace(core: CoreID) =
        getSizeHumanReadable(File(directoriesManager.getStatesDirectory(), core.coreName))

    private fun getSizeHumanReadable(directory: File): String {
        val size = directory.walkBottomUp().fold(0L) { acc, file -> acc + file.length() }
        return android.text.format.Formatter.formatShortFileSize(appContext, size)
    }

    companion object {
        private val SYNC_LOCK = Object()
    }
}
