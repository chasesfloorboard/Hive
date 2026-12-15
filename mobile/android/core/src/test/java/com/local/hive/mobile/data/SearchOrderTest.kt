package com.local.hive.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchOrderTest {
    @Test
    fun matchesComeFirstThenTheRestInTheListsOwnOrder() {
        val (ordered, restFrom) = matchesFirst(listOf("a1", "b1", "a2", "b2", "a3")) { it.startsWith("a") }
        assertEquals(listOf("a1", "a2", "a3", "b1", "b2"), ordered)
        assertEquals(3, restFrom)
    }

    @Test
    fun noMatchesLeavesEverythingAsTheRest() {
        val (ordered, restFrom) = matchesFirst(listOf("b1", "b2")) { it.startsWith("a") }
        assertEquals(listOf("b1", "b2"), ordered)
        assertEquals(0, restFrom)
    }
}
