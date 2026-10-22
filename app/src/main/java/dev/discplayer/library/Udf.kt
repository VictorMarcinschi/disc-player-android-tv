package dev.discplayer.library

import java.io.File
import java.io.RandomAccessFile

/**
 * Just enough UDF (ECMA-167 / OSTA UDF 1.02–2.60) to look inside disc images: list
 * directories and read small files. Blu-ray images are UDF 2.50, where directories live
 * in a "metadata partition" mapped through the metadata file; DVD images are UDF 1.02.
 * Offsets below are the ECMA-167 field offsets.
 */
class Udf private constructor(private val f: RandomAccessFile) : DiscFs {
    private class PartMap(val partNum: Int, val isMetadata: Boolean, val metadataFileLbn: Long)
    private class Icb(val lbn: Long, val partRef: Int)
    private class Node(val name: String, val isDir: Boolean, val icb: Icb)

    private val partitionStart = mutableMapOf<Int, Long>()      // partition number -> first sector
    private val maps = mutableListOf<PartMap>()                  // indexed by partition reference number
    private var metadataExtents: List<LongArray> = emptyList()   // [lbn in physical partition, length in blocks]
    private var root: Icb? = null

    companion object {
        private const val BLOCK = 2048
        private const val MAX_DIR_BYTES = 4 shl 20

        fun open(file: File): Udf? {
            val f = RandomAccessFile(file, "r")
            return try {
                Udf(f).takeIf { it.mount() } ?: run { f.close(); null }
            } catch (t: Throwable) { f.close(); null }
        }
    }

    private fun mount(): Boolean {
        if (f.length() < 257L * BLOCK) return false
        val avdp = sector(256)
        if (le16(avdp, 0) != 2) return false
        val vdsLength = le32(avdp, 16)
        val vdsStart = le32(avdp, 20).toLong() and 0xFFFFFFFFL
        var fsd: Icb? = null
        for (i in 0 until (vdsLength / BLOCK).coerceAtMost(64)) {
            val d = sector(vdsStart + i)
            when (le16(d, 0)) {
                5 -> partitionStart[le16(d, 22)] = le32(d, 188).toLong() and 0xFFFFFFFFL   // Partition Descriptor
                6 -> {                                                                     // Logical Volume Descriptor
                    if (le32(d, 212) != BLOCK) return false
                    fsd = Icb(le32(d, 252).toLong() and 0xFFFFFFFFL, le16(d, 256))
                    var p = 440
                    repeat(le32(d, 268)) {
                        val type = d[p].toInt() and 0xFF
                        val len = d[p + 1].toInt() and 0xFF
                        if (len == 0 || p + len > BLOCK) return false
                        maps += when (type) {
                            1 -> PartMap(le16(d, p + 4), false, 0)
                            2 -> {
                                val id = String(d, p + 5, 23, Charsets.US_ASCII).trimEnd('\u0000')
                                if (!id.startsWith("*UDF Metadata Partition")) return false   // virtual/sparable: not on pressed discs
                                PartMap(le16(d, p + 38), true, le32(d, p + 40).toLong() and 0xFFFFFFFFL)
                            }
                            else -> return false
                        }
                        p += len
                    }
                }
                8 -> break                                                                 // Terminating Descriptor
            }
        }
        val fsdAt = fsd ?: return false
        maps.firstOrNull { it.isMetadata }?.let { m ->
            // The metadata file's allocation descriptors are short_ads in the physical partition.
            val fe = sector((partitionStart[m.partNum] ?: return false) + m.metadataFileLbn)
            metadataExtents = extents(fe, -1).map { longArrayOf(it[0], it[1] / BLOCK) }
            if (metadataExtents.isEmpty()) return false
        }
        val set = block(fsdAt) ?: return false
        if (le16(set, 0) != 256) return false   // File Set Descriptor
        root = Icb(le32(set, 404).toLong() and 0xFFFFFFFFL, le16(set, 408))
        return true
    }

    // ---- DiscFs ----

    override fun list(path: String): List<DiscFs.Entry>? {
        val dir = resolve(path)?.takeIf { it.isDir } ?: return null
        return children(dir.icb).map { n -> DiscFs.Entry(n.name, n.isDir, if (n.isDir) 0 else size(n.icb)) }
    }

    override fun read(path: String, maxBytes: Int): ByteArray? {
        val n = resolve(path)?.takeIf { !it.isDir } ?: return null
        return data(n.icb, maxBytes)
    }

    override fun close() = f.close()

    // ---- directories ----

    private fun resolve(path: String): Node? {
        var n = Node("", true, root ?: return null)
        for (part in path.split('/').filter { it.isNotEmpty() }) {
            if (!n.isDir) return null
            n = children(n.icb).firstOrNull { it.name.equals(part, ignoreCase = true) } ?: return null
        }
        return n
    }

    /** File Identifier Descriptors of a directory. */
    private fun children(dir: Icb): List<Node> {
        val d = data(dir, MAX_DIR_BYTES) ?: return emptyList()
        val out = mutableListOf<Node>()
        var p = 0
        while (p + 38 <= d.size && le16(d, p) == 257) {
            val flags = d[p + 18].toInt()
            val nameLen = d[p + 19].toInt() and 0xFF
            val iuLen = le16(d, p + 36)
            val icb = Icb(le32(d, p + 24).toLong() and 0xFFFFFFFFL, le16(d, p + 28))
            val nameAt = p + 38 + iuLen
            if (nameAt + nameLen > d.size) break
            if (flags and 0x0C == 0 && nameLen > 0) {   // not deleted, not the parent entry
                out += Node(dstring(d, nameAt, nameLen), flags and 0x02 != 0, icb)
            }
            p += (38 + iuLen + nameLen + 3) and 3.inv()
        }
        return out
    }

