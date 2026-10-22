package dev.discplayer.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** Title lists as libVLC reported them for real discs. */
class EpisodesTest {
    private fun titles(vararg secs: Int, menu: Int = -1) =
        secs.mapIndexed { i, s -> DiscTitle(i, s * 1000L, i == menu) }

    @Test
    fun bluRayEpisodesFollowPlaylistOrder() {
        // The Big Bang Theory S1 D1: libVLC lists playlists 51, 7, 57, 56, 59, 55, 54, 58, 53, 52.
        val playlists = listOf(51, 7, 57, 56, 59, 55, 54, 58, 53, 52)
        val t = titles(1377, 340, 1274, 1264, 1173, 1214, 1243, 1215, 1325, 1268)
            .mapIndexed { i, d -> d.copy(playlist = playlists[i]) }
        assertEquals(listOf(0, 9, 8, 6, 5, 3, 2, 7, 4), Episodes.detect(t))
    }

    @Test
    fun dvdEpisodesKeepDiscOrder() {
        // Sex and the City S1 Disc 1: menu, two empty titles, six episodes.
        val t = titles(0, 0, 0, 1573, 1479, 1396, 1384, 1468, 1387, menu = 0)
        assertEquals(listOf(3, 4, 5, 6, 7, 8), Episodes.detect(t))
    }

    @Test
    fun filmIsNotATvDisc() {
        // Tangled: three versions of the film plus trailers.
        assertEquals(emptyList<Int>(), Episodes.detect(titles(0, 5772, 5811, 5811, 229, 233, 120, 74, menu = 0)))
    }

    @Test
    fun shortFilmWithExtrasIsNotATvDisc() {
        // A 65-minute film with two 20-minute featurettes.
        assertEquals(emptyList<Int>(), Episodes.detect(titles(3900, 1200, 1260, 300)))
    }

    @Test
    fun playAllTitleIsLeftOut() {
        // Four episodes plus a "play all" title that is their sum.
        assertEquals(listOf(1, 2, 3, 4), Episodes.detect(titles(5281, 1320, 1310, 1330, 1321)))
    }
}
