package com.swordfish.neo2fbneo

import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Turns a TerraOnion .neo file (the format Geolith reads) into the zip of a FinalBurn Neo set.
 *
 * The .neo holds the decrypted cartridge: P, S, M, V and C regions one after the other, the C ROMs
 * of each pair interleaved byte by byte. FBNeo wants the ROM files of one of its sets, found by
 * CRC. The S ROM picks the candidate sets; each one is then built ROM by ROM and kept only if
 * every CRC matches.
 */
class NeoConverter(setsJson: String) {
    class Rom(val name: String, val length: Int, val crc: Long, val type: Int)

    class GameSet(val name: String, val parent: String?, val title: String, val roms: List<Rom>)

    class Header(
        val name: String,
        val maker: String,
        val ngh: Int,
        val pOffset: Long,
        val pSize: Long,
        val sOffset: Long,
        val sSize: Long,
        val mOffset: Long,
        val mSize: Long,
        val vOffset: Long,
        val vSize: Long,
        val cOffset: Long,
        val cSize: Long,
    )

    sealed class Result {
        class Converted(val set: GameSet, val zip: File) : Result()

        class NotNeo(val reason: String) : Result()

        class NoMatch(val header: Header, val details: List<String>) : Result()
    }

    val sets: List<GameSet> = parseSets(setsJson)

