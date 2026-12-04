package com.example.image_zip_downloader

import org.junit.Assert.assertEquals
import org.junit.Test

/** The viewer shows pages in this order, so file names must sort ascending by number. */
class NaturalOrderComparatorTest {

    private fun sorted(vararg names: String) = names.sortedWith(NaturalOrderComparator)

    @Test
    fun numbersSortByValue() {
        assertEquals(
            listOf("1.png", "2.png", "10.png", "100.png"),
            sorted("10.png", "100.png", "2.png", "1.png")
        )
    }

    @Test
    fun zeroPaddedNamesKeepOrder() {
        assertEquals(
            listOf("001.jpg", "002.jpg", "010.jpg"),
            sorted("010.jpg", "001.jpg", "002.jpg")
        )
    }

    @Test
    fun prefixedNamesSortByNumber() {
        assertEquals(
            listOf("page_2.webp", "Page_3.webp", "page_11.webp"),
            sorted("page_11.webp", "Page_3.webp", "page_2.webp")
        )
    }
}
