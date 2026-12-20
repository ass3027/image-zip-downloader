package com.example.image_zip_downloader

import android.content.Context
import android.net.Uri
import com.example.image_zip_downloader.model.CurrentUserResponse
import com.example.image_zip_downloader.model.JobStatusResponse
import com.example.image_zip_downloader.model.LoginResponse
import com.example.image_zip_downloader.model.TranslationModelsResponse
import java.io.File

/*
 * Seams between MainViewModel and the outside world (network, storage, notifications),
 * so UI tests can drive the real ViewModel and screens with fakes.
 */

/** Translator backend. Implemented by [TranslatorApiService]. */
interface TranslatorApi {
    fun login(email: String, password: String): LoginResponse
    fun getCurrentUser(): CurrentUserResponse
    fun getUploadModels(): TranslationModelsResponse
    fun upload(
        zipFile: File,
        targetLangCode: String,
        translationModel: String,
        onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> }
    ): JobStatusResponse
    fun getStatus(jobId: String): JobStatusResponse
    /** [onProgress] gets the bytes received so far and the Content-Length, or -1 when unknown. */
    fun download(
        jobId: String,
        dest: File,
        onProgress: (received: Long, total: Long) -> Unit = { _, _ -> }
    )
}

/** Folder and file access through SAF URIs. Implemented by [SafFileStore]. */
interface FileStore {
    fun zipFolder(folderUri: Uri, maxFiles: Int?): File
    fun extractZipToUri(zipFile: File, outputDirUri: Uri, folderName: String): String
    fun listSubfolders(treeUri: Uri): List<FileOperations.FolderEntry>
    fun listImages(folderUri: Uri): List<Uri>
    fun childFolderUri(treeUri: Uri, documentId: String): Uri
    /** First image of a folder (or of its first subfolder), for a thumbnail. */
    fun firstImage(folderUri: Uri): Uri?
    fun deleteFile(file: File)
    /** Deletes a folder and its contents; one that is already gone counts as deleted. */
    fun deleteFolder(folderUri: Uri)
}

/**
 * Progress/completion alerts. Implemented by [NotificationHelper], which also keeps
 * the app in the foreground (network access) from [start] until [showCompletion] or [cancel].
 */
interface TranslationNotifier {
    fun start(folderName: String)
    /** [progress] is current to total, or null for an indeterminate bar. */
    fun showProgress(folderName: String, label: String, progress: Pair<Int, Int>?)
    fun showCompletion(folderName: String)
    fun cancel()
}

class SafFileStore(context: Context) : FileStore {
    private val appContext = context.applicationContext

    override fun zipFolder(folderUri: Uri, maxFiles: Int?): File =
        FileOperations.zipFolder(appContext, folderUri, maxFiles)

    override fun extractZipToUri(zipFile: File, outputDirUri: Uri, folderName: String): String =
        FileOperations.extractZipToUri(appContext, zipFile, outputDirUri, folderName)

    override fun listSubfolders(treeUri: Uri): List<FileOperations.FolderEntry> =
        FileOperations.listSubfolders(appContext, treeUri)

    override fun listImages(folderUri: Uri): List<Uri> =
        FileOperations.listImages(appContext, folderUri)

    override fun childFolderUri(treeUri: Uri, documentId: String): Uri =
        FileOperations.childFolderUri(treeUri, documentId)

    override fun firstImage(folderUri: Uri): Uri? =
        FileOperations.firstImage(appContext, folderUri)

    override fun deleteFile(file: File) = FileOperations.deleteFile(file)

    override fun deleteFolder(folderUri: Uri) = FileOperations.deleteDocument(appContext, folderUri)
}
