package dev.discplayer.library

import java.io.File
import java.io.RandomAccessFile

/** Just enough ISO9660 to look inside DVD images: list directories and read small files. */
class Iso9660 private constructor(private val f: RandomAccessFile, private val root: Rec) : DiscFs {
    private class Rec(val name: String, val extent: Long, val size: Int, val isDir: Boolean)

    companion object {
        fun open(file: File): Iso9660? {
            val f = RandomAccessFile(file, "r")
            try {
                if (f.length() < 17 * 2048) { f.close(); return null }
                val pvd = ByteArray(2048)
                f.seek(16L * 2048); f.readFully(pvd)
                if (pvd[0].toInt() != 1 || String(pvd, 1, 5, Charsets.US_ASCII) != "CD001") { f.close(); return null }
                return Iso9660(f, Rec("", le32(pvd, 156 + 2).toLong(), le32(pvd, 156 + 10), true))
            } catch (t: Throwable) { f.close(); throw t }
        }
    }

    private fun resolve(path: String): Rec? {
        var r = root
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            if (!r.isDir) return null
            r = entries(r).firstOrNull { it.name.equals(part, ignoreCase = true) } ?: return null
        }
        return r
    }

    override fun list(path: String): List<DiscFs.Entry>? =
        resolve(path)?.takeIf { it.isDir }?.let { d -> entries(d).map { DiscFs.Entry(it.name, it.isDir, it.size.toLong()) } }

    override fun read(path: String, maxBytes: Int): ByteArray? =
        resolve(path)?.takeIf { !it.isDir }?.let { read(it.extent, minOf(it.size, maxBytes)) }

    private fun entries(dir: Rec): List<Rec> {
        val size = dir.size.coerceAtMost(64 * 2048)
        val data = read(dir.extent, size)
        val out = mutableListOf<Rec>()
        var pos = 0
        while (pos < size) {
            val len = data[pos].toInt() and 0xFF
            if (len == 0) { pos = (pos / 2048 + 1) * 2048; continue }   // records don't cross sectors
            if (pos + 33 > size) break
            val nameLen = data[pos + 32].toInt() and 0xFF
            if (pos + 33 + nameLen > size) break
            val name = String(data, pos + 33, nameLen, Charsets.US_ASCII).substringBefore(';')
            if (name != "\u0000" && name != "\u0001") {   // "." and ".."
                out += Rec(name, le32(data, pos + 2).toLong(), le32(data, pos + 10), (data[pos + 25].toInt() and 2) != 0)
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
}
