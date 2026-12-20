package com.example.image_zip_downloader

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Wires [ViewerBrowserScreen] to [MainViewModel]. The browser starts at the translation
 * output directory; "Change" picks another folder for this session.
 */
@Composable
fun ViewerBrowserRoute(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val rootPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            context.contentResolver.takePersistableUriPermission(
                it,
                // Write access lets the browser delete folders.
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            val name = DocumentsContract.getTreeDocumentId(it).substringAfterLast(":")
            viewModel.setViewerRoot(it, name.ifEmpty { "Storage" })
        }
    }
    val pickerStart = viewModel.viewerRoot?.first ?: Uri.Builder()
        .scheme("content")
        .authority("com.android.externalstorage.documents")
        .appendPath("tree")
        .appendPath("primary:Pictures")
        .build()

    ViewerBrowserScreen(
        state = ViewerBrowserState(
            rootName = viewModel.viewerRoot?.second.orEmpty(),
            hasRoot = viewModel.viewerRoot != null,
            isCustomRoot = viewModel.viewerRootOverride != null,
            path = viewModel.browseStack.map { it.second },
            folders = viewModel.browseFolders,
            imageCount = viewModel.browseImages.size,
            isLoading = viewModel.isLoadingBrowse,
            error = viewModel.browseError
        ),
        onUp = { viewModel.browseUp() },
        onChooseRoot = { rootPicker.launch(pickerStart) },
        onResetRoot = viewModel::resetViewerRoot,
        onRefresh = viewModel::refreshBrowse,
        onOpenFolder = viewModel::openBrowseFolder,
        onViewImages = viewModel::viewBrowseImages,
        onDeleteFolder = viewModel::deleteBrowseFolder,
        loadThumbnail = viewModel::folderThumbnail,
        modifier = modifier
    )
}

/** Everything [ViewerBrowserScreen] renders; sort and search stay local UI state. */
data class ViewerBrowserState(
    val rootName: String = "",
    val hasRoot: Boolean = false,
    val isCustomRoot: Boolean = false,
    /** Names of the folders entered below the root, outermost first. */
    val path: List<String> = emptyList(),
    val folders: List<FileOperations.FolderEntry> = emptyList(),
    val imageCount: Int = 0,
    val isLoading: Boolean = false,
    val error: String? = null
)

/**
 * "Viewer" tab: browses result folders, newest first by default. Tapping a folder of
 * images opens it in [ImageViewerScreen]; a folder with subfolders is entered instead.
 */
