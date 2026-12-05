package com.example.image_zip_downloader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun newerVersionIsDetected() {
        assertTrue(UpdateChecker.isNewer("v1.3.0", "1.2.0"))
        assertTrue(UpdateChecker.isNewer("v2.0.0", "1.9.9"))
        assertTrue(UpdateChecker.isNewer("v1.2.1", "1.2"))
    }

    @Test
    fun comparesNumericallyNotAlphabetically() {
        assertTrue(UpdateChecker.isNewer("v1.10.0", "1.9.0"))
        assertFalse(UpdateChecker.isNewer("v1.9.0", "1.10.0"))
    }

    @Test
    fun sameOrOlderVersionIsNotNewer() {
        assertFalse(UpdateChecker.isNewer("v1.2.0", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("v1.2", "1.2.0"))
        assertFalse(UpdateChecker.isNewer("v1.1.0", "1.2.0"))
    }

    @Test
    fun ignoresPrefixAndSuffix() {
        assertFalse(UpdateChecker.isNewer("1.2.0-beta", "v1.2.0"))
        assertTrue(UpdateChecker.isNewer("V1.3.0+build5", "1.2.0"))
    }
}
