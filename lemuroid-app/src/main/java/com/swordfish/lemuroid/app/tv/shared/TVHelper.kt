package com.swordfish.lemuroid.app.tv.shared

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment

object TVHelper {
    fun isSAFSupported(context: Context): Boolean {
        val packageManager = context.packageManager

        val isStandardHardware =
            listOf(
                !packageManager.hasSystemFeature("android.hardware.type.television"),
                !packageManager.hasSystemFeature("android.hardware.type.watch"),
                !packageManager.hasSystemFeature("android.hardware.type.automotive"),
            ).all { it }

        val isNotLegacyStorage =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !Environment.isExternalStorageLegacy()

        // Some TVs (e.g. Onn / Google TV) ship without the system folder picker (DocumentsUI).
        // A file manager installed later can answer the same request but not really work as a picker,
        // so only the system's own DocumentsUI counts.
        val hasFolderPicker =
            packageManager.queryIntentActivities(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 0)
                .any { it.activityInfo?.packageName?.contains("documentsui") == true }

        return isStandardHardware || (isNotLegacyStorage && hasFolderPicker)
    }

    /** Legacy (plain file) storage needs "all files access" on Android 11+. */
    fun hasLegacyStorageAccess(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager()
        }
        val result =
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.READ_EXTERNAL_STORAGE,
            )
        return result == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun isTV(context: Context): Boolean {
        val packageManager = context.packageManager
        return packageManager.hasSystemFeature("android.hardware.type.television")
    }
}
