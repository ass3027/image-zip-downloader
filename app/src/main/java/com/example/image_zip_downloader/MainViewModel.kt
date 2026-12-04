package com.example.image_zip_downloader

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.image_zip_downloader.model.Job
import com.example.image_zip_downloader.model.JobStatusResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val jobRepository = JobRepository(application)
    private val userPrefs = UserPreferences(application)
    private val apiService = TranslatorApiService(
        fingerprint = userPrefs.getOrCreateFingerprint(),
        clientUuid = userPrefs.getOrCreateClientUuid()
    )
    private val notificationHelper = NotificationHelper(application)

    var email by mutableStateOf("")
    var password by mutableStateOf("")
    var isLoggedIn by mutableStateOf(false)

    var selectedFolderUri by mutableStateOf<Uri?>(null)
    var selectedFolderName by mutableStateOf("")
    var outputDirUri by mutableStateOf<Uri?>(null)
    var outputDirName by mutableStateOf("")

    var isProcessing by mutableStateOf(false)
    var currentStatus by mutableStateOf("")
    var jobs by mutableStateOf(listOf<Job>())
    var errorMessage by mutableStateOf<String?>(null)
    var fileCountLimit by mutableStateOf("")

    // In-app subfolder picker
    var showFolderPicker by mutableStateOf(false)
    var parentFolderUri by mutableStateOf<Uri?>(null)
    var parentFolderName by mutableStateOf("")
    var folderSortByDate by mutableStateOf(userPrefs.getFolderSortByDate())
    var folderSortAscending by mutableStateOf(userPrefs.getFolderSortAscending())
    var subfolders by mutableStateOf(listOf<FileOperations.FolderEntry>())
    var isLoadingFolders by mutableStateOf(false)
    var folderError by mutableStateOf<String?>(null)

    // In-app image viewer
    var showViewer by mutableStateOf(false)
    var viewerTitle by mutableStateOf("")
    var viewerImages by mutableStateOf(listOf<Uri>())
    var isLoadingViewer by mutableStateOf(false)
    var viewerError by mutableStateOf<String?>(null)

    /** Job finished in this session, offered as "View Result" on the main screen. */
    var lastCompletedJob by mutableStateOf<Job?>(null)

    init {
        jobs = jobRepository.getJobs()

        // Restore saved directories
        userPrefs.getSourceFolderUri()?.let { uriStr ->
            selectedFolderUri = Uri.parse(uriStr)
            selectedFolderName = userPrefs.getSourceFolderName()
        }
        userPrefs.getOutputDirUri()?.let { uriStr ->
            outputDirUri = Uri.parse(uriStr)
            outputDirName = userPrefs.getOutputDirName()
        }
        userPrefs.getParentFolderUri()?.let { uriStr ->
            parentFolderUri = Uri.parse(uriStr)
            parentFolderName = userPrefs.getParentFolderName()
        }

        // Restore saved credentials and auto-login
        val savedEmail = userPrefs.getEmail()
        val savedPassword = userPrefs.getPassword()
        if (savedEmail.isNotBlank() && savedPassword.isNotBlank()) {
            email = savedEmail
            password = savedPassword
            login()
        }
    }

    fun setSourceFolder(uri: Uri, name: String) {
        selectedFolderUri = uri
        selectedFolderName = name
        userPrefs.saveSourceFolder(uri.toString(), name)
    }

    fun setParentFolder(uri: Uri, name: String) {
        parentFolderUri = uri
        parentFolderName = name
        userPrefs.saveParentFolder(uri.toString(), name)
        subfolders = emptyList()
        loadSubfolders()
    }

    fun openFolderPicker() {
        showFolderPicker = true
        loadSubfolders()
    }

    fun closeFolderPicker() {
        showFolderPicker = false
    }

    fun loadSubfolders() {
        val treeUri = parentFolderUri ?: return
        viewModelScope.launch {
            isLoadingFolders = true
            folderError = null
            try {
                subfolders = withContext(Dispatchers.IO) {
                    FileOperations.listSubfolders(getApplication(), treeUri)
                }
            } catch (e: Exception) {
                // Usually the persisted permission was revoked or the folder was removed
                folderError = "Failed to read folder: ${e.message}"
                subfolders = emptyList()
            } finally {
                isLoadingFolders = false
            }
        }
    }

    fun setFolderSort(sortByDate: Boolean, ascending: Boolean) {
        folderSortByDate = sortByDate
        folderSortAscending = ascending
        userPrefs.saveFolderSort(sortByDate, ascending)
    }

    fun selectSubfolder(entry: FileOperations.FolderEntry) {
        val treeUri = parentFolderUri ?: return
        setSourceFolder(FileOperations.childFolderUri(treeUri, entry.documentId), entry.name)
        showFolderPicker = false
    }

    fun openViewer(job: Job) {
        showViewer = true
        viewerTitle = job.folderName
        viewerImages = emptyList()
        viewerError = null
        viewModelScope.launch {
            isLoadingViewer = true
            try {
                viewerImages = withContext(Dispatchers.IO) {
                    FileOperations.listImages(getApplication(), Uri.parse(job.outputPath))
                }
            } catch (e: Exception) {
                // Usually the output folder was moved/deleted or its permission revoked
                viewerError = "Failed to open result: ${e.message}"
            } finally {
                isLoadingViewer = false
            }
        }
    }

    fun closeViewer() {
        showViewer = false
        viewerImages = emptyList()
    }

    fun setOutputDir(uri: Uri, name: String) {
        outputDirUri = uri
        outputDirName = name
        userPrefs.saveOutputDir(uri.toString(), name)
    }

    fun login() {
        viewModelScope.launch {
            isProcessing = true
            errorMessage = null
            currentStatus = "Logging in..."
            try {
                val currentEmail = email
                val currentPassword = password
                withContext(Dispatchers.IO) {
                    apiService.login(currentEmail, currentPassword)
                }
                isLoggedIn = true
                currentStatus = ""
                userPrefs.saveCredentials(currentEmail, currentPassword)
            } catch (e: Exception) {
                errorMessage = "Login failed: ${e.message}"
                currentStatus = ""
            } finally {
                isProcessing = false
            }
        }
    }

    fun startTranslation() {
        val folderUri = selectedFolderUri ?: return
        val outUri = outputDirUri ?: return

        viewModelScope.launch {
            isProcessing = true
            errorMessage = null
            lastCompletedJob = null
            try {
                // Step 1: Zip
                currentStatus = "Zipping images..."
                val zipFile = withContext(Dispatchers.IO) {
                    val limit = fileCountLimit.toIntOrNull()
                    FileOperations.zipFolder(getApplication(), folderUri, limit)
                }

                // Step 2: Pick the default translation model for this account's tier
                currentStatus = "Preparing..."
                val translationModel = withContext(Dispatchers.IO) { resolveTranslationModel() }

                // Step 3: Upload (init -> chunks -> complete)
                currentStatus = "Uploading..."
                val uploadResponse = withContext(Dispatchers.IO) {
                    apiService.upload(zipFile, TARGET_LANG, translationModel) { sent, total ->
                        val percent = if (total > 0) sent * 100 / total else 0
                        currentStatus = "Uploading ($percent%)..."
                    }
                }
                val jobId = uploadResponse.jobId

                // Step 4: Poll until the job reaches a terminal status
                var statusResponse = uploadResponse
                while (!statusResponse.isFinished) {
                    currentStatus = "Translating (${statusResponse.translatedImageCount}/${statusResponse.totalImageCount})..."
                    notificationHelper.showProgress(statusResponse.translatedImageCount, statusResponse.totalImageCount, selectedFolderName)
                    delay(POLL_INTERVAL_MS)
                    statusResponse = withContext(Dispatchers.IO) { apiService.getStatus(jobId) }
                }
                if (statusResponse.status == JobStatusResponse.STATUS_ERROR) {
                    throw IllegalStateException("Server reported an error for job $jobId")
                }
                val isPartial = statusResponse.status == JobStatusResponse.STATUS_PARTIAL

                // Step 5: Download right away (results expire about 1 hour after completion)
                currentStatus = "Downloading result..."
                val downloadedZip = withContext(Dispatchers.IO) {
                    val file = File(getApplication<Application>().cacheDir, "result_$jobId.zip")
                    apiService.download(jobId, file)
                    file
                }

                // Step 6: Extract
                currentStatus = "Extracting..."
                val outputPath = withContext(Dispatchers.IO) {
                    FileOperations.extractZipToUri(getApplication(), downloadedZip, outUri, selectedFolderName)
                }

                // Step 7: Cleanup
                withContext(Dispatchers.IO) {
                    FileOperations.deleteFile(downloadedZip)
                    FileOperations.deleteFile(zipFile)
                }

                // Save job
                val job = Job(
                    jobId = jobId,
                    folderName = selectedFolderName,
                    status = if (isPartial) "partial" else "completed",
                    outputPath = outputPath,
                    createdAt = System.currentTimeMillis()
                )
                jobRepository.saveJob(job)
                jobs = jobRepository.getJobs()
                lastCompletedJob = job

                currentStatus = if (isPartial) {
                    "Done (partial: ${statusResponse.translatedImageCount}/${statusResponse.totalImageCount})"
                } else {
                    "Done!"
                }
                notificationHelper.showCompletion(selectedFolderName)
            } catch (e: Exception) {
                errorMessage = "Translation failed: ${e.message}"
                currentStatus = ""
                notificationHelper.cancel()
            } finally {
                isProcessing = false
            }
        }
    }

    private fun resolveTranslationModel(): String = runCatching {
        val tier = runCatching { apiService.getCurrentUser().subscriptionTier }.getOrDefault("free")
        apiService.getUploadModels().defaultFor(tier)
    }.getOrNull()?.ifBlank { null } ?: FALLBACK_MODEL

    companion object {
        private const val TARGET_LANG = "ko"
        private const val FALLBACK_MODEL = "gpt6-luna"
        private const val POLL_INTERVAL_MS = 3000L
    }
}
