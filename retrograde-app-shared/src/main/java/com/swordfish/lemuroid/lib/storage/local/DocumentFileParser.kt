package com.swordfish.lemuroid.lib.storage.local

import android.content.Context
import com.swordfish.lemuroid.common.kotlin.calculateCrc32
import com.swordfish.lemuroid.common.kotlin.toStringCRC32
import com.swordfish.lemuroid.lib.library.SystemID
import com.swordfish.lemuroid.lib.storage.BaseStorageFile
import com.swordfish.lemuroid.lib.storage.StorageFile
import com.swordfish.lemuroid.lib.storage.scanner.SerialScanner
import timber.log.Timber
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

object DocumentFileParser {
    private const val MAX_CHECKED_ENTRIES = 3
    private const val SINGLE_ARCHIVE_THRESHOLD = 0.9
    private const val MAX_SIZE_CRC32 = 1_000_000_000
    private const val MAX_STREAMED_ENTRIES = 8

    // Resource forks the Mac adds to its zips, never the game.
    private val IGNORED_ENTRY_PREFIXES = listOf("__MACOSX/")

    fun parseDocumentFile(
        context: Context,
        baseStorageFile: BaseStorageFile,
    ): StorageFile {
        return if (baseStorageFile.extension.equals("zip", ignoreCase = true)) {
            Timber.d("Detected zip file. ${baseStorageFile.name}")
            parseZipFile(context, baseStorageFile)
        } else {
            Timber.d("Detected standard file. ${baseStorageFile.name}")
            parseStandardFile(context, baseStorageFile)
        }
    }

    private fun parseZipFile(
        context: Context,
        baseStorageFile: BaseStorageFile,
    ): StorageFile {
        // neogeo.zip anywhere: Geolith (.neo games) needs it in system/, FBNeo in system/fbneo.
        if (ArcadeFiles.isNeoGeoBios(baseStorageFile.name)) {
            copyArcadeBios(context, baseStorageFile)
        }
        val compressedGame =
            runCatching {
                val inputStream = context.contentResolver.openInputStream(baseStorageFile.uri)
                ZipInputStream(inputStream).use {
                    findGameEntry(it, baseStorageFile.size)?.let { entry ->
                        Timber.d("Handing zip file as compressed game: ${baseStorageFile.name}")
                        parseCompressedGame(baseStorageFile, entry, it)
                    }
                }
            }.onFailure { Timber.w(it, "Cannot stream ${baseStorageFile.name}") }.getOrNull()
                ?: parseZipDirectory(context, baseStorageFile)
                ?: parseStreamedZip(context, baseStorageFile)
        if (compressedGame != null) return compressedGame

        Timber.d("Handing zip file as standard: ${baseStorageFile.name}")
        return parseArcadeZip(context, baseStorageFile) ?: parseStandardFile(context, baseStorageFile)
    }

    /**
     * The zips the stream reader cannot handle (stored files, sizes after the data, Zip64, other
     * compression methods, names not in UTF-8, see [ZipDirectory]) are read from their directory.
     */
    private fun parseZipDirectory(
        context: Context,
        baseStorageFile: BaseStorageFile,
    ): StorageFile? {
        // Arcade sets are many ROM chips, never one game file.
        if (baseStorageFile.size <= 0 || ArcadeFiles.isArcadeFolder(baseStorageFile.path)) return null
        val entries = ZipDirectory.list(context, baseStorageFile.uri) ?: return null
        val entry =
            entries
                .filter { !it.name.endsWith("/") }
                .filter { IGNORED_ENTRY_PREFIXES.none { prefix -> it.name.startsWith(prefix) } }
                .firstOrNull {
                    it.compressedSize > 0 &&
                        it.compressedSize.toFloat() / baseStorageFile.size > SINGLE_ARCHIVE_THRESHOLD
                }
                ?: return null

        Timber.d("Handing zip file as compressed game from its directory: ${baseStorageFile.name}")
        val diskInfo =
            runCatching {
                ZipInputStream(context.contentResolver.openInputStream(baseStorageFile.uri)).use { zip ->
                    generateSequence { zip.nextEntry }.firstOrNull { it.name == entry.name } ?: return@use null
                    SerialScanner.extractInfo(entry.name, zip)
                }
            }.getOrNull() ?: SerialScanner.extractInfo(entry.name, ByteArray(0).inputStream())

        return StorageFile(
            entry.name,
            entry.size,
            entry.crc.toStringCRC32(),
            diskInfo.serial,
            baseStorageFile.uri,
            baseStorageFile.uri.path,
            diskInfo.systemID,
        )
    }

