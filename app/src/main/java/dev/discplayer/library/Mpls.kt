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

    /** One primary audio stream as the playlist describes it, e.g. Dolby TrueHD, surround, "eng". */
    data class Audio(val format: String, val layout: String?, val language: String)

    /**
     * The primary audio streams of playlist [number], in the order players list them, from the
     * stream table (STN) of its longest play item. libVLC only knows a stream's channels once it has
     * decoded it; the playlist says what every stream is up front, down to DTS-HD Master Audio.
     */
    fun audioStreams(fs: DiscFs, number: Int): List<Audio> {
        val b = fs.read("BDMV/PLAYLIST/%05d.mpls".format(number), 256 * 1024) ?: return emptyList()
        if (b.size < 12 || String(b, 0, 4, Charsets.US_ASCII) != "MPLS") return emptyList()
        val pl = be32(b, 8)
        if (pl <= 0 || pl + 10 > b.size || be16(b, pl + 6) == 0) return emptyList()
        // The longest play item: films with seamless branching open with short clips (logos)
        // that carry fewer streams than the film itself.
        var item = pl + 10
        var longest = -1L
        var p = pl + 10
        repeat(be16(b, pl + 6)) {
            if (p + 22 > b.size) return@repeat
            val len = (be32(b, p + 18).toLong() and 0xFFFFFFFFL) - (be32(b, p + 14).toLong() and 0xFFFFFFFFL)
            if (len > longest) { longest = len; item = p }
            p += 2 + be16(b, p)
        }
        var q = item + 34                                           // after still_time
        if (b[item + 12].toInt() and 0x10 != 0) q += 2 + ((b[q].toInt() and 0xFF) - 1) * 10   // multi-angle clips
        if (q + 16 > b.size) return emptyList()
        val videos = b[q + 4].toInt() and 0xFF
        val audios = b[q + 5].toInt() and 0xFF
        var x = q + 16
        fun skipStream() { x += 1 + (b[x].toInt() and 0xFF); x += 1 + (b[x].toInt() and 0xFF) }
        repeat(videos) { if (x >= b.size) return emptyList(); skipStream() }
        val out = mutableListOf<Audio>()
        repeat(audios) {
            if (x + 2 > b.size) return out
            x += 1 + (b[x].toInt() and 0xFF)                        // stream entry (PID)
            val attr = x
            if (attr + 6 > b.size) return out
            val coding = b[attr + 1].toInt() and 0xFF
            val presentation = (b[attr + 2].toInt() shr 4) and 0x0F
            val lang = String(b, attr + 3, 3, Charsets.US_ASCII)
            out += Audio(audioFormat(coding), when (presentation) { 1 -> "Mono"; 3 -> "Stereo"; 6, 12 -> "Surround"; else -> null }, lang)
            x += 1 + (b[attr].toInt() and 0xFF)
        }
        return out
    }

    private fun audioFormat(coding: Int) = when (coding) {
        0x80 -> "PCM"
        0x81 -> "Dolby Digital"
        0x82 -> "DTS"
        0x83 -> "Dolby TrueHD"
        0x84, 0xA1 -> "Dolby Digital Plus"
        0x85 -> "DTS-HD High Resolution"
        0x86 -> "DTS-HD Master Audio"
        0xA2 -> "DTS Express"
        else -> "Audio"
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
