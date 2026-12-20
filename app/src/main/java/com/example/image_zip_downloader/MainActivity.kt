package com.example.image_zip_downloader

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.image_zip_downloader.model.Job
import com.example.image_zip_downloader.ui.theme.ImagezipdownloaderTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            ImagezipdownloaderTheme {
                MainScreen(modifier = Modifier.fillMaxSize())
                UpdatePrompt()
            }
        }
    }
}

@Composable
fun MainScreen(
    modifier: Modifier = Modifier,
    viewModel: MainViewModel = viewModel(factory = MainViewModel.Factory)
) {
    // The bottom bar is hidden on the full-screen sub-screens (login, image viewer, folder picker)
    val showBottomBar = !viewModel.showLogin && !viewModel.showViewer && !viewModel.showFolderPicker
    Scaffold(
        modifier = modifier,
        bottomBar = {
            if (showBottomBar) {
                MainNavigationBar(
                    selected = viewModel.selectedTab,
                    onSelect = viewModel::selectTab
                )
            }
        }
    ) { innerPadding ->
        val contentModifier = Modifier.padding(innerPadding)
        if (viewModel.showLogin) {
            LoginScreen(viewModel = viewModel, modifier = contentModifier)
        } else if (viewModel.showViewer) {
            ImageViewerRoute(viewModel = viewModel, modifier = contentModifier)
        } else if (viewModel.showFolderPicker) {
            FolderPickerRoute(viewModel = viewModel, modifier = contentModifier)
        } else when (viewModel.selectedTab) {
            MainTab.TRANSLATE -> TranslationScreen(viewModel = viewModel, modifier = contentModifier)
            MainTab.VIEWER -> ViewerBrowserRoute(viewModel = viewModel, modifier = contentModifier)
        }
    }
}

@Composable
fun MainNavigationBar(selected: MainTab, onSelect: (MainTab) -> Unit) {
    NavigationBar {
        NavigationBarItem(
            selected = selected == MainTab.TRANSLATE,
            onClick = { onSelect(MainTab.TRANSLATE) },
            icon = { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null) },
            label = { Text("번역") }
        )
        NavigationBarItem(
            selected = selected == MainTab.VIEWER,
            onClick = { onSelect(MainTab.VIEWER) },
            icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
            label = { Text("뷰어") }
        )
    }
}

@Composable
fun LoginScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    BackHandler { viewModel.dismissLogin() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Image Translator", style = MaterialTheme.typography.headlineMedium)
        Spacer(modifier = Modifier.height(32.dp))

        OutlinedTextField(
            value = viewModel.email,
            onValueChange = { viewModel.email = it },
            label = { Text("Email") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))

        OutlinedTextField(
            value = viewModel.password,
            onValueChange = { viewModel.password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(20.dp))

        Button(
            onClick = { viewModel.login() },
            enabled = !viewModel.isProcessing && viewModel.email.isNotBlank() && viewModel.password.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (viewModel.isProcessing) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .height(20.dp)
                        .width(20.dp),
                    color = MaterialTheme.colorScheme.onPrimary
                )
            } else {
                Text("Login")
            }
        }
        TextButton(
            onClick = { viewModel.dismissLogin() },
            enabled = !viewModel.isProcessing
        ) { Text("Cancel") }

        viewModel.errorMessage?.let { error ->
            Spacer(modifier = Modifier.height(12.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
fun TranslationScreen(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current

    val defaultPicturesUri = Uri.Builder()
        .scheme("content")
        .authority("com.android.externalstorage.documents")
        .appendPath("tree")
        .appendPath("primary:Pictures")
        .build()

    val outputPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            context.contentResolver.takePersistableUriPermission(
                it,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            viewModel.setOutputDir(it, extractDisplayName(it))
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text("Image Translator", style = MaterialTheme.typography.headlineSmall)
        Spacer(modifier = Modifier.height(16.dp))

        // Source folder
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Source Folder", style = MaterialTheme.typography.labelMedium)
                Text(
                    viewModel.selectedFolderName.ifEmpty { "Not selected" },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            OutlinedButton(onClick = { viewModel.openFolderPicker() }) {
                Text("Browse")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Output directory
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Output Directory", style = MaterialTheme.typography.labelMedium)
                Text(
                    viewModel.outputDirName.ifEmpty { "Not selected" },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            OutlinedButton(onClick = {
                outputPicker.launch(defaultPicturesUri)
            }) {
                Text("Browse")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // File count limit
        OutlinedTextField(
            value = viewModel.fileCountLimit,
            onValueChange = { viewModel.fileCountLimit = it },
            label = { Text("File Count Limit (empty = all)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Start button
        Button(
            onClick = { viewModel.requestTranslation() },
            enabled = !viewModel.isProcessing
                    && viewModel.selectedFolderUri != null
                    && viewModel.outputDirUri != null,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Start Translation")
        }

        // Progress
        if (viewModel.isProcessing || viewModel.currentStatus.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (viewModel.isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .height(20.dp)
                            .width(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                }
                Text(viewModel.currentStatus)
            }
        }

        // Open the just-finished result in the viewer
        viewModel.lastCompletedJob?.let { job ->
            if (!viewModel.isProcessing) {
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { viewModel.openViewer(job) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("View Result")
                }
            }
        }

        // Error
        viewModel.errorMessage?.let { error ->
            Spacer(modifier = Modifier.height(12.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }

        Spacer(modifier = Modifier.height(24.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(12.dp))

        Text("Job History", style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))

        var pendingDelete by remember { mutableStateOf<Job?>(null) }
        pendingDelete?.let { job ->
            ConfirmDeleteDialog(
                title = "Delete job?",
                message = "The history entry and the translated result \"${job.folderName}\" " +
                    "will be deleted from the device. This can't be undone.",
                onConfirm = {
                    pendingDelete = null
                    viewModel.deleteJob(job)
                },
                onDismiss = { pendingDelete = null }
            )
        }

        if (viewModel.jobs.isEmpty()) {
            Text("No jobs yet", style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn {
                items(viewModel.jobs, key = { it.jobId }) { job ->
                    SwipeToRevealDelete(
                        onDelete = { pendingDelete = job },
                        deleteTag = JobHistoryTags.delete(job.jobId),
                        modifier = Modifier
                            .padding(vertical = 4.dp)
                            .clip(CardDefaults.shape)
                    ) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.openViewer(job) }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 12.dp)
                                ) {
                                    Text(job.folderName, style = MaterialTheme.typography.bodyLarge)
                                    val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                                        .format(Date(job.createdAt))
                                    Text(
                                        "$dateStr  |  ${job.status}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                TextButton(onClick = { openInFileManager(context, job.outputPath) }) {
                                    Text("Folder")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Test tags for the job history list. */
object JobHistoryTags {
    fun delete(jobId: String) = "job_delete_$jobId"
}

private fun openInFileManager(context: android.content.Context, outputPath: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(outputPath), "vnd.android.document/directory")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        android.widget.Toast.makeText(
            context,
            "No file manager available to open directory",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }
}

private fun extractDisplayName(uri: Uri): String {
    val docId = DocumentsContract.getTreeDocumentId(uri)
    return docId.substringAfterLast(":")
}