    private fun dstring(b: ByteArray, o: Int, len: Int): String = when (b[o].toInt() and 0xFF) {
        16 -> String(b, o + 1, len - 1, Charsets.UTF_16BE)
        else -> String(b, o + 1, len - 1, Charsets.ISO_8859_1)
    }

    // ---- file entries ----

    private fun size(icb: Icb): Long = block(icb)?.let { fe -> if (isFileEntry(fe)) le64(fe, 56) else 0 } ?: 0

    private fun isFileEntry(fe: ByteArray) = le16(fe, 0).let { it == 261 || it == 266 }

    /** Up to [max] bytes of a file's data. */
    private fun data(icb: Icb, max: Int): ByteArray? {
        val fe = block(icb)?.takeIf { isFileEntry(it) } ?: return null
        val length = minOf(le64(fe, 56), max.toLong()).toInt()
        val (eaLen, adLen, base) = adArea(fe)
        if (le16(fe, 34) and 7 == 3) {   // data embedded in the file entry
            val start = base + eaLen
            return fe.copyOfRange(start, minOf(start + minOf(adLen, length), fe.size))
        }
        val out = ByteArray(length)
        var n = 0
        for ((lbn, bytes, partRef) in extents(fe, icb.partRef)) {
            if (n >= length) break
            val take = minOf(bytes, (length - n).toLong()).toInt()
            var done = 0
            while (done < take) {
                val at = Icb(lbn + done / BLOCK, partRef.toInt())
                // Some authoring tools point file data in the physical partition from entries in the metadata one.
                val s = block(at) ?: physicalRef(at.partRef)?.let { block(Icb(at.lbn, it)) } ?: return null
                val chunk = minOf(BLOCK, take - done)
                System.arraycopy(s, 0, out, n + done, chunk)
                done += chunk
            }
            n += take
        }
        return out.copyOf(n)
    }

    /** (length of extended attributes, length of allocation descriptors, offset of the EA area). */
    private fun adArea(fe: ByteArray): Triple<Int, Int, Int> =
        if (le16(fe, 0) == 266) Triple(le32(fe, 208), le32(fe, 212), 216) else Triple(le32(fe, 168), le32(fe, 172), 176)

    /**
     * Recorded extents of a file entry as [lbn, length in bytes, partition reference].
     * Short ADs live in the file entry's own partition ([partRef]; -1 = physical, for the metadata file).
     */
    private fun extents(fe: ByteArray, partRef: Int): List<LongArray> {
        val (eaLen, adLen, base) = adArea(fe)
        val start = base + eaLen
        val end = minOf(start + adLen, fe.size)
        val out = mutableListOf<LongArray>()
        when (le16(fe, 34) and 7) {
            0 -> for (p in start until end - 7 step 8) {          // short_ad
                val raw = le32(fe, p)
                val len = raw.toLong() and 0x3FFFFFFF
                if (len == 0L || raw ushr 30 == 3) break           // end, or continuation (not needed here)
                if (raw ushr 30 == 0) out += longArrayOf(le32(fe, p + 4).toLong() and 0xFFFFFFFFL, len, partRef.toLong())
            }
            1 -> for (p in start until end - 15 step 16) {        // long_ad
                val raw = le32(fe, p)
                val len = raw.toLong() and 0x3FFFFFFF
                if (len == 0L || raw ushr 30 == 3) break
                if (raw ushr 30 == 0) out += longArrayOf(le32(fe, p + 4).toLong() and 0xFFFFFFFFL, len, le16(fe, p + 8).toLong())
            }
        }
        return out
    }

    // ---- blocks ----

    /** The type 1 map behind a metadata partition reference. */
    private fun physicalRef(partRef: Int): Int? {
        val m = maps.getOrNull(partRef)?.takeIf { it.isMetadata } ?: return null
        return maps.indexOfFirst { !it.isMetadata && it.partNum == m.partNum }.takeIf { it >= 0 } ?: -1
    }

    /** Logical block [Icb.lbn] of partition reference [Icb.partRef] (-1 = the physical partition behind the metadata map). */
    private fun block(icb: Icb): ByteArray? {
        val sector = if (icb.partRef < 0) {
            partitionStart[maps.first { it.isMetadata }.partNum]!! + icb.lbn
        } else {
            val m = maps.getOrNull(icb.partRef) ?: return null
            val start = partitionStart[m.partNum] ?: return null
            if (!m.isMetadata) start + icb.lbn
            else {
                var l = icb.lbn
                var s: Long? = null
                for ((extLbn, extBlocks) in metadataExtents.map { it[0] to it[1] }) {
                    if (l < extBlocks) { s = start + extLbn + l; break }
                    l -= extBlocks
                }
                s ?: return null
            }
        }
        if ((sector + 1) * BLOCK > f.length()) return null
        return sector(sector)
    }

    private fun sector(n: Long): ByteArray {
        val b = ByteArray(BLOCK)
        f.seek(n * BLOCK)
        f.readFully(b)
        return b
    }
}
