package com.example.image_zip_downloader

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** UI behavior tests for the stateless [FolderPickerScreen], driven with fake folder data. */
@RunWith(AndroidJUnit4::class)
class FolderPickerScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val folders = listOf(
        FileOperations.FolderEntry("doc:alpha", "Alpha Chapter", 0L),
        FileOperations.FolderEntry("doc:beta", "Beta Chapter", 0L),
        FileOperations.FolderEntry("doc:gamma", "Gamma Volume", 0L)
    )

    private val withParent = FolderPickerState(
        parentFolderName = "manga",
        hasParentFolder = true,
        folders = folders
    )

    private var backCount = 0
    private var chooseParentCount = 0
    private var refreshCount = 0
    private val sortChanges = mutableListOf<Pair<Boolean, Boolean>>()
    private val selected = mutableListOf<FileOperations.FolderEntry>()

    private fun show(state: FolderPickerState) {
        composeRule.setContent {
            FolderPickerScreen(
                state = state,
                onBack = { backCount++ },
                onChooseParent = { chooseParentCount++ },
                onSortChange = { byDate, asc -> sortChanges.add(byDate to asc) },
                onRefresh = { refreshCount++ },
                onSelect = { selected.add(it) }
            )
        }
    }

    @Test
    fun noParentFolder_showsPromptAndChoosesParent() {
        show(FolderPickerState())

        composeRule.onNodeWithText("Not selected").assertIsDisplayed()
        composeRule.onNodeWithTag(FolderPickerTags.SEARCH).assertDoesNotExist()
        composeRule.onNodeWithText("Choose Parent Folder").performClick()

        assertEquals(1, chooseParentCount)
    }

    @Test
    fun withParentFolder_listsAllSubfolders() {
        show(withParent)

        composeRule.onNodeWithText("manga").assertIsDisplayed()
        composeRule.onNodeWithText("Change").assertIsDisplayed()
        folders.forEach { composeRule.onNodeWithText(it.name).assertIsDisplayed() }
        composeRule.onNodeWithText("3 / 3 folders").assertIsDisplayed()
    }

    @Test
    fun changeButton_choosesNewParent() {
        show(withParent)

        composeRule.onNodeWithText("Change").performClick()

        assertEquals(1, chooseParentCount)
    }

    @Test
    fun tappingFolder_selectsThatFolder() {
        show(withParent)

        composeRule.onNodeWithTag(FolderPickerTags.folderRow("doc:beta")).performClick()

        assertEquals(listOf(folders[1]), selected)
    }

    @Test
    fun search_filtersFoldersCaseInsensitively() {
        show(withParent)

        composeRule.onNodeWithTag(FolderPickerTags.SEARCH).performTextInput("chapter")

        composeRule.onNodeWithText("Alpha Chapter").assertIsDisplayed()
        composeRule.onNodeWithText("Beta Chapter").assertIsDisplayed()
        composeRule.onNodeWithText("Gamma Volume").assertDoesNotExist()
        composeRule.onNodeWithText("2 / 3 folders").assertIsDisplayed()
    }

    @Test
    fun translatedFolder_isMarked() {
        show(withParent.copy(translatedNames = setOf("Gamma Volume")))

        // Exactly one row (Gamma, which has no date) carries the mark
        composeRule.onNodeWithText("Translated").assertIsDisplayed()
    }

    @Test
    fun sortChips_reportSortChanges() {
        show(withParent)

        composeRule.onNodeWithText("Date").performClick()
        composeRule.onNodeWithText("Asc ↑").performClick()

        assertEquals(listOf(true to true, false to false), sortChanges)
    }

    @Test
    fun refreshButton_reloads() {
        show(withParent)

        composeRule.onNodeWithText("Refresh").performClick()

        assertEquals(1, refreshCount)
    }

    @Test
    fun loading_showsProgressInsteadOfList() {
        show(withParent.copy(folders = emptyList(), isLoading = true))

        composeRule.onNodeWithTag(FolderPickerTags.LOADING).assertIsDisplayed()
    }

    @Test
    fun error_isShown() {
        show(withParent.copy(folders = emptyList(), error = "Failed to read folder: gone"))

        composeRule.onNodeWithText("Failed to read folder: gone").assertIsDisplayed()
    }

    @Test
    fun backButton_closesPicker() {
        show(withParent)

        composeRule.onNodeWithText("< Back").performClick()

        assertEquals(1, backCount)
    }

    @Test
    fun systemBack_closesPicker() {
        show(withParent)

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertEquals(1, backCount)
    }
}
