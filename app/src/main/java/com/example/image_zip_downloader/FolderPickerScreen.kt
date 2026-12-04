package com.example.image_zip_downloader

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-app replacement for the system folder picker: lists the direct subfolders of a
 * saved parent folder. Only names and dates are loaded (no thumbnails), and sorting
 * happens in memory, so a parent with hundreds of folders stays responsive.
 */
@Composable
fun FolderPickerScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    BackHandler { viewModel.closeFolderPicker() }

    val parentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            context.contentResolver.takePersistableUriPermission(
                it,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            val name = DocumentsContract.getTreeDocumentId(it).substringAfterLast(":")
            viewModel.setParentFolder(it, name.ifEmpty { "Storage" })
        }
    }
    val defaultParentUri = viewModel.parentFolderUri ?: Uri.Builder()
        .scheme("content")
        .authority("com.android.externalstorage.documents")
        .appendPath("tree")
        .appendPath("primary:Download")
        .build()

    var query by rememberSaveable { mutableStateOf("") }
    val translatedNames = remember(viewModel.jobs) { viewModel.jobs.map { it.folderName }.toSet() }

    val visibleFolders = remember(
        viewModel.subfolders, viewModel.folderSortByDate, viewModel.folderSortAscending, query
    ) {
        val filtered = if (query.isBlank()) {
            viewModel.subfolders
        } else {
            viewModel.subfolders.filter { it.name.contains(query.trim(), ignoreCase = true) }
        }
        val comparator: Comparator<FileOperations.FolderEntry> = if (viewModel.folderSortByDate) {
            compareBy<FileOperations.FolderEntry> { it.lastModified }
                .thenComparing({ it.name }, NaturalOrderComparator)
        } else {
            compareBy(NaturalOrderComparator) { it.name }
        }
        filtered.sortedWith(if (viewModel.folderSortAscending) comparator else comparator.reversed())
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { viewModel.closeFolderPicker() }) { Text("< Back") }
            Spacer(modifier = Modifier.width(8.dp))
            Text("Select Source Folder", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(modifier = Modifier.height(8.dp))

        // Parent folder
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Parent Folder", style = MaterialTheme.typography.labelMedium)
                Text(
                    viewModel.parentFolderName.ifEmpty { "Not selected" },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(onClick = { parentPicker.launch(defaultParentUri) }) {
                Text(if (viewModel.parentFolderUri == null) "Choose" else "Change")
            }
        }

        if (viewModel.parentFolderUri == null) {
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                "Choose the folder that contains your image folders. " +
                    "Its subfolders will be listed here.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { parentPicker.launch(defaultParentUri) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Choose Parent Folder") }
            return@Column
        }

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = !viewModel.folderSortByDate,
                onClick = { viewModel.setFolderSort(false, viewModel.folderSortAscending) },
                label = { Text("Name") }
            )
            FilterChip(
                selected = viewModel.folderSortByDate,
                onClick = { viewModel.setFolderSort(true, viewModel.folderSortAscending) },
                label = { Text("Date") }
            )
            FilterChip(
                selected = false,
                onClick = {
                    viewModel.setFolderSort(viewModel.folderSortByDate, !viewModel.folderSortAscending)
                },
                label = { Text(if (viewModel.folderSortAscending) "Asc ↑" else "Desc ↓") }
            )
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = { viewModel.loadSubfolders() }) { Text("Refresh") }
        }

        Text(
            "${visibleFolders.size} / ${viewModel.subfolders.size} folders",
            style = MaterialTheme.typography.bodySmall
        )

        viewModel.folderError?.let { error ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }

        Spacer(modifier = Modifier.height(4.dp))
        HorizontalDivider()

        if (viewModel.isLoadingFolders && viewModel.subfolders.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
        } else {
            val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(visibleFolders, key = { it.documentId }) { folder ->
                    val translated = folder.name in translatedNames
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.selectSubfolder(folder) }
                            .padding(vertical = 10.dp, horizontal = 4.dp)
                    ) {
                        Text(
                            folder.name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = if (translated) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        val dateStr = if (folder.lastModified > 0) {
                            dateFormat.format(Date(folder.lastModified))
                        } else {
                            ""
                        }
                        Text(
                            listOf(dateStr, if (translated) "Translated" else "")
                                .filter { it.isNotEmpty() }
                                .joinToString("  |  "),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (translated) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

/** Case-insensitive comparison that orders embedded numbers by value ("2" before "10"). */
private object NaturalOrderComparator : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = i
                val startB = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val numA = a.substring(startA, i).trimStart('0')
                val numB = b.substring(startB, j).trimStart('0')
                if (numA.length != numB.length) return numA.length - numB.length
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
