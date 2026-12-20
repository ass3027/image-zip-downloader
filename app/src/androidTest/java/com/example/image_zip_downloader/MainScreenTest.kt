package com.example.image_zip_downloader

import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.image_zip_downloader.model.Job
import com.example.image_zip_downloader.model.JobStatusResponse
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Drives the real [MainScreen] and [MainViewModel] against fake network/storage, checking
 * how the screens connect: login, picker, translation run, job history and viewer.
 */
@RunWith(AndroidJUnit4::class)
class MainScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val api = FakeTranslatorApi()
    private val fileStore = FakeFileStore(context.cacheDir)
    private val notifier = FakeNotifier()
    private lateinit var prefs: UserPreferences
    private lateinit var jobRepository: JobRepository
    private lateinit var viewModel: MainViewModel

    @Before
    fun setUp() {
        listOf(PREFS, JOBS).forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        prefs = UserPreferences(context, PREFS)
        jobRepository = JobRepository(context, JOBS)
    }

    /** Creates the ViewModel (which reads prefs and may auto-login) and shows the app. */
    private fun launch() {
        viewModel = MainViewModel(
            apiService = api,
            fileStore = fileStore,
            notificationHelper = notifier,
            userPrefs = prefs,
            jobRepository = jobRepository,
            cacheDir = context.cacheDir,
            pollIntervalMs = 10
        )
        composeRule.setContent { MainScreen(viewModel = viewModel) }
    }

    private fun launchLoggedIn() {
        prefs.saveCredentials("saved@example.com", "secret")
        launch()
        composeRule.waitUntil(5_000) { viewModel.isLoggedIn && !viewModel.isProcessing }
        waitForText("Start Translation")
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText(text, substring = substring))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    // ---- login ----

    @Test
    fun noSavedCredentials_startsOnTranslationScreenWithoutLogin() {
        launch()

        waitForText("Start Translation")
        composeRule.onNodeWithText("Login").assertDoesNotExist()
        composeRule.onNodeWithText("뷰어").assertIsDisplayed()
        assertEquals(emptyList<Pair<String, String>>(), api.logins)
    }

    @Test
    fun savedCredentials_logInAutomatically() {
        launchLoggedIn()

        assertEquals(listOf("saved@example.com" to "secret"), api.logins)
        composeRule.onNodeWithText("Login").assertDoesNotExist()
    }

    @Test
    fun startWithoutLogin_asksToLogIn_thenTranslates() {
        prefs.saveSourceFolder("content://fake/tree/parent/document/ch5", "Chapter 5")
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        launch()
        waitForText("Start Translation")

        composeRule.onNodeWithText("Start Translation").performClick()

        composeRule.onNodeWithText("Login").assertIsDisplayed()
        composeRule.onNodeWithText("뷰어").assertDoesNotExist()
        composeRule.onNodeWithText("Email").performTextInput("me@example.com")
        composeRule.onNodeWithText("Password").performTextInput("pw")
        composeRule.onNodeWithText("Login").performClick()

        waitForText("Done!")
        assertEquals(listOf("me@example.com" to "pw"), api.logins)
        assertEquals(listOf("job-1"), jobRepository.getJobs().map { it.jobId })
    }

    @Test
    fun loginCancel_returnsWithoutTranslating() {
        prefs.saveSourceFolder("content://fake/tree/parent/document/ch5", "Chapter 5")
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        launch()
        waitForText("Start Translation")

        composeRule.onNodeWithText("Start Translation").performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithText("Start Translation").assertIsDisplayed()
        composeRule.onNodeWithText("Login").assertDoesNotExist()
        assertEquals(emptyList<Uri>(), fileStore.zippedFolders)
    }

    @Test
    fun savedCredentialsFailing_staySilent_untilTranslationAsksToLogIn() {
        api.loginError = IllegalStateException("bad password")
        prefs.saveCredentials("saved@example.com", "wrong")
        prefs.saveSourceFolder("content://fake/tree/parent/document/ch5", "Chapter 5")
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        launch()

        composeRule.waitUntil(5_000) { api.logins.isNotEmpty() && !viewModel.isProcessing }
        composeRule.onNodeWithText("Login failed: bad password").assertDoesNotExist()

        composeRule.onNodeWithText("Start Translation").performClick()
        composeRule.onNodeWithText("Login").performClick()

        waitForText("Login failed: bad password")
        composeRule.onNodeWithText("Login").assertIsDisplayed()
        assertEquals(emptyList<Uri>(), fileStore.zippedFolders)
    }

    // ---- folder picker ----

    @Test
    fun browse_opensPicker_andSelectingFolderSetsSource() {
        prefs.saveParentFolder("content://fake/tree/parent", "manga")
        fileStore.subfolders = listOf(
            FileOperations.FolderEntry("ch1", "Chapter 1", 0L),
            FileOperations.FolderEntry("ch2", "Chapter 2", 0L)
        )
        launchLoggedIn()

        // First "Browse" is the source folder row, second is the output directory
        composeRule.onAllNodesWithText("Browse").onFirst().performClick()
        waitForText("Chapter 2")
        composeRule.onNodeWithText("Chapter 2").performClick()

        composeRule.onNodeWithText("Start Translation").assertIsDisplayed()
        composeRule.onNodeWithText("Chapter 2").assertIsDisplayed()
        assertEquals("content://fake/tree/parent/document/ch2", viewModel.selectedFolderUri.toString())
    }

    @Test
    fun pickerBack_returnsToMainScreen() {
        launchLoggedIn()

        composeRule.onAllNodesWithText("Browse").onFirst().performClick()
        composeRule.onNodeWithText("Select Source Folder").assertIsDisplayed()
        composeRule.onNodeWithText("< Back").performClick()

        composeRule.onNodeWithText("Start Translation").assertIsDisplayed()
    }

    // ---- job history -> viewer ----

    @Test
    fun tappingJob_opensViewer_andBackReturns() {
        jobRepository.saveJob(
            Job("job-0", "Old Chapter", "completed", "content://fake/output/old", 1L)
        )
        fileStore.imagesByFolder["content://fake/output/old"] = fakeImages("1.png", "2.png")
        launchLoggedIn()

        composeRule.onNodeWithText("Old Chapter").performClick()

        waitForText("1 / 2")
        composeRule.onNodeWithTag(ImageViewerTags.PAGE_INDICATOR).assertTextEquals("1 / 2")
        composeRule.onNodeWithText("Old Chapter").assertIsDisplayed()

        composeRule.onNodeWithText("< Back").performClick()
        composeRule.onNodeWithText("Job History").assertIsDisplayed()
    }

    @Test
    fun jobWithMissingImages_showsEmptyViewer() {
        jobRepository.saveJob(
            Job("job-0", "Empty Chapter", "completed", "content://fake/output/empty", 1L)
        )
        launchLoggedIn()

        composeRule.onNodeWithText("Empty Chapter").performClick()

        waitForText("No images found")
    }

    // ---- deleting ----

    private fun swipeLeft(text: String) =
        composeRule.onNodeWithText(text).performTouchInput { swipeLeft() }

    @Test
    fun jobHistory_swipeDeleteAndConfirm_removesJobAndResult() {
        jobRepository.saveJob(Job("job-1", "Keep", "completed", "content://fake/output/keep", 1L))
        jobRepository.saveJob(Job("job-2", "Remove", "completed", "content://fake/output/remove", 2L))
        launchLoggedIn()

        swipeLeft("Remove")
        composeRule.onNodeWithTag(JobHistoryTags.delete("job-2")).performClick()
        composeRule.onNodeWithText("Delete job?").assertIsDisplayed()
        composeRule.onNodeWithTag(ConfirmDeleteTags.CONFIRM).performClick()

        composeRule.waitUntil(5_000) { jobRepository.getJobs().size == 1 }
        composeRule.onNodeWithText("Remove").assertDoesNotExist()
        composeRule.onNodeWithText("Keep").assertIsDisplayed()
        assertEquals(listOf("content://fake/output/remove"), fileStore.deletedFolders)
    }

    @Test
    fun jobHistory_deleteCancelled_keepsEverything() {
        jobRepository.saveJob(Job("job-1", "Keep", "completed", "content://fake/output/keep", 1L))
        launchLoggedIn()

        swipeLeft("Keep")
        composeRule.onNodeWithTag(JobHistoryTags.delete("job-1")).performClick()
        composeRule.onNodeWithText("Cancel").performClick()

        composeRule.onNodeWithText("Delete job?").assertDoesNotExist()
        composeRule.onNodeWithText("Keep").assertIsDisplayed()
        assertEquals(1, jobRepository.getJobs().size)
        assertEquals(emptyList<String>(), fileStore.deletedFolders)
    }

    @Test
    fun jobHistory_shortSwipe_doesNotRevealDelete() {
        jobRepository.saveJob(Job("job-1", "Keep", "completed", "content://fake/output/keep", 1L))
        launchLoggedIn()

        composeRule.onNodeWithText("Keep").performTouchInput {
            swipe(center, center - Offset(20f, 0f))
        }

        composeRule.onNodeWithTag(JobHistoryTags.delete("job-1")).assertDoesNotExist()
    }

    @Test
    fun viewerTab_swipeDelete_removesFolderAndItsJob() {
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        jobRepository.saveJob(
            Job("job-1", "Old Result", "completed", "content://fake/tree/output/document/old", 1L)
        )
        fileStore.subfolders = listOf(
            FileOperations.FolderEntry("old", "Old Result", 1L),
            FileOperations.FolderEntry("new", "New Result", 2L)
        )
        launchLoggedIn()
        composeRule.onNodeWithText("뷰어").performClick()
        waitForText("Old Result")

        swipeLeft("Old Result")
        composeRule.onNodeWithTag(ViewerBrowserTags.deleteFolder("old")).performClick()
        composeRule.onNodeWithText("Delete folder?").assertIsDisplayed()
        composeRule.onNodeWithTag(ConfirmDeleteTags.CONFIRM).performClick()

        composeRule.waitUntil(5_000) { fileStore.deletedFolders.isNotEmpty() }
        assertEquals(listOf("content://fake/tree/output/document/old"), fileStore.deletedFolders)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Old Result").assertDoesNotExist()
        composeRule.onNodeWithText("New Result").assertIsDisplayed()
        assertEquals(emptyList<Job>(), jobRepository.getJobs())
    }

    @Test
    fun viewerTab_deleteFailure_showsErrorAndKeepsFolder() {
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        fileStore.subfolders = listOf(FileOperations.FolderEntry("old", "Old Result", 1L))
        fileStore.deleteFolderError = SecurityException("no write permission")
        launchLoggedIn()
        composeRule.onNodeWithText("뷰어").performClick()
        waitForText("Old Result")

        swipeLeft("Old Result")
        composeRule.onNodeWithTag(ViewerBrowserTags.deleteFolder("old")).performClick()
        composeRule.onNodeWithTag(ConfirmDeleteTags.CONFIRM).performClick()

        waitForText("Failed to delete: no write permission")
        composeRule.onNodeWithText("Old Result").assertIsDisplayed()
    }

    // ---- translation run ----

    private fun launchReadyToTranslate() {
        prefs.saveSourceFolder("content://fake/tree/parent/document/ch5", "Chapter 5")
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        launchLoggedIn()
    }

    @Test
    fun translationSuccess_savesJob_andViewResultOpensViewer() {
        fileStore.imagesByFolder[fileStore.extractedOutputPath] = fakeImages("1.png", "2.png", "3.png")
        launchReadyToTranslate()

        composeRule.onNodeWithText("Start Translation").performClick()

        waitForText("Done!")
        assertEquals(listOf("content://fake/tree/parent/document/ch5"), fileStore.zippedFolders.map { it.toString() })
        assertEquals(listOf("job-1"), api.downloads)
        assertEquals(listOf("Chapter 5"), notifier.completions)
        assertEquals(listOf("job-1"), jobRepository.getJobs().map { it.jobId })

        composeRule.onNodeWithText("View Result").performClick()

        waitForText("1 / 3")
        composeRule.onNodeWithTag(ImageViewerTags.PAGE_INDICATOR).assertTextEquals("1 / 3")
    }

    @Test
    fun partialResult_reportsPartialCount() {
        api.uploadResult = api.uploadResult.copy(
            translatedImageCount = 2,
            status = JobStatusResponse.STATUS_PARTIAL
        )
        launchReadyToTranslate()

        composeRule.onNodeWithText("Start Translation").performClick()

        waitForText("Done (partial: 2/3)")
        composeRule.onNodeWithText("View Result").assertIsDisplayed()
        assertEquals("partial", jobRepository.getJobs().single().status)
    }

    @Test
    fun serverError_showsErrorWithoutViewResult() {
        api.uploadResult = api.uploadResult.copy(status = JobStatusResponse.STATUS_ERROR)
        launchReadyToTranslate()

        composeRule.onNodeWithText("Start Translation").performClick()

        waitForText("Translation failed", substring = true)
        composeRule.onNodeWithText("View Result").assertDoesNotExist()
        assertEquals(emptyList<Job>(), jobRepository.getJobs())
    }

    // ---- viewer tab ----

    @Test
    fun viewerTab_listsOutputFolders_andOpensResult() {
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        fileStore.subfolders = listOf(
            FileOperations.FolderEntry("old", "Old Result", 1L),
            FileOperations.FolderEntry("new", "New Result", 2L)
        )
        fileStore.imagesByFolder["content://fake/tree/output/document/new"] = fakeImages("1.png", "2.png")
        launchLoggedIn()

        composeRule.onNodeWithText("뷰어").performClick()

        waitForText("New Result")
        composeRule.onNodeWithText("Pictures").assertIsDisplayed()
        composeRule.onNodeWithText("New Result").performClick()

        waitForText("1 / 2")
        composeRule.onNodeWithText("뷰어").assertDoesNotExist()

        composeRule.onNodeWithText("< Back").performClick()
        composeRule.onNodeWithText("Old Result").assertIsDisplayed()
        composeRule.onNodeWithText("뷰어").assertIsDisplayed()
    }

    @Test
    fun viewerTab_entersNestedFolder_andGoesUp() {
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        fileStore.subfolders = listOf(FileOperations.FolderEntry("series", "Series", 1L))
        fileStore.subfoldersByFolder["content://fake/tree/output/document/series"] =
            listOf(FileOperations.FolderEntry("ch1", "Chapter 1", 1L))
        fileStore.imagesByFolder["content://fake/tree/output/document/ch1"] = fakeImages("1.png")
        launchLoggedIn()

        composeRule.onNodeWithText("뷰어").performClick()
        waitForText("Series")
        composeRule.onNodeWithText("Series").performClick()

        waitForText("Chapter 1")
        composeRule.onNodeWithText("Chapter 1").performClick()
        waitForText("1 / 1")

        composeRule.onNodeWithText("< Back").performClick()
        composeRule.onNodeWithText("Chapter 1").assertIsDisplayed()

        composeRule.onNodeWithText("< Up").performClick()
        waitForText("Series")
        composeRule.onNodeWithText("< Up").assertDoesNotExist()
    }

    @Test
    fun viewerTab_showsFirstImageThumbnail_onlyForFoldersWithImages() {
        prefs.saveOutputDir("content://fake/tree/output", "Pictures")
        fileStore.subfolders = listOf(
            FileOperations.FolderEntry("result", "Result", 2L),
            FileOperations.FolderEntry("series", "Series", 1L),
            FileOperations.FolderEntry("empty", "Empty", 0L)
        )
        fileStore.imagesByFolder["content://fake/tree/output/document/result"] =
            fakeImages("1.png", "2.png")
        // No images of its own: the thumbnail comes from its first subfolder.
        fileStore.subfoldersByFolder["content://fake/tree/output/document/series"] =
            listOf(FileOperations.FolderEntry("ch1", "Chapter 1", 1L))
        fileStore.imagesByFolder["content://fake/tree/output/document/series/document/ch1"] =
            fakeImages("1.png")
        launchLoggedIn()

        composeRule.onNodeWithText("뷰어").performClick()
        waitForText("Result")

        listOf("result", "series").forEach { id ->
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithTag(ViewerBrowserTags.folderThumbnailImage(id), useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }
        composeRule.onNodeWithTag(ViewerBrowserTags.folderThumbnail("empty"), useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag(ViewerBrowserTags.folderThumbnailImage("empty"), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun viewerTab_withoutOutputDir_asksForFolder() {
        launchLoggedIn()

        composeRule.onNodeWithText("뷰어").performClick()

        waitForText("Set the output directory", substring = true)
        composeRule.onNodeWithText("번역").performClick()
        composeRule.onNodeWithText("Start Translation").assertIsDisplayed()
    }

    companion object {
        private const val PREFS = "test_user_prefs"
        private const val JOBS = "test_jobs"
    }
}
