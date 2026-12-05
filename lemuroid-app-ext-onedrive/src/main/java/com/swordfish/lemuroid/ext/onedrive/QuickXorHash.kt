package com.swordfish.lemuroid.ext.onedrive

import android.util.Base64
import java.io.File

/**
 * QuickXorHash, the content hash OneDrive returns for every file (file.hashes.quickXorHash).
 * Port of the reference implementation published by Microsoft.
 *
 * Used to detect files whose timestamp changed but whose content is identical, so that
 * they are not transferred again.
 */
class QuickXorHash {
    private val data = LongArray((WIDTH_IN_BITS - 1) / 64 + 1)
    private var lengthSoFar = 0L
    private var shiftSoFar = 0

    fun update(
        array: ByteArray,
        start: Int,
        size: Int,
    ) {
        var vectorArrayIndex = shiftSoFar / 64
        var vectorOffset = shiftSoFar % 64
        val iterations = minOf(size, WIDTH_IN_BITS)

        for (i in 0 until iterations) {
            val isLastCell = vectorArrayIndex == data.size - 1
            val bitsInVectorCell = if (isLastCell) BITS_IN_LAST_CELL else 64

            if (vectorOffset <= bitsInVectorCell - 8) {
                var j = start + i
                while (j < size + start) {
                    data[vectorArrayIndex] = data[vectorArrayIndex] xor
                        ((array[j].toLong() and 0xFF) shl vectorOffset)
                    j += WIDTH_IN_BITS
                }
            } else {
                val index1 = vectorArrayIndex
                val index2 = if (isLastCell) 0 else vectorArrayIndex + 1
                val low = bitsInVectorCell - vectorOffset

                var xoredByte = 0L
                var j = start + i
                while (j < size + start) {
                    xoredByte = xoredByte xor (array[j].toLong() and 0xFF)
                    j += WIDTH_IN_BITS
                }
                data[index1] = data[index1] xor (xoredByte shl vectorOffset)
                data[index2] = data[index2] xor (xoredByte ushr low)
            }

            vectorOffset += SHIFT
            while (vectorOffset >= bitsInVectorCell) {
                vectorArrayIndex = if (isLastCell) 0 else vectorArrayIndex + 1
                vectorOffset -= bitsInVectorCell
            }
        }

        shiftSoFar = ((shiftSoFar + SHIFT.toLong() * (size % WIDTH_IN_BITS)) % WIDTH_IN_BITS).toInt()
        lengthSoFar += size
    }

    fun digest(): ByteArray {
        val result = ByteArray((WIDTH_IN_BITS - 1) / 8 + 1)

        for (cell in data.indices) {
            val bytesInCell = if (cell == data.size - 1) result.size - cell * 8 else 8
            for (b in 0 until bytesInCell) {
                // Little endian, like BitConverter.GetBytes in the reference implementation.
                result[cell * 8 + b] = (data[cell] ushr (8 * b)).toByte()
            }
        }

        for (b in 0 until 8) {
            val index = WIDTH_IN_BITS / 8 - 8 + b
            result[index] = (result[index].toInt() xor (lengthSoFar ushr (8 * b)).toInt()).toByte()
        }

        return result
    }

    companion object {
        private const val BITS_IN_LAST_CELL = 32
        private const val SHIFT = 11
        private const val WIDTH_IN_BITS = 160

        /** Base64 QuickXorHash of a file, comparable with OneDrive's quickXorHash. */
        fun of(file: File): String {
            val hash = QuickXorHash()
            val buffer = ByteArray(64 * 1024)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) hash.update(buffer, 0, read)
                }
            }
            return Base64.encodeToString(hash.digest(), Base64.NO_WRAP)
        }
    }
}
