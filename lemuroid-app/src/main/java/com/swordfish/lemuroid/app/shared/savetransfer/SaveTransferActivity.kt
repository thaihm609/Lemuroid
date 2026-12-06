package com.swordfish.lemuroid.app.shared.savetransfer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.format.DateFormat
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.game.GameProcessLock
import com.swordfish.lemuroid.lib.library.db.entity.Game
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.util.Date
import kotlin.concurrent.thread

/**
 * Exports or imports the battery save (.srm) of a single game.
 *
 * Android TV boxes usually ship without a working document picker, so:
 *  - export always writes to the public "Download/Lemuroid" folder (kept after uninstalling);
 *  - import can use any installed file picker (e.g. a file manager), or a list of .srm/.sav files
 *    found in Download, Download/Lemuroid and the game's ROM folder.
 *
 * The file name is the ROM name with the .srm extension, the same convention used by RetroArch,
 * so saves can be moved between the two apps.
 */
class SaveTransferActivity : Activity() {
    private lateinit var game: Game
    private var pendingAction: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = intent.getSerializableExtra(EXTRA_GAME) as? Game ?: return finish()
        if (savedInstanceState == null) {
            showMainMenu()
        }
    }

    private fun showMainMenu() {
        val hasSave = saveFile().let { it.exists() && it.length() > 0 }
        val options = mutableListOf<Pair<String, () -> Unit>>()

        if (hasSave) {
            options += getString(R.string.save_transfer_export) to ::exportSave
        }
        if (hasUsableFilePicker()) {
            options += getString(R.string.save_transfer_import_picker) to ::openFilePicker
        }
        options += getString(R.string.save_transfer_import_found) to { withStoragePermission(READ, ::showFoundFiles) }

        val subtitle =
            if (hasSave) {
                getString(R.string.save_transfer_current, formatDate(saveFile().lastModified()))
            } else {
                getString(R.string.save_transfer_no_save)
            }

        dialogBuilder()
            .setTitle("${displayName()}\n$subtitle")
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    // region Export

    private fun exportSave() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            withStoragePermission(WRITE) { runExport() }
        } else {
            runExport()
        }
    }

    private fun runExport() {
        val source = saveFile()
        runInBackground(
            task = {
                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
                    exportWithMediaStore(source)
                } else {
                    exportWithFile(source)
                }
            },
            onSuccess = { location -> showResult(getString(R.string.save_transfer_export_done, location)) },
        )
    }

    private fun exportWithFile(source: File): String {
        val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), EXPORT_FOLDER)
        directory.mkdirs()
        val target = File(directory, source.name)
        source.copyTo(target, overwrite = true)
        target.setLastModified(source.lastModified())
        return target.absolutePath
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportWithMediaStore(source: File): String {
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$EXPORT_FOLDER/"
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI

        val existing =
            contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(source.name, relativePath),
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) Uri.withAppendedPath(collection, cursor.getLong(0).toString()) else null
            }

        val target =
            existing ?: contentResolver.insert(
                collection,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                },
            ) ?: throw IllegalStateException("Unable to create the export file")

        contentResolver.openOutputStream(target, "wt").use { output ->
            requireNotNull(output) { "Unable to open the export file" }
            source.inputStream().use { it.copyTo(output) }
        }
        return relativePath + source.name
    }

    // endregion

    // region Import

    private fun hasUsableFilePicker(): Boolean {
        return runCatching {
            packageManager.queryIntentActivities(filePickerIntent(), 0)
                .any { it.activityInfo.packageName !in STUB_PICKER_PACKAGES }
        }.getOrDefault(false)
    }

    private fun filePickerIntent() =
        Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }

    private fun openFilePicker() {
        runCatching {
            startActivityForResult(filePickerIntent(), REQUEST_PICK_FILE)
        }.onFailure {
            Timber.e(it, "Unable to open file picker")
            showResult(getString(R.string.save_transfer_no_picker))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_FILE) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) {
            finish()
            return
        }
        confirmImport(uri.lastPathSegment ?: uri.toString()) {
            contentResolver.openInputStream(uri) ?: throw IllegalStateException("Unable to read $uri")
        }
    }

    private fun showFoundFiles() {
        runInBackground(
            task = { findCandidateFiles() },
            onSuccess = { files ->
                if (files.isEmpty()) {
                    showResult(getString(R.string.save_transfer_nothing_found, EXPORT_FOLDER))
                    return@runInBackground
                }
                val labels =
                    files.map { file ->
                        "${file.name}\n${formatDate(file.lastModified())} · ${file.parentFile?.name.orEmpty()}"
                    }
                dialogBuilder()
                    .setTitle(R.string.save_transfer_choose_file)
                    .setItems(labels.toTypedArray()) { _, which ->
                        val file = files[which]
                        confirmImport(file.name) { file.inputStream() }
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
                    .setOnCancelListener { finish() }
                    .show()
            },
        )
    }

    private fun findCandidateFiles(): List<File> {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val romFolder =
            runCatching {
                Uri.parse(game.fileUri).takeIf { it.scheme == "file" }?.path?.let { File(it).parentFile }
            }.getOrNull()

        val folders = listOfNotNull(File(downloads, EXPORT_FOLDER), downloads, romFolder).distinct()
        val baseName = saveFile().nameWithoutExtension.lowercase()

        return folders
            .flatMap { folder -> folder.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && it.extension.lowercase() in IMPORT_EXTENSIONS && it.length() in 1..MAX_SAVE_SIZE }
            .distinctBy { it.absolutePath }
            .sortedWith(
                compareByDescending<File> { it.nameWithoutExtension.lowercase() == baseName }
                    .thenByDescending { it.lastModified() },
            )
            .take(MAX_LISTED_FILES)
    }

    private fun confirmImport(
        sourceName: String,
        openSource: () -> InputStream,
    ) {
        if (GameProcessLock.isHeldByAnotherProcess(applicationContext)) {
            showResult(getString(R.string.save_transfer_close_game_first))
            return
        }
        dialogBuilder()
            .setTitle(R.string.save_transfer_confirm_title)
            .setMessage(getString(R.string.save_transfer_confirm_message, sourceName, displayName()))
            .setPositiveButton(R.string.save_transfer_confirm_ok) { _, _ -> runImport(openSource) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun runImport(openSource: () -> InputStream) {
        runInBackground(
            task = {
                val bytes = openSource().use { it.readBytes() }
                require(bytes.isNotEmpty()) { "Empty file" }
                require(bytes.size <= MAX_SAVE_SIZE) { "File too big" }

                val target = saveFile()
                target.parentFile?.mkdirs()
                if (target.exists() && target.length() > 0) {
                    target.copyTo(File(target.parentFile, target.name + BACKUP_SUFFIX), overwrite = true)
                }
                val tmp = File(target.parentFile, target.name + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.delete()
                    check(tmp.renameTo(target)) { "Unable to write ${target.name}" }
                }
                target.name
            },
            onSuccess = { name -> showResult(getString(R.string.save_transfer_import_done, name)) },
        )
    }

    // endregion

    // region Helpers

    private fun saveFile(): File {
        val savesDirectory = File(getExternalFilesDir(null), "saves")
        return File(savesDirectory, "${game.fileName.substringBeforeLast(".")}.srm")
    }

    private fun displayName() = game.customName?.takeIf { it.isNotBlank() } ?: game.title

    private fun formatDate(time: Long): String {
        val date = Date(time)
        return "${DateFormat.getDateFormat(this).format(date)} ${DateFormat.getTimeFormat(this).format(date)}"
    }

    private fun dialogBuilder() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun showResult(message: String) {
        if (isFinishing || isDestroyed) return
        dialogBuilder()
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun <T> runInBackground(
        task: () -> T,
        onSuccess: (T) -> Unit,
    ) {
        thread(name = "save-transfer") {
            val result = runCatching(task)
            runOnUiThread {
                result
                    .onSuccess(onSuccess)
                    .onFailure {
                        Timber.e(it, "Save transfer failed")
                        showResult(getString(R.string.save_transfer_failed, it.message ?: it.javaClass.simpleName))
                    }
            }
        }
    }

    private fun withStoragePermission(
        permission: String,
        action: () -> Unit,
    ) {
        val needed = Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q || permission == READ
        if (!needed || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            action()
            return
        }
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            action()
            return
        }
        pendingAction = action
        requestPermissions(arrayOf(permission), REQUEST_PERMISSION)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_PERMISSION) return
        val action = pendingAction
        pendingAction = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && action != null) {
            action()
        } else {
            Toast.makeText(this, R.string.save_transfer_permission_denied, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    // endregion

    companion object {
        private const val EXTRA_GAME = "EXTRA_GAME"
        private const val REQUEST_PICK_FILE = 1
        private const val REQUEST_PERMISSION = 2
        private const val EXPORT_FOLDER = "Lemuroid"
        private const val BACKUP_SUFFIX = ".bak"
        private const val MAX_SAVE_SIZE = 16L * 1024 * 1024
        private const val MAX_LISTED_FILES = 50
        private const val READ = Manifest.permission.READ_EXTERNAL_STORAGE
        private const val WRITE = Manifest.permission.WRITE_EXTERNAL_STORAGE
        private val IMPORT_EXTENSIONS = setOf("srm", "sav")

        // Android TV ships placeholder activities that only show "no app can perform this action".
        private val STUB_PICKER_PACKAGES = setOf("com.google.android.tv.frameworkpackagestubs")

        fun start(
            context: Context,
            game: Game,
        ) {
            context.startActivity(
                Intent(context, SaveTransferActivity::class.java).apply {
                    putExtra(EXTRA_GAME, game)
                },
            )
        }
    }
}
