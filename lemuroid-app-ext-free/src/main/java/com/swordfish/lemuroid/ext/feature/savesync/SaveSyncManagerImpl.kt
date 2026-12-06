package com.swordfish.lemuroid.ext.feature.savesync

import android.app.Activity
import android.content.Context
import com.swordfish.lemuroid.common.kotlin.SharedPreferencesDelegates
import com.swordfish.lemuroid.ext.onedrive.OneDriveSync
import com.swordfish.lemuroid.ext.onedrive.R
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import com.swordfish.lemuroid.lib.savesync.SaveSyncDirection
import com.swordfish.lemuroid.lib.savesync.SaveSyncManager
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat

/** "free" flavor: save sync with OneDrive only (see lemuroid-app-ext-onedrive). */
class SaveSyncManagerImpl(
    private val appContext: Context,
    private val directoriesManager: DirectoriesManager,
) : SaveSyncManager() {
    private val oneDrive = OneDriveSync(appContext, directoriesManager)

    private var lastSyncTimestamp: Long by SharedPreferencesDelegates.LongDelegate(
        SharedPreferencesHelper.getSharedPreferences(appContext),
        appContext.getString(com.swordfish.lemuroid.lib.R.string.pref_key_last_save_sync),
        0L,
    )

    override fun getProvider(): String = OneDriveSync.PROVIDER_NAME

    override fun getSettingsActivity(): Class<out Activity>? = oneDrive.getSettingsActivity()

    // Hidden when the build has no Azure client id (see gradle.properties).
    override fun isSupported(): Boolean = oneDrive.isAvailable()

    override fun isConfigured(): Boolean = oneDrive.isConfigured()

    override fun getLastSyncInfo(): String {
        val dateString =
            if (lastSyncTimestamp > 0) {
                SimpleDateFormat.getDateTimeInstance().format(lastSyncTimestamp)
            } else {
                "-"
            }
        return appContext.getString(R.string.onedrive_last_sync_completed, dateString)
    }

    override fun getConfigInfo(): String = oneDrive.getConfigInfo()

    override suspend fun sync(cores: Set<CoreID>): Unit = sync(cores, SaveSyncDirection.NEWEST)

    override suspend fun sync(
        cores: Set<CoreID>,
        direction: SaveSyncDirection,
    ): Unit =
        withContext(Dispatchers.IO) {
            synchronized(SYNC_LOCK) {
                if (oneDrive.sync(cores, direction)) {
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
