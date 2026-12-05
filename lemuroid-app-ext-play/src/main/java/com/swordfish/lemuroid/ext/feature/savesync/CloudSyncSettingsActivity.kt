package com.swordfish.lemuroid.ext.feature.savesync

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import com.swordfish.lemuroid.ext.R
import com.swordfish.lemuroid.ext.onedrive.OneDriveSync
import com.swordfish.lemuroid.lib.storage.DirectoriesManager

/**
 * Lets the user pick which cloud to link or unlink: Google Drive or OneDrive.
 * Works with a TV remote (plain list dialog).
 */
class CloudSyncSettingsActivity : Activity() {
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val directoriesManager = DirectoriesManager(applicationContext)
        val googleDrive = GoogleDriveSync(applicationContext, directoriesManager)
        val oneDrive = OneDriveSync(applicationContext, directoriesManager)

        val items =
            arrayOf(
                "${GoogleDriveSync.PROVIDER_NAME}\n${googleDrive.getConfigInfo()}",
                "${OneDriveSync.PROVIDER_NAME}\n${oneDrive.getConfigInfo()}",
            )

        dialog =
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.cloud_sync_choose_title)
                .setItems(items) { _, which ->
                    val target =
                        when (which) {
                            0 -> googleDrive.getSettingsActivity()
                            else -> oneDrive.getSettingsActivity()
                        }
                    startActivity(Intent(this, target))
                    finish()
                }
                .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }
}
