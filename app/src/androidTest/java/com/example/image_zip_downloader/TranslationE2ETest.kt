package com.example.image_zip_downloader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.image_zip_downloader.model.JobStatusResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class TranslationE2ETest {

    private val arguments = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tempDir = File(context.cacheDir, "e2e_test_${System.currentTimeMillis()}")
    private val imageDir = File(tempDir, "images")
    private val outputDir = File(tempDir, "output")

    @After
    fun cleanup() {
        tempDir.deleteRecursively()
    }

    @Test
    fun fullTranslationWorkflow() {
        // 1. Generate test PNGs
        imageDir.mkdirs()
        createTestPng(File(imageDir, "test_page_01.png"), Color.RED, "Page 1")
        createTestPng(File(imageDir, "test_page_02.png"), Color.BLUE, "Page 2")

        // 2. Zip the images manually (not using SAF-based zipFolder)
        val zipFile = File(tempDir, "test_upload.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            imageDir.listFiles()?.sorted()?.forEach { file ->
                zos.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        assertTrue("Zip file should exist", zipFile.exists())
        assertTrue("Zip file should not be empty", zipFile.length() > 0)

        // 3. Login
        val email = arguments.getString("email")
            ?: throw IllegalArgumentException("Missing instrumentation arg: email")
        val password = arguments.getString("password")
            ?: throw IllegalArgumentException("Missing instrumentation arg: password")
        val prefs = UserPreferences(context)
        val apiService = TranslatorApiService(
            fingerprint = prefs.getOrCreateFingerprint(),
            clientUuid = prefs.getOrCreateClientUuid()
        )
        val loginResponse = apiService.login(email = email, password = password)
        assertTrue("Access token should not be empty", loginResponse.tokens.accessToken.isNotEmpty())

        // 4. Resolve the tier's default model
        val tier = apiService.getCurrentUser().subscriptionTier
        val model = apiService.getUploadModels().defaultFor(tier)
        assertTrue("Default model should be resolved for tier $tier", model.isNotBlank())

        // 5. Chunked upload (init -> chunks -> complete)
        var lastSent = -1L
        val uploadResponse = apiService.upload(zipFile, "ko", model) { sent, _ -> lastSent = sent }
        assertEquals("Whole file should be acknowledged", zipFile.length(), lastSent)
        val jobId = uploadResponse.jobId
        assertTrue("Job ID should not be empty", jobId.isNotEmpty())
        assertEquals("Total image count", 2, uploadResponse.totalImageCount)

        // 6. Poll until a terminal status (timeout: 180 seconds)
        val timeoutMs = 180_000L
        val startTime = System.currentTimeMillis()
        var statusResponse = uploadResponse
        while (!statusResponse.isFinished) {
            if (System.currentTimeMillis() - startTime > timeoutMs) {
                fail("Translation timed out after ${timeoutMs / 1000}s. Last status: ${statusResponse.status}")
            }
            Thread.sleep(3_000L)
            statusResponse = apiService.getStatus(jobId)
        }
        assertEquals("Job should complete", JobStatusResponse.STATUS_COMPLETE, statusResponse.status)
        assertEquals(2, statusResponse.translatedImageCount)

        // 7. Download the result zip
        val downloadedZip = File(tempDir, "result.zip")
        apiService.download(jobId, downloadedZip)
        assertTrue("Downloaded zip should not be empty", downloadedZip.length() > 0)

        // 8. Extract to output directory
        outputDir.mkdirs()
        FileOperations.extractZip(downloadedZip, outputDir)

        // 9. Assert output files exist and are non-empty
        val outputFiles = outputDir.walkTopDown().filter { it.isFile }.toList()
        assertTrue("Extracted output should contain files", outputFiles.isNotEmpty())
        outputFiles.forEach { file ->
            assertTrue("${file.name} should not be empty", file.length() > 0)
        }
    }

    private fun createTestPng(file: File, bgColor: Int, label: String) {
        val bitmap = Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(bgColor)

        val paint = Paint().apply {
            color = Color.WHITE
            textSize = 32f
            isAntiAlias = true
        }
        canvas.drawText(label, 30f, 160f, paint)

        FileOutputStream(file).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        bitmap.recycle()
    }
}
