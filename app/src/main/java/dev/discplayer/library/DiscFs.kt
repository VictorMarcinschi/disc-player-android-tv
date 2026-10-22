package dev.discplayer.library

import java.io.Closeable
import java.io.File

/**
 * Read-only view of a disc's file system, so a backup folder and a disc image are
 * identified the same way. Paths use '/', are relative to the disc root ("" = root)
 * and are matched case-insensitively, as on a real disc.
 */
interface DiscFs : Closeable {
    data class Entry(val name: String, val isDir: Boolean, val size: Long)

    /** Entries of the directory at [path], or null if it doesn't exist. */
    fun list(path: String): List<Entry>?

    /** Up to [maxBytes] from the start of the file at [path], or null if it doesn't exist. */
    fun read(path: String, maxBytes: Int): ByteArray?

    fun exists(path: String): Boolean {
        val parent = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        return list(parent)?.any { it.name.equals(name, ignoreCase = true) } == true
    }

    companion object {
        /**
         * A folder, or a disc image. Blu-ray images are UDF (2.50 with a metadata partition);
         * DVD images carry both UDF and ISO9660, so UDF is tried first and ISO9660 is the fallback.
         */
        fun open(file: File): DiscFs? = when {
            file.isDirectory -> FolderFs(file)
            file.isFile -> Udf.open(file) ?: Iso9660.open(file)
            else -> null
        }
    }
}

/** A disc backed up as a folder (MakeMKV "Backup" mode). */
class FolderFs(private val root: File) : DiscFs {
    private fun resolve(path: String): File? {
        var f = root
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            val exact = File(f, part)
            f = if (exact.exists()) exact else f.listFiles()?.firstOrNull { it.name.equals(part, ignoreCase = true) } ?: return null
        }
        return f
    }

    override fun list(path: String): List<DiscFs.Entry>? =
        resolve(path)?.takeIf { it.isDirectory }?.listFiles()?.map { DiscFs.Entry(it.name, it.isDirectory, it.length()) }

    override fun read(path: String, maxBytes: Int): ByteArray? {
        val f = resolve(path)?.takeIf { it.isFile } ?: return null
        return f.inputStream().use { s ->
            val b = ByteArray(minOf(maxBytes.toLong(), f.length()).toInt())
            var n = 0
            while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }
            b.copyOf(n)
        }
    }

    /** The real file behind [path], for artwork that can be shown straight from the folder. */
    fun file(path: String): File? = resolve(path)

    override fun close() {}
}

internal fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

internal fun le32(b: ByteArray, o: Int) =
    (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

internal fun le64(b: ByteArray, o: Int) = (le32(b, o).toLong() and 0xFFFFFFFFL) or (le32(b, o + 4).toLong() shl 32)

internal fun be16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

internal fun be32(b: ByteArray, o: Int) =
    ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
