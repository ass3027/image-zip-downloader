package com.example.image_zip_downloader

import com.example.image_zip_downloader.model.JobStatusResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Progress text per server phase, matching what ichigo.moe's upload page shows. */
class JobProgressTest {

    private fun job(status: String, translated: Int = 0, ctx: Int = 0, tokens: Int = 0) =
        JobStatusResponse(
            jobId = "j",
            status = status,
            totalImageCount = 4,
            translatedImageCount = translated,
            contextPageCount = ctx,
            translationTokenCount = tokens
        )

    @Test
    fun buildingContextCountsContextPages() {
        val j = job("building-context", ctx = 2)
        assertEquals("Building context + glossary 2/4", j.progressLabel)
        assertEquals(2 to 4, j.progressCount)
    }

    @Test
    fun translatingShowsWordsWithIndeterminateBar() {
        val j = job("translating", tokens = 1550)
        assertEquals("Translating (1,550 words)", j.progressLabel)
        assertNull(j.progressCount)
    }

    @Test
    fun processingAndOverlayingCountTranslatedImages() {
        assertEquals("Processing 1/4", job("processing", translated = 1).progressLabel)
        val overlaying = job("overlaying", translated = 3)
        assertEquals("Overlaying translations 3/4", overlaying.progressLabel)
        assertEquals(3 to 4, overlaying.progressCount)
    }
}
