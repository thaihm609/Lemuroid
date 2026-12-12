package com.swordfish.neo2fbneo

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import kotlin.concurrent.thread

/**
 * A file browser made for a TV remote as much as a touch screen: pick a .neo file (or every .neo
 * of a folder) and get the FBNeo zip next to it, or in Download/FBNeo when that folder is read-only.
 */
class MainActivity : Activity() {
    private class Item(val file: File?, val label: String)

    private lateinit var pathView: TextView
    private lateinit var allButton: Button
    private lateinit var upButton: Button
    private lateinit var listView: ListView
    private var current: File? = null
    private var converter: NeoConverter? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildLayout())
        thread {
            val json = assets.open("sets.json").bufferedReader().use { it.readText() }
            val loaded = NeoConverter(json)
            runOnUiThread { converter = loaded }
        }
        val last = getPreferences(MODE_PRIVATE).getString(PREF_FOLDER, null)?.let { File(it) }
        show(last?.takeIf { it.isDirectory && it.canRead() })
    }

    override fun onResume() {
        super.onResume()
        if (!hasStorageAccess()) askStorageAccess() else show(current)
    }

    @Deprecated("Back to the parent folder before leaving the app")
    override fun onBackPressed() {
        val folder = current
        if (folder != null) show(parentOf(folder)) else super.onBackPressed()
    }

    // region Layout

    private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun buildLayout(): View {
        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.WHITE)
            }
        val header =
            TextView(this).apply {
                text = getString(R.string.app_name)
                setTextColor(Color.WHITE)
                setBackgroundColor(RED)
                textSize = 24f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(20), dp(16), dp(20), dp(4))
            }
        val subtitle =
            TextView(this).apply {
                text = "Chọn file .neo để chuyển thành bộ ROM .zip cho FBNeo (chơi mượt hơn Geolith)."
                setTextColor(Color.WHITE)
                setBackgroundColor(RED)
                textSize = 15f
                setPadding(dp(20), 0, dp(20), dp(14))
            }
        pathView =
            TextView(this).apply {
                setTextColor(INK)
                textSize = 15f
                setPadding(dp(20), dp(12), dp(20), dp(6))
            }
        val buttons =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(16), 0, dp(16), dp(8))
            }
        upButton = button("Thư mục trên") { current?.let { show(parentOf(it)) } }
        allButton = button("Chuyển tất cả .neo ở đây") { current?.let { convertAll(it) } }
        buttons.addView(upButton)
        buttons.addView(allButton)
        listView =
            ListView(this).apply {
                setOnItemClickListener { _, _, position, _ ->
                    @Suppress("UNCHECKED_CAST")
                    val item = (adapter as ArrayAdapter<Item>).getItem(position) ?: return@setOnItemClickListener
                    val file = item.file
                    when {
                        file == null -> Unit
                        file.isDirectory -> show(file)
                        else -> convertFiles(listOf(file))
                    }
                }
            }
        root.addView(header)
        root.addView(subtitle)
        root.addView(pathView)
        root.addView(buttons)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun button(
        label: String,
        onClick: () -> Unit,
    ) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        setOnClickListener { onClick() }
        layoutParams =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
    }

    // endregion

    // region Browsing

    private fun roots(): List<File> {
        val primary = Environment.getExternalStorageDirectory()
        val others =
            File("/storage").listFiles()
                ?.filter { it.isDirectory && it.canRead() && it.name != "emulated" && it.name != "self" }
                .orEmpty()
        return (listOf(primary) + others).distinctBy { it.absolutePath }
    }

    private fun parentOf(folder: File): File? {
        if (roots().any { it.absolutePath == folder.absolutePath }) return null
        return folder.parentFile?.takeIf { it.canRead() }
    }

    private fun show(folder: File?) {
        current = folder
        getPreferences(MODE_PRIVATE).edit().putString(PREF_FOLDER, folder?.absolutePath).apply()
        val items =
            if (folder == null) {
                pathView.text = "Chọn bộ nhớ"
                roots().map { Item(it, if (it == Environment.getExternalStorageDirectory()) "Bộ nhớ trong" else "Thẻ nhớ / USB: ${it.name}") }
            } else {
                pathView.text = folder.absolutePath
                val children = folder.listFiles().orEmpty()
                val folders = children.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
                val neos = neoFiles(folder)
                folders.map { Item(it, "${it.name}/") } +
                    neos.map { Item(it, "${it.name}   (${mb(it.length())})") } +
                    if (folders.isEmpty() && neos.isEmpty()) listOf(Item(null, "Thư mục trống")) else emptyList()
            }
        upButton.visibility = if (folder == null) View.GONE else View.VISIBLE
        allButton.visibility = if (folder != null && neoFiles(folder).size > 1) View.VISIBLE else View.GONE
        listView.adapter =
            object : ArrayAdapter<Item>(this, android.R.layout.simple_list_item_1, items) {
                override fun getView(
                    position: Int,
                    convertView: View?,
                    parent: ViewGroup,
                ): View =
                    (super.getView(position, convertView, parent) as TextView).apply {
                        val item = getItem(position)
                        text = item?.label
                        textSize = 18f
                        setTextColor(if (item?.file?.isFile == true) BLUE else INK)
                        typeface = if (item?.file?.isFile == true) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    }
            }
        listView.requestFocus()
    }

    private fun neoFiles(folder: File) =
        folder.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".neo", ignoreCase = true) }
            .sortedBy { it.name.lowercase() }

    // endregion

    // region Converting

    private fun convertAll(folder: File) = convertFiles(neoFiles(folder))

    private fun convertFiles(files: List<File>) {
        if (busy || files.isEmpty()) return
        val conv = converter
        if (conv == null) {
            message("Đang nạp danh sách bộ ROM, thử lại sau giây lát.")
            return
        }
        busy = true
        val status =
            TextView(this).apply {
                textSize = 16f
                setPadding(dp(24), dp(16), dp(24), dp(8))
            }
        val bar =
            ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                setPadding(dp(24), 0, dp(24), dp(16))
            }
        val box =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(status)
                addView(bar)
            }
        val dialog =
            AlertDialog.Builder(this)
                .setTitle("Đang chuyển đổi")
                .setView(box)
                .setCancelable(false)
                .show()

        thread {
            val report = StringBuilder()
            for ((index, file) in files.withIndex()) {
                val prefix = if (files.size > 1) "(${index + 1}/${files.size}) " else ""
                runOnUiThread {
                    status.text = "$prefix${file.name}"
                    bar.progress = 0
                }
                val outputDir = outputDirFor(file)
                val line =
                    try {
                        when (
                            val result =
                                conv.convert(file, outputDir) { p, set ->
                                    runOnUiThread {
                                        status.text = "$prefix${file.name}\nBộ FBNeo: $set"
                                        bar.progress = (p * 1000).toInt()
                                    }
                                }
                        ) {
                            is NeoConverter.Result.Converted ->
                                "✓ ${file.name}\n   → ${result.zip.absolutePath}\n   ${result.set.title}"
                            is NeoConverter.Result.NotNeo -> "✕ ${file.name}: ${result.reason}"
                            is NeoConverter.Result.NoMatch ->
                                "✕ ${file.name}: FBNeo không có bộ ROM khớp\n   " +
                                    result.details.take(3).joinToString("\n   ")
                        }
                    } catch (e: Throwable) {
                        "✕ ${file.name}: lỗi ${e.message ?: e.javaClass.simpleName}"
                    }
                report.append(line).append("\n\n")
            }
            runOnUiThread {
                busy = false
                dialog.dismiss()
                show(current)
                AlertDialog.Builder(this)
                    .setTitle("Kết quả")
                    .setMessage(
                        report.toString().trim() +
                            "\n\nChép file .zip vào thư mục game arcade (cùng chỗ với neogeo.zip), " +
                            "giữ nguyên tên file, rồi quét lại thư viện trong Lemuroid.",
                    )
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    /** The .neo's own folder when the app may write there, otherwise Download/FBNeo. */
    private fun outputDirFor(file: File): File {
        val folder = file.parentFile
        if (folder != null) {
            val probe = File(folder, ".neo2fbneo-probe")
            val writable = runCatching { probe.createNewFile() || probe.exists() }.getOrDefault(false)
            probe.delete()
            if (writable) return folder
        }
        return File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "FBNeo").apply { mkdirs() }
    }

    // endregion

    // region Permissions

    private fun hasStorageAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    private var asked = false

    private fun askStorageAccess() {
        if (asked) {
            pathView.text = "Cần quyền đọc/ghi bộ nhớ để tìm file .neo. Mở lại app để cấp quyền."
            return
        }
        asked = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            AlertDialog.Builder(this)
                .setTitle("Cấp quyền truy cập file")
                .setMessage("App cần quyền \"Quản lý tất cả các tệp\" để đọc file .neo và ghi file .zip bên cạnh.")
                .setPositiveButton("Mở cài đặt") { _, _ ->
                    val intent =
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                    runCatching { startActivity(intent) }
                        .onFailure { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_STORAGE,
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_STORAGE && hasStorageAccess()) show(current)
    }

    // endregion

    private fun message(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

    companion object {
        private const val PREF_FOLDER = "folder"
        private const val REQUEST_STORAGE = 1
        private val RED = Color.rgb(0xE3, 0x12, 0x2B)
        private val BLUE = Color.rgb(0x1D, 0x3F, 0xA8)
        private val INK = Color.rgb(0x0D, 0x15, 0x30)

        private fun mb(bytes: Long) = String.format("%.1f MB", bytes / 1048576.0)
    }
}