    fun readHeader(file: File): Header? =
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < HEADER_SIZE) return null
            val h = ByteArray(HEADER_SIZE)
            raf.readFully(h)
            if (h[0] != 'N'.code.toByte() || h[1] != 'E'.code.toByte() ||
                h[2] != 'O'.code.toByte() || h[3] != 1.toByte()
            ) {
                return null
            }
            fun u32(o: Int) =
                (h[o].toLong() and 0xFF) or ((h[o + 1].toLong() and 0xFF) shl 8) or
                    ((h[o + 2].toLong() and 0xFF) shl 16) or ((h[o + 3].toLong() and 0xFF) shl 24)

            fun text(
                o: Int,
                n: Int,
            ): String {
                val end = (o until o + n).firstOrNull { h[it] == 0.toByte() } ?: (o + n)
                return String(h, o, end - o, Charsets.ISO_8859_1).trim()
            }
            val p = u32(4)
            val s = u32(8)
            val m = u32(12)
            val v = u32(16) + u32(20)
            val c = u32(24)
            var offset = HEADER_SIZE.toLong()
            val header =
                Header(
                    name = text(44, 33),
                    maker = text(77, 17),
                    ngh = u32(40).toInt(),
                    pOffset = offset,
                    pSize = p,
                    sOffset = offset + p,
                    sSize = s,
                    mOffset = offset + p + s,
                    mSize = m,
                    vOffset = offset + p + s + m,
                    vSize = v,
                    cOffset = offset + p + s + m + v,
                    cSize = c,
                )
            offset += p + s + m + v + c
            if (offset > raf.length()) null else header
        }

    /**
     * Converts [neo] into "<set>.zip" in [outputDir]. [progress] gets 0..1 and the set being tried.
     */
    fun convert(
        neo: File,
        outputDir: File,
        progress: (Float, String) -> Unit,
    ): Result {
        val header = readHeader(neo) ?: return Result.NotNeo("Không phải file .neo hợp lệ")
        RandomAccessFile(neo, "r").use { raf ->
            val sCrcs = HashMap<Int, Long>()
            fun sCrc(length: Int): Long =
                sCrcs.getOrPut(length) {
                    if (length > header.sSize) -1 else crc(read(raf, header.sOffset, length))
                }

            val candidates =
                sets
                    .filter { set -> set.roms.any { it.type == TYPE_S && sCrc(it.length) == it.crc } }
                    .sortedBy { rank(it) }
            if (candidates.isEmpty()) {
                return Result.NoMatch(header, listOf("Dữ liệu chữ (S ROM) không trùng bộ ROM nào của FBNeo"))
            }

            val details = mutableListOf<String>()
            for (set in candidates) {
                val zip = File(outputDir, "${set.name}.zip")
                val part = File(outputDir, "${set.name}.zip.part")
                val failure =
                    try {
                        build(raf, header, set, part) { p -> progress(p, set.name) }
                    } catch (e: Exception) {
                        part.delete()
                        throw e
                    }
                if (failure == null) {
                    zip.delete()
                    if (!part.renameTo(zip)) {
                        part.copyTo(zip, overwrite = true)
                        part.delete()
                    }
                    return Result.Converted(set, zip)
                }
                part.delete()
                details.add("${set.name}: $failure")
            }
            return Result.NoMatch(header, details)
        }
    }

    /** Writes the set's zip to [out]; returns null when done, else the ROM that did not match. */
    private fun build(
        raf: RandomAccessFile,
        header: Header,
        set: GameSet,
        out: File,
        progress: (Float) -> Unit,
    ): String? {
        val total = set.roms.sumOf { it.length.toLong() }.toFloat()
        var done = 0L
        ZipOutputStream(FileOutputStream(out).buffered(1 shl 20)).use { zip ->
            fun put(
                rom: Rom,
                data: ByteArray,
            ) {
                val entry =
                    ZipEntry(rom.name).apply {
                        method = ZipEntry.STORED
                        size = data.size.toLong()
                        compressedSize = data.size.toLong()
                        crc = rom.crc
                    }
                zip.putNextEntry(entry)
                zip.write(data)
                zip.closeEntry()
                done += data.size
                progress(done / total)
            }

            // Program: as stored, byte-swapped, or with its halves swapped (banked 2 MB P ROMs).
            var offset = header.pOffset
            for (rom in set.roms.filter { it.type == TYPE_P }) {
                if (offset + rom.length > header.pOffset + header.pSize) return "${rom.name} (thiếu dữ liệu)"
                val raw = read(raf, offset, rom.length)
                val data =
                    sequenceOf<() -> ByteArray>(
                        { raw },
                        { wordSwap(raw) },
                        { halfSwap(raw) },
                        { halfSwap(wordSwap(raw)) },
                    ).map { it() }.firstOrNull { crc(it) == rom.crc } ?: return "${rom.name} (CRC khác)"
                put(rom, data)
                offset += rom.length
            }

            // Fix layer, Z80 program and sound samples: as stored, in order.
            val plain =
                listOf(
                    Triple(listOf(TYPE_S), header.sOffset, header.sSize),
                    Triple(listOf(TYPE_M), header.mOffset, header.mSize),
                    Triple(listOf(TYPE_V1, TYPE_V2), header.vOffset, header.vSize),
                )
            for ((types, start, size) in plain) {
                offset = start
                for (rom in set.roms.filter { it.type in types }) {
                    if (offset + rom.length > start + size) return "${rom.name} (thiếu dữ liệu)"
                    val data = read(raf, offset, rom.length)
                    if (crc(data) != rom.crc) return "${rom.name} (CRC khác)"
                    put(rom, data)
                    offset += rom.length
                }
            }

            // Sprites: each pair of C ROMs is interleaved byte by byte in the .neo.
            val cs = set.roms.filter { it.type == TYPE_C }
            if (cs.size % 2 != 0) return "C ROM lẻ"
            offset = header.cOffset
            for (i in cs.indices step 2) {
                val first = cs[i]
                val second = cs[i + 1]
                if (first.length != second.length) return "${first.name} (kích thước khác nhau)"
                if (offset + 2L * first.length > header.cOffset + header.cSize) return "${first.name} (thiếu dữ liệu)"
                val both = read(raf, offset, 2 * first.length)
                var a = ByteArray(first.length)
                var b = ByteArray(first.length)
                for (j in 0 until first.length) {
                    a[j] = both[2 * j]
                    b[j] = both[2 * j + 1]
                }
                val ca = crc(a)
                val cb = crc(b)
                if (ca == second.crc && cb == first.crc) {
                    a = b.also { b = a }
                } else if (ca != first.crc || cb != second.crc) {
                    return "${if (ca != first.crc) first.name else second.name} (CRC khác)"
                }
                put(first, a)
                put(second, b)
                offset += 2L * first.length
            }
        }
        return null
    }

    companion object {
        private const val HEADER_SIZE = 4096
        const val TYPE_P = 1
        const val TYPE_S = 2
        const val TYPE_C = 3
        const val TYPE_M = 4
        const val TYPE_V1 = 5
        const val TYPE_V2 = 6

        private val HACK = Regex("hack|homebrew|\\bHB\\b", RegexOption.IGNORE_CASE)

        /** Original sets first, then decrypted ones, hacks last. */
        private fun rank(set: GameSet) =
            when {
                HACK.containsMatchIn(set.title) -> 2
                set.parent != null -> 1
                else -> 0
            }

        private fun parseSets(json: String): List<GameSet> {
            val array = JSONArray(json)
            return (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                val roms = o.getJSONArray("r")
                GameSet(
                    name = o.getString("n"),
                    parent = if (o.isNull("p")) null else o.getString("p"),
                    title = o.getString("t"),
                    roms =
                        (0 until roms.length()).map { j ->
                            val r = roms.getJSONArray(j)
                            Rom(r.getString(0), r.getInt(1), r.getLong(2), r.getInt(3))
                        },
                )
            }
        }

        private fun read(
            raf: RandomAccessFile,
            offset: Long,
            length: Int,
        ): ByteArray {
            val data = ByteArray(length)
            raf.seek(offset)
            raf.readFully(data)
            return data
        }

        private fun crc(data: ByteArray): Long = CRC32().apply { update(data) }.value

        private fun wordSwap(src: ByteArray): ByteArray {
            val out = ByteArray(src.size)
            var i = 0
            while (i + 1 < src.size) {
                out[i] = src[i + 1]
                out[i + 1] = src[i]
                i += 2
            }
            return out
        }

        private fun halfSwap(src: ByteArray): ByteArray {
            val half = src.size / 2
            val out = ByteArray(src.size)
            System.arraycopy(src, half, out, 0, src.size - half)
            System.arraycopy(src, 0, out, src.size - half, half)
            return out
        }
    }
}
