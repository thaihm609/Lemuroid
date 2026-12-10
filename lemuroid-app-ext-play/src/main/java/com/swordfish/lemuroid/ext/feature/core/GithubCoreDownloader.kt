package com.swordfish.lemuroid.ext.feature.core

import android.content.Context
import android.net.Uri
import android.os.Build
import com.swordfish.lemuroid.common.files.safeDelete
import com.swordfish.lemuroid.common.kotlin.writeToFile
import com.swordfish.lemuroid.lib.core.CoreUpdater
import com.swordfish.lemuroid.lib.core.SharedCores
import com.swordfish.lemuroid.lib.library.CoreID
import com.swordfish.lemuroid.lib.storage.DirectoriesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

/**
 * Downloads libretro cores from the LemuroidCores GitHub repository.
 *
 * Used by the "play" flavor when the APK was not installed from Google Play
 * (sideload, Android TV boxes...), where Play Feature Delivery cannot work.
 * Same logic as the "free" flavor CoreUpdaterImpl.
 */
class GithubCoreDownloader(
    private val directoriesManager: DirectoriesManager,
    private val api: CoreUpdater.CoreManagerApi,
) {
    suspend fun retrieveCore(
        context: Context,
        coreID: CoreID,
    ) {
        findBundledLibrary(context, coreID) ?: downloadCoreFromGithub(coreID)
    }

    private suspend fun downloadCoreFromGithub(coreID: CoreID): File {
        Timber.i("Downloading core $coreID from github")

        val mainCoresDirectory = directoriesManager.getCoresDirectory()
        val coresDirectory = File(mainCoresDirectory, CORES_VERSION).apply { mkdirs() }

        val libFileName = coreID.libretroFileName
        val destFile = File(coresDirectory, libFileName)

        if (destFile.exists()) {
            return destFile
        }

        runCatching { deleteOutdatedCores(mainCoresDirectory, CORES_VERSION) }

        val abi = Build.SUPPORTED_ABIS.first()
        val uri =
            SharedCores.downloadUrl(coreID, abi)?.let { Uri.parse(it) }
                ?: BASE_URI.buildUpon()
                    .appendEncodedPath("raw/$LEMUROID_CORES_VERSION/lemuroid_core_${coreID.coreName}/src/main/jniLibs/")
                    .appendPath(abi)
                    .appendPath(libFileName)
                    .build()

        try {
            val response = api.downloadFile(uri.toString())
            if (!response.isSuccessful) {
                throw Exception(response.errorBody()?.string() ?: "Download error")
            }
            response.body()?.writeToFile(destFile)
            return destFile
        } catch (e: Throwable) {
            destFile.safeDelete()
            throw e
        }
    }

    private suspend fun findBundledLibrary(
        context: Context,
        coreID: CoreID,
    ): File? =
        withContext(Dispatchers.IO) {
            File(context.applicationInfo.nativeLibraryDir)
                .walkBottomUp()
                .firstOrNull { it.name == coreID.libretroFileName }
        }

    private fun deleteOutdatedCores(
        mainCoresDirectory: File,
        version: String,
    ) {
        mainCoresDirectory.listFiles()
            ?.filter { it.name != version }
            ?.forEach { it.deleteRecursively() }
    }

    companion object {
        // Keep in sync with the "free" flavor CoreUpdaterImpl and the app versionName.
        private val CORES_VERSION = SharedCores.VERSION
        private const val LEMUROID_CORES_VERSION = "1.17.0"
        private val BASE_URI: Uri = Uri.parse("https://github.com/Swordfish90/LemuroidCores/")

        private const val PLAY_STORE_PACKAGE = "com.android.vending"

        @Suppress("DEPRECATION")
        fun isInstalledFromPlayStore(context: Context): Boolean {
            return runCatching {
                val pm = context.packageManager
                val installer =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        pm.getInstallSourceInfo(context.packageName).installingPackageName
                    } else {
                        pm.getInstallerPackageName(context.packageName)
                    }
                installer == PLAY_STORE_PACKAGE
            }.getOrDefault(false)
        }
    }
}
