package com.example.image_zip_downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadProgressTest {

    @Test
    fun usesContentLengthWhenKnown() {
        val p = DownloadProgress.of(received = 50, total = 200, estimatedTotal = 1000)!!
        assertEquals(DownloadProgress(25, isEstimate = false), p)
        assertEquals("Downloading (25%)", p.label)
        assertEquals(100, DownloadProgress.of(200, 200, 1000)!!.percent)
    }

    @Test
    fun estimatesFromUploadSizeWithoutContentLength() {
        val p = DownloadProgress.of(received = 300, total = -1, estimatedTotal = 1000)!!
        assertEquals(DownloadProgress(30, isEstimate = true), p)
        assertEquals("Downloading (~30%)", p.label)
    }

    @Test
    fun estimateStopsAt99WhenResultIsLargerThanUpload() {
        assertEquals(99, DownloadProgress.of(1500, -1, 1000)!!.percent)
    }

    @Test
    fun nothingToMeasureAgainst() {
        assertNull(DownloadProgress.of(10, -1, 0))
    }
}