@Composable
fun ViewerBrowserScreen(
    state: ViewerBrowserState,
    onUp: () -> Unit,
    onChooseRoot: () -> Unit,
    onResetRoot: () -> Unit,
    onRefresh: () -> Unit,
    onOpenFolder: (FileOperations.FolderEntry) -> Unit,
    onViewImages: () -> Unit,
    onDeleteFolder: (FileOperations.FolderEntry) -> Unit,
    modifier: Modifier = Modifier,
    /** First image of a folder for its row thumbnail; called only for visible rows. */
    loadThumbnail: suspend (FileOperations.FolderEntry) -> Uri? = { null }
) {
    BackHandler(enabled = state.path.isNotEmpty()) { onUp() }

    var query by rememberSaveable { mutableStateOf("") }
    var sortByDate by rememberSaveable { mutableStateOf(true) }
    var pendingDelete by remember { mutableStateOf<FileOperations.FolderEntry?>(null) }

    pendingDelete?.let { folder ->
        ConfirmDeleteDialog(
            title = "Delete folder?",
            message = "\"${folder.name}\" and everything in it will be deleted from the device, " +
                "along with its job history entry. This can't be undone.",
            onConfirm = {
                pendingDelete = null
                onDeleteFolder(folder)
            },
            onDismiss = { pendingDelete = null }
        )
    }
    val visibleFolders = remember(state.folders, sortByDate, query) {
        val filtered = if (query.isBlank()) {
            state.folders
        } else {
            state.folders.filter { it.name.contains(query.trim(), ignoreCase = true) }
        }
        if (sortByDate) {
            filtered.sortedWith(
                compareByDescending<FileOperations.FolderEntry> { it.lastModified }
                    .thenComparing({ it.name }, NaturalOrderComparator)
            )
        } else {
            filtered.sortedWith(compareBy(NaturalOrderComparator) { it.name })
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text("Viewer", style = MaterialTheme.typography.headlineSmall)
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (state.isCustomRoot) "Folder" else "Output Directory",
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    state.rootName.ifEmpty { "Not selected" },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (state.isCustomRoot) {
                TextButton(onClick = onResetRoot) { Text("Output") }
            }
            OutlinedButton(onClick = onChooseRoot) { Text("Change") }
        }

        if (!state.hasRoot) {
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                "Set the output directory on the translation tab, " +
                    "or choose a folder to browse.",
                style = MaterialTheme.typography.bodyMedium
            )
            return@Column
        }

        if (state.path.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onUp) { Text("< Up") }
                Text(
                    (listOf(state.rootName) + state.path).joinToString(" / "),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (state.imageCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onViewImages,
                modifier = Modifier.fillMaxWidth()
            ) { Text("View ${state.imageCount} images") }
        }

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(ViewerBrowserTags.SEARCH)
        )

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = sortByDate,
                onClick = { sortByDate = true },
                label = { Text("Newest") }
            )
            FilterChip(
                selected = !sortByDate,
                onClick = { sortByDate = false },
                label = { Text("Name") }
            )
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh) { Text("Refresh") }
        }

        state.error?.let { error ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }

        Spacer(modifier = Modifier.height(4.dp))
        HorizontalDivider()

        when {
            state.isLoading && state.folders.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .testTag(ViewerBrowserTags.LOADING),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }

            state.folders.isEmpty() && state.imageCount == 0 && state.error == null -> Text(
                "No folders",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 12.dp)
            )

            else -> {
                val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(visibleFolders, key = { it.documentId }) { folder ->
                        SwipeToRevealDelete(
                            onDelete = { pendingDelete = folder },
                            deleteTag = ViewerBrowserTags.deleteFolder(folder.documentId)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.background)
                                    .clickable(enabled = !state.isLoading) { onOpenFolder(folder) }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                                    .testTag(ViewerBrowserTags.folderRow(folder.documentId)),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FolderThumbnail(folder, loadThumbnail)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        folder.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (folder.lastModified > 0) {
                                        Text(
                                            dateFormat.format(Date(folder.lastModified)),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

private val THUMBNAIL_WIDTH = 48.dp
private val THUMBNAIL_HEIGHT = 64.dp

/**
 * Folder row thumbnail: the folder's first image, looked up only once the row is
 * composed (LazyColumn composes visible rows only) and decoded downsampled to the
 * thumbnail's pixel size, so large pages never load at full resolution.
 */
@Composable
private fun FolderThumbnail(
    folder: FileOperations.FolderEntry,
    loadThumbnail: suspend (FileOperations.FolderEntry) -> Uri?
) {
    val uri by produceState<Uri?>(initialValue = null, folder.documentId) {
        value = loadThumbnail(folder)
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val widthPx = with(density) { THUMBNAIL_WIDTH.roundToPx() }
    val heightPx = with(density) { THUMBNAIL_HEIGHT.roundToPx() }
    Box(
        modifier = Modifier
            .size(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag(ViewerBrowserTags.folderThumbnail(folder.documentId))
    ) {
        uri?.let { imageUri ->
            val request = remember(imageUri, widthPx, heightPx) {
                ImageRequest.Builder(context)
                    .data(imageUri)
                    .size(widthPx, heightPx)
                    .scale(Scale.FILL)
                    .precision(Precision.INEXACT)
                    .allowRgb565(true)
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(ViewerBrowserTags.folderThumbnailImage(folder.documentId))
            )
        }
    }
}

/** Test tags for [ViewerBrowserScreen] UI tests. */
object ViewerBrowserTags {
    const val SEARCH = "viewer_browser_search"
    const val LOADING = "viewer_browser_loading"
    fun folderRow(documentId: String) = "viewer_folder_row_$documentId"
    fun deleteFolder(documentId: String) = "viewer_folder_delete_$documentId"
    fun folderThumbnail(documentId: String) = "viewer_folder_thumb_$documentId"
    fun folderThumbnailImage(documentId: String) = "viewer_folder_thumb_image_$documentId"
}
