package dev.discplayer.library

import java.io.File
import java.io.RandomAccessFile

/** Just enough ISO9660 to look inside DVD images: list directories and read small files. */
class Iso9660(file: File) : AutoCloseable {
    data class Entry(val name: String, val extent: Long, val size: Int, val isDir: Boolean)

    private val f = RandomAccessFile(file, "r")
    private val root: Entry?

    init {
        val pvd = read(16, 2048)
        root = if (pvd[0].toInt() == 1 && String(pvd, 1, 5, Charsets.US_ASCII) == "CD001")
            Entry("", le32(pvd, 156 + 2).toLong(), le32(pvd, 156 + 10), true) else null
    }

    val isValid: Boolean get() = root != null

    /** Entries of the root directory, or of the directory at [path] ("VIDEO_TS"). Names are upper case without ";1". */
    fun list(path: String = ""): List<Entry> {
        var dir = root ?: return emptyList()
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            dir = list(dir).firstOrNull { it.isDir && it.name == part.uppercase() } ?: return emptyList()
        }
        return list(dir)
    }

    fun readFile(path: String, maxBytes: Int): ByteArray? {
        val name = path.substringAfterLast('/').uppercase()
        val e = list(path.substringBeforeLast('/', "")).firstOrNull { !it.isDir && it.name == name } ?: return null
        return read(e.extent, minOf(e.size, maxBytes))
    }

    private fun list(dir: Entry): List<Entry> {
        val size = dir.size.coerceAtMost(64 * 2048)
        val data = read(dir.extent, size)
        val out = mutableListOf<Entry>()
        var pos = 0
        while (pos < size) {
            val len = data[pos].toInt() and 0xFF
            if (len == 0) { pos = (pos / 2048 + 1) * 2048; continue }   // records don't cross sectors
            if (pos + 33 > size) break
            val nameLen = data[pos + 32].toInt() and 0xFF
            if (pos + 33 + nameLen > size) break
            val name = String(data, pos + 33, nameLen, Charsets.US_ASCII).substringBefore(';').uppercase()
            if (name != "\u0000" && name != "\u0001") {   // "." and ".."
                out += Entry(name, le32(data, pos + 2).toLong(), le32(data, pos + 10), (data[pos + 25].toInt() and 2) != 0)
            }
            pos += len
        }
        return out
    }

    private fun read(sector: Long, size: Int): ByteArray {
        val b = ByteArray(size)
        f.seek(sector * 2048)
        f.readFully(b)
        return b
    }

    override fun close() = f.close()

    private fun le32(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
}
