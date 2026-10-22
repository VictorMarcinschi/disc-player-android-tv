package dev.discplayer.library

/** Blu-ray playlists (BDMV/PLAYLIST/xxxxx.mpls): just their lengths. */
object Mpls {
    /**
     * Playlist number -> length in ms. libVLC numbers Blu-ray titles in the order the playlist
     * directory happens to list them (it differs between file systems), so the playlist number
     * is what tells the disc's real episode order.
     */
    fun durations(fs: DiscFs): Map<Int, Long> {
        val out = sortedMapOf<Int, Long>()
        for (e in fs.list("BDMV/PLAYLIST").orEmpty()) {
            val num = e.name.substringBefore('.').toIntOrNull() ?: continue
            if (e.isDir || !e.name.endsWith(".mpls", ignoreCase = true)) continue
            val b = fs.read("BDMV/PLAYLIST/${e.name}", 256 * 1024) ?: continue
            durationMs(b)?.let { out[num] = it }
        }
        return out
    }

    /** Sum of the play items' OUT - IN times (45 kHz clock). */
    private fun durationMs(b: ByteArray): Long? {
        if (b.size < 12 || String(b, 0, 4, Charsets.US_ASCII) != "MPLS") return null
        val pl = be32(b, 8)
        if (pl <= 0 || pl + 10 > b.size) return null
        val items = be16(b, pl + 6)
        var p = pl + 10
        var ticks = 0L
        repeat(items) {
            if (p + 22 > b.size) return null
            val len = be16(b, p)
            val inTime = be32(b, p + 14).toLong() and 0xFFFFFFFFL
            val outTime = be32(b, p + 18).toLong() and 0xFFFFFFFFL
            ticks += outTime - inTime
            p += 2 + len
        }
        return ticks / 45
    }
}
