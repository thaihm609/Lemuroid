package com.swordfish.lemuroid.app.shared.storage

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.swordfish.lemuroid.R
import timber.log.Timber

/**
 * Asks once for the permission that lets games be read straight from their folder (see
 * DirectGameFiles): "All files access" on Android 11+, the storage permission before.
 * Without it everything works as before, games are only copied to the cache first.
 */
object DirectAccessPermission {
    private const val PREFS = "direct_access"
    private const val KEY_ASKED = "asked"
    private const val REQUEST_CODE = 4242

    fun isGranted(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    fun askOnce(activity: Activity) {
        if (isGranted(activity)) return
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ASKED, false)) return
        prefs.edit().putBoolean(KEY_ASKED, true).apply()

        AlertDialog.Builder(activity)
            .setTitle(R.string.direct_access_title)
            .setMessage(R.string.direct_access_message)
            .setPositiveButton(R.string.direct_access_allow) { _, _ -> request(activity) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun request(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
                REQUEST_CODE,
            )
            return
        }
        val intents =
            listOf(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${activity.packageName}"),
                ),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
        for (intent in intents) {
            val started = runCatching { activity.startActivity(intent) }.isSuccess
            if (started) return
        }
        Timber.w("No screen to grant All files access on this device")
    }
}
