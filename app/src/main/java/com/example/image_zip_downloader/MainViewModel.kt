package com.example.image_zip_downloader

import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.image_zip_downloader.model.Job
import com.example.image_zip_downloader.model.JobStatusResponse
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Workflow orchestration. All I/O goes through injected dependencies so UI tests can
 * run the real ViewModel and screens against fakes; the app uses [Factory].
 */
class MainViewModel(
    private val apiService: TranslatorApi,
    private val fileStore: FileStore,
    private val notificationHelper: TranslationNotifier,
    private val userPrefs: UserPreferences,
    private val jobRepository: JobRepository,
    private val cacheDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pollIntervalMs: Long = POLL_INTERVAL_MS
) : ViewModel() {

    var email by mutableStateOf("")
    var password by mutableStateOf("")
    var isLoggedIn by mutableStateOf(false)
    /** Login screen, shown only when a translation is started without a session. */
    var showLogin by mutableStateOf(false)
    private var translateAfterLogin = false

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

    // Bottom navigation
    var selectedTab by mutableStateOf(MainTab.TRANSLATE)

    // Viewer tab: folder browser rooted at the output directory (or a folder chosen
    // for this session). [browseStack] holds the folders entered below the root.
    var viewerRootOverride by mutableStateOf<Pair<Uri, String>?>(null)
    var browseStack by mutableStateOf(listOf<Pair<Uri, String>>())
    var browseFolders by mutableStateOf(listOf<FileOperations.FolderEntry>())
    var browseImages by mutableStateOf(listOf<Uri>())
    var isLoadingBrowse by mutableStateOf(false)
    var browseError by mutableStateOf<String?>(null)
    private var browseJob: kotlinx.coroutines.Job? = null

    // Folder thumbnails: first-image lookups are cached per document ID (Uri.EMPTY
    // marks a folder without images) and run a few at a time on the IO dispatcher.
    private val thumbnailCache = java.util.concurrent.ConcurrentHashMap<String, Uri>()
    private val thumbnailLimiter = Semaphore(4)

    /** Root of the viewer tab: the chosen folder, otherwise the translation output directory. */
    val viewerRoot: Pair<Uri, String>?
        get() = viewerRootOverride ?: outputDirUri?.let { it to outputDirName }

    /** Folder the viewer tab currently shows. */
    val browseCurrent: Pair<Uri, String>?
        get() = browseStack.lastOrNull() ?: viewerRoot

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
            login(silent = true)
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
                subfolders = withContext(ioDispatcher) {
                    fileStore.listSubfolders(treeUri)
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
        setSourceFolder(fileStore.childFolderUri(treeUri, entry.documentId), entry.name)
        showFolderPicker = false
    }

    fun selectTab(tab: MainTab) {
        selectedTab = tab
        if (tab == MainTab.VIEWER) loadBrowse()
    }

    fun setViewerRoot(uri: Uri, name: String) {
        viewerRootOverride = uri to name
        browseStack = emptyList()
        loadBrowse()
    }

    /** Goes back to browsing the translation output directory. */
    fun resetViewerRoot() {
        viewerRootOverride = null
        browseStack = emptyList()
        loadBrowse()
    }

    /** Lists the subfolders and images of [browseCurrent]. */
    /** Reloads the browse folder and forgets cached thumbnails. */
    fun refreshBrowse() {
        thumbnailCache.clear()
        loadBrowse()
    }

    fun loadBrowse() {
        val (folderUri, _) = browseCurrent ?: run {
            browseFolders = emptyList()
            browseImages = emptyList()
            return
        }
        browseJob?.cancel()
        browseJob = viewModelScope.launch {
            isLoadingBrowse = true
            browseError = null
            try {
                val (folders, images) = withContext(ioDispatcher) {
                    fileStore.listSubfolders(folderUri) to fileStore.listImages(folderUri)
                }
                browseFolders = folders
                browseImages = images
            } catch (e: Exception) {
                browseError = "Failed to read folder: ${e.message}"
                browseFolders = emptyList()
                browseImages = emptyList()
            } finally {
                isLoadingBrowse = false
            }
        }
    }

    /**
     * Opens a subfolder of the current browse folder. A folder of images with no
     * subfolders (a translation result) goes straight to the viewer; otherwise the
     * browser steps into it.
     */
    fun openBrowseFolder(entry: FileOperations.FolderEntry) {
        val (rootUri, _) = viewerRoot ?: return
        val uri = fileStore.childFolderUri(rootUri, entry.documentId)
        viewModelScope.launch {
            isLoadingBrowse = true
            browseError = null
            try {
                val (folders, images) = withContext(ioDispatcher) {
                    fileStore.listSubfolders(uri) to fileStore.listImages(uri)
                }
                if (folders.isEmpty() && images.isNotEmpty()) {
                    showImages(entry.name, images)
                } else {
                    browseJob?.cancel()
                    browseStack = browseStack + (uri to entry.name)
                    browseFolders = folders
                    browseImages = images
                }
            } catch (e: Exception) {
                browseError = "Failed to read folder: ${e.message}"
            } finally {
                isLoadingBrowse = false
            }
        }
    }

    /**
     * URI of the first image of a browse-list folder, for its thumbnail, or null when it
     * has none. Called lazily from the visible list rows; results are cached.
     */
    suspend fun folderThumbnail(entry: FileOperations.FolderEntry): Uri? {
        thumbnailCache[entry.documentId]?.let { return it.takeIf { it != Uri.EMPTY } }
        val (rootUri, _) = viewerRoot ?: return null
        val uri = thumbnailLimiter.withPermit {
            withContext(ioDispatcher) {
                runCatching {
                    fileStore.firstImage(fileStore.childFolderUri(rootUri, entry.documentId))
                }.getOrNull()
            }
        }
        thumbnailCache[entry.documentId] = uri ?: Uri.EMPTY
        return uri
    }

    /** Leaves the current browse folder; returns false when already at the root. */
    fun browseUp(): Boolean {
        if (browseStack.isEmpty()) return false
        browseStack = browseStack.dropLast(1)
        loadBrowse()
        return true
    }

    /** Opens the images of the current browse folder in the viewer. */
    fun viewBrowseImages() {
        val (_, name) = browseCurrent ?: return
        showImages(name, browseImages)
    }

    private fun showImages(title: String, images: List<Uri>) {
        viewerTitle = title
        viewerImages = images
        viewerError = null
        isLoadingViewer = false
        showViewer = true
    }

    fun openViewer(job: Job) = openViewer(Uri.parse(job.outputPath), job.folderName)

    fun openViewer(folderUri: Uri, title: String) {
        showViewer = true
        viewerTitle = title
        viewerImages = emptyList()
        viewerError = null
        viewModelScope.launch {
            isLoadingViewer = true
            try {
                viewerImages = withContext(ioDispatcher) {
                    fileStore.listImages(folderUri)
                }
            } catch (e: Exception) {
                // Usually the output folder was moved/deleted or its permission revoked
                viewerError = "Failed to open result: ${e.message}"
            } finally {
                isLoadingViewer = false
            }
        }
    }

    /** Deletes a job's result folder and its history entry. */
    fun deleteJob(job: Job) {
        viewModelScope.launch {
            errorMessage = null
            try {
                withContext(ioDispatcher) { fileStore.deleteFolder(Uri.parse(job.outputPath)) }
                jobRepository.deleteJob(job.jobId)
                jobs = jobRepository.getJobs()
                if (lastCompletedJob?.jobId == job.jobId) lastCompletedJob = null
            } catch (e: Exception) {
                errorMessage = "Failed to delete: ${e.message}"
            }
        }
    }

    /**
     * Deletes a folder listed in the viewer tab with everything in it, along with the
     * history entries whose result is that folder.
     */
    fun deleteBrowseFolder(entry: FileOperations.FolderEntry) {
        val (rootUri, _) = viewerRoot ?: return
        val uri = fileStore.childFolderUri(rootUri, entry.documentId)
        viewModelScope.launch {
            browseError = null
            try {
                withContext(ioDispatcher) { fileStore.deleteFolder(uri) }
                jobRepository.deleteJobsWithOutput { isSameDocument(it, uri) }
                jobs = jobRepository.getJobs()
                if (lastCompletedJob?.let { isSameDocument(it.outputPath, uri) } == true) {
                    lastCompletedJob = null
                }
                browseFolders = browseFolders.filterNot { it.documentId == entry.documentId }
            } catch (e: Exception) {
                browseError = "Failed to delete: ${e.message}"
            }
        }
    }

    /** Whether [path] points at the same document as [uri], even through a different tree. */
    private fun isSameDocument(path: String, uri: Uri): Boolean {
        if (path == uri.toString()) return true
        val other = Uri.parse(path)
        if (other.authority != uri.authority) return false
        val a = runCatching { DocumentsContract.getDocumentId(other) }.getOrNull()
        val b = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        return a != null && a == b
    }

    fun closeViewer() {
        showViewer = false
        viewerImages = emptyList()
    }

    fun setOutputDir(uri: Uri, name: String) {
        outputDirUri = uri
        outputDirName = name
        userPrefs.saveOutputDir(uri.toString(), name)
        if (viewerRootOverride == null) browseStack = emptyList()
    }

    /**
     * Logs in with [email] and [password]. A [silent] login (saved credentials on launch)
     * reports no error: the login screen comes up later when a translation needs it.
     */
    fun login(silent: Boolean = false) {
        viewModelScope.launch {
            isProcessing = true
            errorMessage = null
            currentStatus = "Logging in..."
            var success = false
            try {
                val currentEmail = email
                val currentPassword = password
                withContext(ioDispatcher) {
                    apiService.login(currentEmail, currentPassword)
                }
                isLoggedIn = true
                success = true
                userPrefs.saveCredentials(currentEmail, currentPassword)
            } catch (e: Exception) {
                if (!silent) errorMessage = "Login failed: ${e.message}"
            } finally {
                currentStatus = ""
                isProcessing = false
            }
            if (success) {
                showLogin = false
                if (translateAfterLogin) {
                    translateAfterLogin = false
                    startTranslation()
                }
            }
        }
    }

    /** "Start Translation": runs it, or asks to log in first and then runs it. */
    fun requestTranslation() {
        if (isLoggedIn) {
            startTranslation()
        } else {
            translateAfterLogin = true
            errorMessage = null
            showLogin = true
        }
    }

    /** Closes the login screen without logging in; the pending translation is dropped. */
    fun dismissLogin() {
        showLogin = false
        translateAfterLogin = false
        errorMessage = null
    }

    fun startTranslation() {
        val folderUri = selectedFolderUri ?: return
        val outUri = outputDirUri ?: return

        viewModelScope.launch {
            isProcessing = true
            errorMessage = null
            lastCompletedJob = null
            try {
                // Run as a foreground service so the network stays available in the background
                notificationHelper.start(selectedFolderName)

                // Step 1: Zip
                currentStatus = "Zipping images..."
                val zipFile = withContext(ioDispatcher) {
                    val limit = fileCountLimit.toIntOrNull()
                    fileStore.zipFolder(folderUri, limit)
                }

                // Step 2: Pick the default translation model for this account's tier
                currentStatus = "Preparing..."
                val translationModel = withContext(ioDispatcher) { resolveTranslationModel() }

                // Step 3: Upload (init -> chunks -> complete)
                currentStatus = "Uploading..."
                val uploadResponse = withContext(ioDispatcher) {
                    apiService.upload(zipFile, TARGET_LANG, translationModel) { sent, total ->
                        val percent = if (total > 0) sent * 100 / total else 0
                        currentStatus = "Uploading ($percent%)..."
                    }
                }
                val jobId = uploadResponse.jobId

                // Step 4: Poll until the job reaches a terminal status
                var statusResponse = uploadResponse
                while (!statusResponse.isFinished) {
                    currentStatus = "${statusResponse.progressLabel}..."
                    notificationHelper.showProgress(selectedFolderName, statusResponse.progressLabel, statusResponse.progressCount)
                    delay(pollIntervalMs)
                    statusResponse = withContext(ioDispatcher) { apiService.getStatus(jobId) }
                }
                if (statusResponse.status == JobStatusResponse.STATUS_ERROR) {
                    throw IllegalStateException("Server reported an error for job $jobId")
                }
                val isPartial = statusResponse.status == JobStatusResponse.STATUS_PARTIAL

                // Step 5: Download right away (results expire about 1 hour after completion)
                currentStatus = "Downloading result..."
                val downloadedZip = withContext(ioDispatcher) {
                    val file = File(cacheDir, "result_$jobId.zip")
                    val estimatedTotal = zipFile.length()
                    var lastShown: DownloadProgress? = null
                    apiService.download(jobId, file) { received, total ->
                        val progress = DownloadProgress.of(received, total, estimatedTotal)
                        if (progress != null && progress != lastShown) {
                            lastShown = progress
                            currentStatus = "${progress.label}..."
                            notificationHelper.showProgress(
                                selectedFolderName, progress.label, progress.percent to 100
                            )
                        }
                    }
                    file
                }

                // Step 6: Extract
                currentStatus = "Extracting..."
                val outputPath = withContext(ioDispatcher) {
                    fileStore.extractZipToUri(downloadedZip, outUri, selectedFolderName)
                }

                // Step 7: Cleanup
                withContext(ioDispatcher) {
                    fileStore.deleteFile(downloadedZip)
                    fileStore.deleteFile(zipFile)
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
        /** Builds the ViewModel with the real network, SAF storage and notifications. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY])
                val prefs = UserPreferences(app)
                MainViewModel(
                    apiService = TranslatorApiService(
                        fingerprint = prefs.getOrCreateFingerprint(),
                        clientUuid = prefs.getOrCreateClientUuid()
                    ),
                    fileStore = SafFileStore(app),
                    notificationHelper = NotificationHelper(app),
                    userPrefs = prefs,
                    jobRepository = JobRepository(app),
                    cacheDir = app.cacheDir
                )
            }
        }

        private const val TARGET_LANG = "ko"
        private const val FALLBACK_MODEL = "gpt6-luna"
        private const val POLL_INTERVAL_MS = 3000L
    }
}

/** Bottom navigation destinations of the logged-in app. */
enum class MainTab { TRANSLATE, VIEWER }
