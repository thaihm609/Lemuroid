package com.swordfish.lemuroid.lib.storage.local

import android.content.Context
import android.net.Uri
import android.os.Build
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipFile

/**
 * Reads the list of files of a zip from its central directory (at the end of the file), like a
 * file manager does, instead of walking the zip as a stream. That works for the zips the stream
 * reader rejects or cannot size: files stored without compression, sizes written after the data,
 * Zip64, other compression methods, names not in UTF-8.
 */
object ZipDirectory {
    data class Entry(val name: String, val size: Long, val compressedSize: Long, val crc: Long)

    private const val EOCD_SIGNATURE = 0x06054b50
    private const val ZIP64_LOCATOR_SIGNATURE = 0x07064b50
    private const val ZIP64_EOCD_SIGNATURE = 0x06064b50
    private const val CENTRAL_SIGNATURE = 0x02014b50
    private const val EOCD_MIN_SIZE = 22
    private const val MAX_COMMENT = 0xFFFF
    private const val MAX_DIRECTORY_SIZE = 8L * 1024 * 1024
    private const val UTF8_FLAG = 0x800
    private const val U32_MAX = 0xFFFFFFFFL
    private val CP437 = runCatching { charset("IBM437") }.getOrDefault(Charsets.ISO_8859_1)

    /** The files of the zip, or null when it cannot be read this way (not seekable, damaged). */
    fun list(
        context: Context,
        uri: Uri,
    ): List<Entry>? =
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).channel.use { read(it) }
            }
        }.onFailure { Timber.w(it, "Cannot read the zip directory of $uri") }.getOrNull()

    private fun read(channel: FileChannel): List<Entry>? {
        val fileSize = channel.size()
        if (fileSize < EOCD_MIN_SIZE) return null

        val tailSize = minOf(fileSize, (EOCD_MIN_SIZE + MAX_COMMENT).toLong()).toInt()
        val tail = readAt(channel, fileSize - tailSize, tailSize)
        val eocd =
            (tailSize - EOCD_MIN_SIZE downTo 0).firstOrNull { tail.getInt(it) == EOCD_SIGNATURE } ?: return null
        val eocdPosition = fileSize - tailSize + eocd

        var count = tail.getShort(eocd + 10).toLong() and 0xFFFF
        var directorySize = tail.getInt(eocd + 12).toLong() and U32_MAX
        var directoryOffset = tail.getInt(eocd + 16).toLong() and U32_MAX

        if (directoryOffset == U32_MAX || directorySize == U32_MAX || count == 0xFFFFL) {
            if (eocdPosition < 20) return null
            val locator = readAt(channel, eocdPosition - 20, 20)
            if (locator.getInt(0) != ZIP64_LOCATOR_SIGNATURE) return null
            val zip64 = readAt(channel, locator.getLong(8), 56)
            if (zip64.getInt(0) != ZIP64_EOCD_SIGNATURE) return null
            count = zip64.getLong(32)
            directorySize = zip64.getLong(40)
            directoryOffset = zip64.getLong(48)
        }
        if (directorySize <= 0 || directorySize > MAX_DIRECTORY_SIZE) return null
        if (directoryOffset + directorySize > fileSize) return null

        val directory = readAt(channel, directoryOffset, directorySize.toInt())
        val entries = mutableListOf<Entry>()
        var position = 0
        while (entries.size < count && position + 46 <= directory.limit()) {
            if (directory.getInt(position) != CENTRAL_SIGNATURE) break
            val flags = directory.getShort(position + 8).toInt()
            val crc = directory.getInt(position + 16).toLong() and U32_MAX
            var compressedSize = directory.getInt(position + 20).toLong() and U32_MAX
            var size = directory.getInt(position + 24).toLong() and U32_MAX
            val nameLength = directory.getShort(position + 28).toInt() and 0xFFFF
            val extraLength = directory.getShort(position + 30).toInt() and 0xFFFF
            val commentLength = directory.getShort(position + 32).toInt() and 0xFFFF

            val nameBytes = ByteArray(nameLength)
            directory.position(position + 46)
            directory.get(nameBytes)

            // Zip64: the sizes that do not fit in 32 bits are in the 0x0001 extra field, in order.
            var extra = position + 46 + nameLength
            val extraEnd = extra + extraLength
            while (extra + 4 <= extraEnd) {
                val id = directory.getShort(extra).toInt() and 0xFFFF
                val length = directory.getShort(extra + 2).toInt() and 0xFFFF
                if (id == 1) {
                    var field = extra + 4
                    if (size == U32_MAX && field + 8 <= extra + 4 + length) {
                        size = directory.getLong(field)
                        field += 8
                    }
                    if (compressedSize == U32_MAX && field + 8 <= extra + 4 + length) {
                        compressedSize = directory.getLong(field)
                    }
                }
                extra += 4 + length
            }

            entries.add(Entry(decodeName(nameBytes, flags), size, compressedSize, crc))
            position += 46 + nameLength + extraLength + commentLength
        }
        return entries
    }

    private fun readAt(
        channel: FileChannel,
        position: Long,
        size: Int,
    ): ByteBuffer {
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        var offset = position
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, offset)
            if (read < 0) break
            offset += read
        }
        buffer.flip()
        return buffer
    }

    /** UTF-8 when the zip says so or the name is valid UTF-8, otherwise the old DOS code page. */
    private fun decodeName(
        bytes: ByteArray,
        flags: Int,
    ): String {
        if (flags and UTF8_FLAG != 0) return String(bytes, Charsets.UTF_8)
        return runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrElse { String(bytes, CP437) }
    }

    /**
     * Extracts [entryName] from a zip file on disk with [ZipFile], which reads the central
     * directory too, trying UTF-8 names and then the DOS code page.
     */
    fun extract(
        zip: File,
        entryName: String,
        destination: File,
    ): Boolean {
        for (charset in listOf(Charsets.UTF_8, CP437)) {
            val done =
                runCatching {
                    openZip(zip, charset).use { file ->
                        val entry = file.getEntry(entryName) ?: return@use false
                        file.getInputStream(entry).use { input ->
                            destination.outputStream().use { input.copyTo(it) }
                        }
                        true
                    }
                }.onFailure { Timber.w(it, "Cannot extract $entryName with $charset") }.getOrDefault(false)
            if (done) return true
        }
        return false
    }

    // A ZipFile with another charset than UTF-8 needs Android 7.
    private fun openZip(
        zip: File,
        charset: java.nio.charset.Charset,
    ): ZipFile =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) ZipFile(zip, charset) else ZipFile(zip)
}
