package com.example.image_zip_downloader

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** UI behavior tests for the stateless [ImageViewerScreen], with pages rendered as text. */
@RunWith(AndroidJUnit4::class)
class ImageViewerScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val images = listOf("1.png", "2.png", "3.png").map { Uri.parse("content://test/$it") }
    private var backCount = 0

    private fun show(state: ImageViewerState) {
        composeRule.setContent {
            ImageViewerScreen(
                state = state,
                onBack = { backCount++ },
                imageContent = { uri -> Text("page ${uri.lastPathSegment}") }
            )
        }
    }

    private fun showPages() = show(ImageViewerState(title = "Chapter 1", images = images))

    private fun tapLeftHalf() = composeRule.onNodeWithTag(ImageViewerTags.PAGER)
        .performTouchInput { click(Offset(width * 0.25f, centerY)) }

    private fun tapRightHalf() = composeRule.onNodeWithTag(ImageViewerTags.PAGER)
        .performTouchInput { click(Offset(width * 0.75f, centerY)) }

    private fun assertPage(number: Int) {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ImageViewerTags.PAGE_INDICATOR).assertTextEquals("$number / 3")
        composeRule.onNodeWithText("page $number.png").assertIsDisplayed()
    }

    @Test
    fun opensOnFirstPage() {
        showPages()

        assertPage(1)
        composeRule.onNodeWithText("Chapter 1").assertIsDisplayed()
    }

    @Test
    fun tapLeftHalf_goesToNextPage() {
        showPages()

        tapLeftHalf()
        assertPage(2)
        tapLeftHalf()
        assertPage(3)
    }

    @Test
    fun tapRightHalf_goesToPreviousPage() {
        showPages()
        tapLeftHalf()
        tapLeftHalf()
        assertPage(3)

        tapRightHalf()
        assertPage(2)
    }

    @Test
    fun tapsStopAtFirstAndLastPage() {
        showPages()

        tapRightHalf()
        assertPage(1)

        repeat(3) { tapLeftHalf() }
        assertPage(3)
    }

    @Test
    fun swipeRight_goesToNextPage_andSwipeLeft_goesBack() {
        showPages()

        composeRule.onNodeWithTag(ImageViewerTags.PAGER).performTouchInput { swipeRight() }
        assertPage(2)

        composeRule.onNodeWithTag(ImageViewerTags.PAGER).performTouchInput { swipeLeft() }
        assertPage(1)
    }

    @Test
    fun slider_followsPageTurns() {
        showPages()
        composeRule.onNodeWithTag(ImageViewerTags.PAGE_SLIDER)
            .assertRangeInfoEquals(ProgressBarRangeInfo(0f, 0f..2f, steps = 1))

        tapLeftHalf()
        assertPage(2)
        composeRule.onNodeWithTag(ImageViewerTags.PAGE_SLIDER)
            .assertRangeInfoEquals(ProgressBarRangeInfo(1f, 0f..2f, steps = 1))
    }

    @Test
    fun slider_setProgress_jumpsToPage() {
        showPages()

        composeRule.onNodeWithTag(ImageViewerTags.PAGE_SLIDER)
            .performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        assertPage(3)
    }

    @Test
    fun slider_dragToLeftEnd_goesToLastPage_andRightEnd_goesToFirst() {
        showPages()

        // Right-to-left: the last page sits at the left end of the slider.
        composeRule.onNodeWithTag(ImageViewerTags.PAGE_SLIDER)
            .performTouchInput { swipe(Offset(width - 1f, centerY), Offset(1f, centerY)) }
        assertPage(3)

        composeRule.onNodeWithTag(ImageViewerTags.PAGE_SLIDER)
            .performTouchInput { swipe(Offset(1f, centerY), Offset(width - 1f, centerY)) }
        assertPage(1)
    }

    @Test
    fun singlePage_hidesSlider() {
        show(ImageViewerState(title = "Chapter 1", images = images.take(1)))

        composeRule.onNodeWithTag(ImageViewerTags.PAGE_SLIDER).assertDoesNotExist()
    }

    @Test
    fun loading_showsProgress() {
        show(ImageViewerState(title = "Chapter 1", isLoading = true))

        composeRule.onNodeWithTag(ImageViewerTags.LOADING).assertIsDisplayed()
    }

    @Test
    fun noImages_showsEmptyMessage() {
        show(ImageViewerState(title = "Chapter 1"))

        composeRule.onNodeWithText("No images found").assertIsDisplayed()
    }

    @Test
    fun error_isShown() {
        show(ImageViewerState(title = "Chapter 1", error = "Failed to open result: gone"))

        composeRule.onNodeWithText("Failed to open result: gone").assertIsDisplayed()
    }

    @Test
    fun backButton_closesViewer() {
        showPages()

        composeRule.onNodeWithText("< Back").performClick()

        assertEquals(1, backCount)
    }

    @Test
    fun systemBack_closesViewer() {
        showPages()

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertEquals(1, backCount)
    }
}
