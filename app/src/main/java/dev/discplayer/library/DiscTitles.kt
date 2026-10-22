package dev.discplayer.library

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import kotlin.math.abs

private const val TAG = "BDP.Titles"

/**
 * One title of a disc as libVLC numbers it ([index] is what MediaPlayer.setTitle takes).
 * [playlist] is the Blu-ray playlist number behind it (-1 if unknown or a DVD).
 */
data class DiscTitle(val index: Int, val durationMs: Long, val isMenu: Boolean, val playlist: Int = -1)

object TitleProbe {
    /**
     * Opens the disc in libVLC without video or audio, exactly as the player will (same MRL,
     * menus off), and reads its title list, so the indices match the player's. About a second.
     */
    suspend fun probe(context: Context, disc: Disc): List<DiscTitle>? {
        if (disc.type == DiscType.MKV) return probeFiles(context, disc)
        return probeDisc(context, disc)
    }

    /** A MakeMKV folder: each file is a title; its length comes from parsing the file. */
    private suspend fun probeFiles(context: Context, disc: Disc): List<DiscTitle> = withContext(Dispatchers.IO) {
        val libVLC = LibVLC(context, arrayListOf("-q"))
        try {
            DiscScanner.mkvFiles(java.io.File(disc.path)).mapIndexed { i, f ->
                val media = Media(libVLC, f.absolutePath)
                try {
                    media.parse(IMedia.Parse.ParseLocal)
                    DiscTitle(i, media.duration.coerceAtLeast(0), false)
                } finally { media.release() }
            }.also { Log.i(TAG, "${disc.title}: " + it.joinToString { t -> "${t.index}:${t.durationMs}ms" }) }
        } finally { libVLC.release() }
    }

    private suspend fun probeDisc(context: Context, disc: Disc): List<DiscTitle>? = withContext(Dispatchers.Main) {
        val libVLC = LibVLC(context, arrayListOf("--no-video", "--no-audio", "--no-spu", "-q"))
        val mp = MediaPlayer(libVLC)
        try {
            val media = Media(libVLC, android.net.Uri.parse(disc.mrl))
            if (disc.isBluRay) media.addOption(":no-bluray-menu")
            mp.media = media
            media.release()
            mp.play()
            val titles = withTimeoutOrNull(15_000) {
                var t = mp.titles
                while (t == null || t.none { it.duration > 0 }) {
                    // libVLC couldn't open it (damaged or unreadable): no need to wait for the timeout.
                    if (mp.playerState == IMedia.State.Error || mp.playerState == IMedia.State.Ended) return@withTimeoutOrNull null
                    delay(150)
                    t = mp.titles
                }
                t
            }
            Log.i(TAG, "${disc.title}: " + (titles?.mapIndexed { i, t -> "$i:${t.duration}ms${if (t.isMenu) ":menu" else ""}" }?.joinToString() ?: "timed out"))
            val result = titles?.mapIndexed { i, t -> DiscTitle(i, t.duration, t.isMenu) }
            if (result != null && disc.isBluRay) withContext(Dispatchers.IO) { withPlaylists(disc, result) } else result
        } finally {
            // Stopping can block while the demuxer winds down; keep that off the UI thread.
            Thread { mp.stop(); mp.release(); libVLC.release() }.start()
        }
    }
}

/**
 * Matches libVLC's Blu-ray titles to playlists by length, so they can be put in the disc's order.
 * Episodes often have the same length to the second, so pairs are taken closest first (libVLC
 * and the playlist agree to the millisecond) and each playlist is used once; among equally
 * close ones the lowest playlist number wins.
 */
private fun withPlaylists(disc: Disc, titles: List<DiscTitle>): List<DiscTitle> = try {
    val playlists = DiscFs.open(java.io.File(disc.path))?.use { Mpls.durations(it) }.orEmpty()
    val pairs = titles.flatMap { t ->
        playlists.mapNotNull { (num, ms) -> abs(ms - t.durationMs).takeIf { it < 1000 }?.let { Triple(it, num, t.index) } }
    }.sortedWith(compareBy({ it.first }, { it.second }))
    val byTitle = mutableMapOf<Int, Int>()
    val used = mutableSetOf<Int>()
    for ((_, num, index) in pairs) if (index !in byTitle && num !in used) { byTitle[index] = num; used += num }
    titles.map { it.copy(playlist = byTitle[it.index] ?: -1) }
        .also { Log.i(TAG, "Playlists: " + it.joinToString { t -> "${t.index}=${t.playlist}" }) }
} catch (t: Throwable) {
    Log.w(TAG, "Can't read playlists of ${disc.path}", t)
    titles
}

object Episodes {
    private const val MIN_EPISODE_MS = 8 * 60_000L
    private const val MAX_EPISODE_MEDIAN_MS = 70 * 60_000L

    /**
     * The titles of a TV disc that are episodes, in disc order; empty for a film.
     *
     * Episodes are the titles of similar length (within 0.6–1.6x the median of all titles over
     * 8 minutes, with that median under 70 minutes). A "play all" title (about the sum of the
     * episodes) and repeats of the same episode (identical length) are left out. A disc that also has a long title
     * that isn't "play all" is a film with extras, not a TV disc. Blu-ray episodes are put in
     * playlist order (libVLC's title order is the file system's); DVD titles are already in disc order.
     */
    fun detect(titles: List<DiscTitle>): List<Int> {
        val long = titles.filter { !it.isMenu && it.durationMs >= MIN_EPISODE_MS }
        if (long.size < 2) return emptyList()
        val median = long.map { it.durationMs }.sorted()[long.size / 2]
        if (median > MAX_EPISODE_MEDIAN_MS) return emptyList()
        val (similar, other) = long.partition { it.durationMs in (median * 0.6).toLong()..(median * 1.6).toLong() }
        val episodes = mutableListOf<DiscTitle>()
        // Exactly the same length (to the millisecond) is the same episode reachable twice.
        for (t in similar) if (episodes.none { it.durationMs == t.durationMs }) episodes += t
        if (episodes.size < 2) return emptyList()
        val total = episodes.sumOf { it.durationMs }
        val isFilm = other.any { it.durationMs > median * 1.6 && abs(it.durationMs - total) > total / 10 }
        if (isFilm) return emptyList()
        val ordered = if (episodes.all { it.playlist >= 0 }) episodes.sortedBy { it.playlist } else episodes
        return ordered.map { it.index }
    }
}
