package com.example.image_zip_downloader

import android.net.Uri
import com.example.image_zip_downloader.model.CurrentUserResponse
import com.example.image_zip_downloader.model.JobStatusResponse
import com.example.image_zip_downloader.model.LoginResponse
import com.example.image_zip_downloader.model.Tokens
import com.example.image_zip_downloader.model.TranslationModelsResponse
import com.example.image_zip_downloader.model.User
import java.io.File

/** In-memory translator backend. Upload returns [uploadResult] right away (no polling). */
class FakeTranslatorApi : TranslatorApi {
    var loginError: Exception? = null
    var uploadResult = JobStatusResponse(
        jobId = "job-1",
        totalImageCount = 3,
        translatedImageCount = 3,
        status = JobStatusResponse.STATUS_COMPLETE
    )
    val logins = mutableListOf<Pair<String, String>>()
    val uploads = mutableListOf<File>()
    val downloads = mutableListOf<String>()

    override fun login(email: String, password: String): LoginResponse {
        logins.add(email to password)
        loginError?.let { throw it }
        return LoginResponse(User(email, "", "verified"), Tokens("access", "refresh"))
    }

    override fun getCurrentUser() = CurrentUserResponse(email = "test@example.com")

    override fun getUploadModels() = TranslationModelsResponse(defaultFreeModel = "test-model")

    override fun upload(
        zipFile: File,
        targetLangCode: String,
        translationModel: String,
        onProgress: (sent: Long, total: Long) -> Unit
    ): JobStatusResponse {
        uploads.add(zipFile)
        onProgress(1, 1)
        return uploadResult
    }

    override fun getStatus(jobId: String) = uploadResult

    override fun download(jobId: String, dest: File, onProgress: (received: Long, total: Long) -> Unit) {
        downloads.add(jobId)
        dest.writeBytes(ByteArray(0))
        onProgress(0, -1)
    }
}

/** In-memory folders and images keyed by URI string. */
class FakeFileStore(private val cacheDir: File) : FileStore {
    /** Subfolders of any picked tree root (a URI without `/document/`). */
    var subfolders = listOf<FileOperations.FolderEntry>()
    /** Subfolders of folders inside a tree, keyed by URI string; missing means none. */
    val subfoldersByFolder = mutableMapOf<String, List<FileOperations.FolderEntry>>()
    val imagesByFolder = mutableMapOf<String, List<Uri>>()
    var extractedOutputPath = "content://fake/output/result"
    val zippedFolders = mutableListOf<Uri>()

    override fun zipFolder(folderUri: Uri, maxFiles: Int?): File {
        zippedFolders.add(folderUri)
        return File(cacheDir, "fake_upload.zip").apply { writeBytes(ByteArray(0)) }
    }

    override fun extractZipToUri(zipFile: File, outputDirUri: Uri, folderName: String) =
        extractedOutputPath

    override fun listSubfolders(treeUri: Uri) =
        subfoldersByFolder[treeUri.toString()]
            ?: if ("/document/" in treeUri.toString()) emptyList() else subfolders

    override fun listImages(folderUri: Uri) = imagesByFolder[folderUri.toString()] ?: emptyList()

    override fun childFolderUri(treeUri: Uri, documentId: String): Uri =
        Uri.parse("$treeUri/document/$documentId")

    override fun firstImage(folderUri: Uri): Uri? =
        listImages(folderUri).firstOrNull()
            ?: listSubfolders(folderUri).firstOrNull()?.let {
                listImages(childFolderUri(folderUri, it.documentId)).firstOrNull()
            }

    override fun deleteFile(file: File) {
        file.delete()
    }

    val deletedFolders = mutableListOf<String>()
    var deleteFolderError: Exception? = null

    override fun deleteFolder(folderUri: Uri) {
        deleteFolderError?.let { throw it }
        deletedFolders.add(folderUri.toString())
    }
}

class FakeNotifier : TranslationNotifier {
    override fun start(folderName: String) = Unit
    var completions = mutableListOf<String>()
    override fun showProgress(folderName: String, label: String, progress: Pair<Int, Int>?) = Unit
    override fun showCompletion(folderName: String) {
        completions.add(folderName)
    }
    override fun cancel() = Unit
}

fun fakeImages(vararg names: String): List<Uri> = names.map { Uri.parse("content://fake/img/$it") }