    /**
     * Zips written as a stream (the iPhone/Mac "Compress", many phone apps) only store the sizes
     * after each file's data, so [findGameEntry] sees no size and the game was not listed. Here
     * every entry is read through, which fills in its sizes and CRC, and the zip is opened again
     * at the game entry.
     */
    private fun parseStreamedZip(
        context: Context,
        baseStorageFile: BaseStorageFile,
    ): StorageFile? {
        // Arcade sets are many ROM chips, never one game file.
        if (baseStorageFile.size <= 0 || ArcadeFiles.isArcadeFolder(baseStorageFile.path)) return null
        val (gameIndex, gameEntry) =
            runCatching {
                ZipInputStream(context.contentResolver.openInputStream(baseStorageFile.uri)).use { zip ->
                    var index = 0
                    var found: Pair<Int, ZipEntry>? = null
                    while (found == null && index <= MAX_STREAMED_ENTRIES) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory || entry.compressedSize >= 0) {
                            index++
                            continue
                        }
                        zip.closeEntry() // reads the data and the sizes written after it
                        if (isGameEntry(entry, baseStorageFile.size, IGNORED_ENTRY_PREFIXES)) {
                            found = index to entry
                        }
                        index++
                    }
                    found
                }
            }.onFailure { Timber.e(it, "Cannot read ${baseStorageFile.name}") }.getOrNull() ?: return null

        return runCatching {
            ZipInputStream(context.contentResolver.openInputStream(baseStorageFile.uri)).use { zip ->
                // The entry of the first pass carries the size and CRC; this stream is at its data.
                var entry: ZipEntry? = null
                repeat(gameIndex + 1) { entry = zip.nextEntry }
                if (entry?.name != gameEntry.name) return@use null
                Timber.d("Handing streamed zip file as compressed game: ${baseStorageFile.name}")
                parseCompressedGame(baseStorageFile, gameEntry, zip)
            }
        }.onFailure { Timber.e(it, "Cannot read ${baseStorageFile.name}") }.getOrNull()
    }

    /**
     * A zip of ROM chips in an arcade folder (see [ArcadeFiles]) is an FBNeo game, even when the
     * libretro database does not know it. BIOS sets found there are copied to system/fbneo.
     */
    private fun parseArcadeZip(
        context: Context,
        baseStorageFile: BaseStorageFile,
    ): StorageFile? {
        if (!ArcadeFiles.isArcadeFolder(baseStorageFile.path)) return null
        if (ArcadeFiles.isBios(baseStorageFile.name)) {
            copyArcadeBios(context, baseStorageFile)
            return null
        }
        Timber.d("Handing zip file as arcade game: ${baseStorageFile.name}")
        return StorageFile(
            baseStorageFile.name,
            baseStorageFile.size,
            null,
            null,
            baseStorageFile.uri,
            baseStorageFile.uri.path,
            SystemID.FBNEO,
        )
    }

    private fun copyArcadeBios(
        context: Context,
        baseStorageFile: BaseStorageFile,
    ) {
        val system = File(context.filesDir, "system")
        val name = baseStorageFile.name.lowercase()
        val destinations = mutableListOf(File(File(system, "fbneo"), name))
        if (ArcadeFiles.isNeoGeoBios(name)) destinations.add(File(system, name))
        for (destination in destinations) {
            runCatching {
                destination.parentFile?.mkdirs()
                if (destination.exists() && destination.length() == baseStorageFile.size) return@runCatching
                context.contentResolver.openInputStream(baseStorageFile.uri)?.use { input ->
                    destination.outputStream().use { input.copyTo(it) }
                }
                Timber.i("Copied arcade BIOS ${baseStorageFile.name} to $destination")
            }.onFailure { Timber.e(it, "Cannot copy arcade BIOS ${baseStorageFile.name}") }
        }
    }

    private fun parseCompressedGame(
        baseStorageFile: BaseStorageFile,
        entry: ZipEntry,
        zipInputStream: ZipInputStream,
    ): StorageFile {
        Timber.d("Processing zipped entry: ${entry.name}")

        val diskInfo = SerialScanner.extractInfo(entry.name, zipInputStream)

        return StorageFile(
            entry.name,
            entry.size,
            entry.crc.toStringCRC32(),
            diskInfo.serial,
            baseStorageFile.uri,
            baseStorageFile.uri.path,
            diskInfo.systemID,
        )
    }

    private fun parseStandardFile(
        context: Context,
        baseStorageFile: BaseStorageFile,
    ): StorageFile {
        val diskInfo =
            context.contentResolver.openInputStream(baseStorageFile.uri)
                ?.let { inputStream -> SerialScanner.extractInfo(baseStorageFile.name, inputStream) }

        val crc32 =
            if (baseStorageFile.size < MAX_SIZE_CRC32 && diskInfo?.serial == null) {
                context.contentResolver.openInputStream(baseStorageFile.uri)?.calculateCrc32()
            } else {
                null
            }

        Timber.d("Parsed standard file: $baseStorageFile")

        return StorageFile(
            baseStorageFile.name,
            baseStorageFile.size,
            crc32,
            diskInfo?.serial,
            baseStorageFile.uri,
            baseStorageFile.uri.path,
            diskInfo?.systemID,
        )
    }

    /* Finds a zip entry which we assume is a game. Lemuroid only supports single archive games,
       so we are looking for an entry which occupies a large percentage of the archive space.
       This is very fast heuristic to compute and avoids reading the whole stream in most
       scenarios.*/
    fun findGameEntry(
        openedInputStream: ZipInputStream,
        fileSize: Long = -1,
    ): ZipEntry? {
        for (i in 0..MAX_CHECKED_ENTRIES) {
            val entry = openedInputStream.nextEntry ?: break
            if (!isGameEntry(entry, fileSize)) continue
            return entry
        }
        return null
    }

    private fun isGameEntry(
        entry: ZipEntry,
        fileSize: Long,
        ignoredPrefixes: List<String> = emptyList(),
    ): Boolean {
        if (fileSize <= 0 || entry.compressedSize <= 0) return false
        if (ignoredPrefixes.any { entry.name.startsWith(it) }) return false
        return (entry.compressedSize.toFloat() / fileSize.toFloat()) > SINGLE_ARCHIVE_THRESHOLD
    }
}
