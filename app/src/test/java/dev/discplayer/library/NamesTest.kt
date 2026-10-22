package dev.discplayer.library

import org.junit.Assert.assertEquals
import org.junit.Test

class NamesTest {
    @Test
    fun seasonDiscSpellingsMatch() {
        assertEquals("The Big Bang Theory Season 4 Disc 1", DiscScanner.seasonDisc("The Big Bang Theory S4 D1"))
        assertEquals("Sex And The City Season 2 Disc 1", DiscScanner.seasonDisc("Sex And The City S2 Disc 1"))
        assertEquals("The Big Bang Theory Season 1 Disc 1", DiscScanner.seasonDisc("The Big Bang Theory Season 1 Disc 1"))
        assertEquals("Shrek 2", DiscScanner.seasonDisc("Shrek 2"))
        assertEquals("Mulan", DiscScanner.seasonDisc("Mulan"))
    }

    @Test
    fun numbersSortByValue() {
        val titles = listOf("Show Season 10 Disc 1", "Show Season 2 Disc 2", "Show Season 2 Disc 1", "show season 1 disc 1", "Aristocats")
        assertEquals(
            listOf("Aristocats", "show season 1 disc 1", "Show Season 2 Disc 1", "Show Season 2 Disc 2", "Show Season 10 Disc 1"),
            titles.sortedWith { a, b -> DiscScanner.naturalCompare(a, b) })
    }
}
