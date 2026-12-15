package com.local.hive.mobile.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which songs read as Christmas from their own title and genre — high precision, so no stray matches. */
class SongThemesTest {
    private fun xmas(title: String, genre: String = "") = SongThemes.isChristmas(title, genre)

    @Test fun titlesWithTheWordAreChristmasWhateverTheGenre() {
        assertTrue(xmas("Last Christmas", "Pop"))
        assertTrue(xmas("Father Christmas", "Rock"))
        assertTrue(xmas("A Christmas Fucking Miracle", "Hip-Hop"))
        assertTrue(xmas("Christmas Wrapping", "New Wave"))
        assertTrue(xmas("Wonderful Christmastime", "Pop")) // "christmas" as a substring
        assertTrue(xmas("Happy Xmas (War Is Over)", "Rock"))
    }

    @Test fun standardsWithNoMonthInTheirNameAreCaught() {
        assertTrue(xmas("Feliz Navidad"))
        assertTrue(xmas("Jingle Bell Rock"))
        assertTrue(xmas("Rudolph the Red-Nosed Reindeer"))
        assertTrue(xmas("Sleigh Ride"))
        assertTrue(xmas("Fairytale of New York"))
        assertTrue(xmas("The Little Drummer Boy"))
        assertTrue(xmas("Do They Know It's Christmas?"))
    }

    @Test fun holidayGenreTagsCountEvenWithAPlainTitle() {
        assertTrue(xmas("Snowfall", "Holiday"))
        assertTrue(xmas("Winter Song", "Christmas"))
        assertTrue(xmas("Anything", "Pop; Christmas"))
    }

    @Test fun lookalikesThatAreNotChristmasStayOut() {
        assertFalse(xmas("Santa Monica", "Alternative")) // "santa" only as a whole phrase ("santa claus")
        assertFalse(xmas("Carol", "Rock")) // a name, not "carol of the bells"
        assertFalse(xmas("Summertime"))
        assertFalse(xmas("A Winter's Tale", "Pop"))
        assertFalse(xmas("Noelle", "Pop")) // not the whole word "noel"
        assertFalse(xmas("California", "Rock"))
    }
}
