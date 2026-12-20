package com.example.image_zip_downloader

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object FileOperations {

    fun zipFolder(context: Context, folderUri: Uri, maxFiles: Int? = null): File {
        val zipFile = File(context.cacheDir, "upload_${System.currentTimeMillis()}.zip")
        val contentResolver = context.contentResolver

        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            folderUri,
            folderDocumentId(folderUri)
        )
        val cursor = contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            ),
            null, null, null
        )

        val imageFiles = mutableListOf<Triple<String, String, String>>()
        cursor?.use {
            while (it.moveToNext()) {
                val docId = it.getString(0)
                val name = it.getString(1)
                val mimeType = it.getString(2) ?: ""
                if (mimeType.startsWith("image/")) {
                    imageFiles.add(Triple(docId, name, mimeType))
                }
            }
        }

        imageFiles.sortBy { it.second }
        val filesToZip = if (maxFiles != null) imageFiles.take(maxFiles) else imageFiles

        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            for ((docId, name, _) in filesToZip) {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(folderUri, docId)
                contentResolver.openInputStream(docUri)?.use { inputStream ->
                    zos.putNextEntry(ZipEntry(name))
                    inputStream.copyTo(zos)
                    zos.closeEntry()
                }
            }
        }
        return zipFile
    }

    data class FolderEntry(val documentId: String, val name: String, val lastModified: Long)

    /**
     * Lists the direct subfolders of a tree URI with a single metadata-only query
     * (no thumbnails, no per-folder child counts), so hundreds of folders load quickly.
     */
    fun listSubfolders(context: Context, treeUri: Uri): List<FolderEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            folderDocumentId(treeUri)
        )
        val result = mutableListOf<FolderEntry>()
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(2) != DocumentsContract.Document.MIME_TYPE_DIR) continue
                result.add(
                    FolderEntry(
                        documentId = c.getString(0),
                        name = c.getString(1) ?: "",
                        lastModified = if (c.isNull(3)) 0L else c.getLong(3)
                    )
                )
            }
        }
        return result
    }

    /**
     * Image files directly inside a folder (tree or tree-document URI), sorted by
     * file name ascending in natural order ("2.png" before "10.png").
     */
    fun listImages(context: Context, folderUri: Uri): List<Uri> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            folderUri,
            folderDocumentId(folderUri)
        )
        val images = mutableListOf<Pair<String, String>>()
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val mimeType = c.getString(2) ?: ""
                if (mimeType.startsWith("image/")) {
                    images.add(c.getString(0) to (c.getString(1) ?: ""))
                }
            }
        }
        return images
            .sortedWith(compareBy(NaturalOrderComparator) { it.second })
            .map { (docId, _) -> DocumentsContract.buildDocumentUriUsingTree(folderUri, docId) }
    }

    /** URI of a subfolder inside [treeUri], covered by the tree's persisted permission. */
    /**
     * First image of a folder in name order, for its thumbnail. Reads only names and
     * MIME types (one query per level). A folder with no images of its own falls back
     * to its first subfolder, up to [maxDepth] levels down.
     */
    fun firstImage(context: Context, folderUri: Uri, maxDepth: Int = 2): Uri? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            folderUri,
            folderDocumentId(folderUri)
        )
        var image: Pair<String, String>? = null
        var folder: Pair<String, String>? = null
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val entry = c.getString(0) to (c.getString(1) ?: "")
                val mimeType = c.getString(2) ?: ""
                if (mimeType.startsWith("image/")) {
                    if (image == null || NaturalOrderComparator.compare(entry.second, image!!.second) < 0) {
                        image = entry
                    }
                } else if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (folder == null || NaturalOrderComparator.compare(entry.second, folder!!.second) < 0) {
                        folder = entry
                    }
                }
            }
        }
        image?.let { return DocumentsContract.buildDocumentUriUsingTree(folderUri, it.first) }
        val sub = folder ?: return null
        if (maxDepth <= 0) return null
        return firstImage(context, childFolderUri(folderUri, sub.first), maxDepth - 1)
    }

    fun childFolderUri(treeUri: Uri, documentId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)

    /**
     * Document ID of the folder a URI points at. Works for both a picked tree URI
     * (`tree/X`) and a document inside a tree (`tree/X/document/Y`).
     */
    private fun folderDocumentId(uri: Uri): String {
        val segments = uri.pathSegments
        return if (segments.size >= 4 && segments[0] == "tree" && segments[2] == "document") {
            DocumentsContract.getDocumentId(uri)
        } else {
            DocumentsContract.getTreeDocumentId(uri)
        }
    }

    fun extractZip(zipFile: File, outputDir: File) {
        outputDir.mkdirs()
        ZipInputStream(zipFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val outFile = File(outputDir, entry.name)
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { fos ->
                        zis.copyTo(fos)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    fun extractZipToUri(context: Context, zipFile: File, outputDirUri: Uri, folderName: String): String {
        val contentResolver = context.contentResolver

        val baseName = folderName
        val outputDocUri = DocumentsContract.buildDocumentUriUsingTree(
            outputDirUri,
            DocumentsContract.getTreeDocumentId(outputDirUri)
        )
        val subDirUri = DocumentsContract.createDocument(
            contentResolver, outputDocUri, DocumentsContract.Document.MIME_TYPE_DIR, baseName
        ) ?: throw IllegalStateException("Failed to create output subdirectory")

        ZipInputStream(zipFile.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val mimeType = when {
                        entry.name.endsWith(".png", true) -> "image/png"
                        entry.name.endsWith(".jpg", true) || entry.name.endsWith(".jpeg", true) -> "image/jpeg"
                        entry.name.endsWith(".webp", true) -> "image/webp"
                        else -> "application/octet-stream"
                    }
                    val fileUri = DocumentsContract.createDocument(
                        contentResolver, subDirUri, mimeType, entry.name
                    )
                    if (fileUri != null) {
                        contentResolver.openOutputStream(fileUri)?.use { os ->
                            zis.copyTo(os)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return subDirUri.toString()
    }

    fun deleteFile(file: File) {
        file.delete()
    }

    /**
     * Deletes a folder (with everything in it) through SAF. A folder that is already
     * gone counts as deleted; any other failure, such as a missing write permission, throws.
     */
    fun deleteDocument(context: Context, documentUri: Uri) {
        val deleted = try {
            DocumentsContract.deleteDocument(context.contentResolver, documentUri)
        } catch (_: FileNotFoundException) {
            true
        }
        if (!deleted) throw IOException("Could not delete $documentUri")
    }
}
