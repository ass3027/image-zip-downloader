package com.example.image_zip_downloader

import android.content.Context
import java.security.SecureRandom
import java.util.UUID

class UserPreferences(context: Context, prefsName: String = "user_prefs") {

    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    fun saveCredentials(email: String, password: String) {
        prefs.edit()
            .putString(KEY_EMAIL, email)
            .putString(KEY_PASSWORD, password)
            .apply()
    }

    fun getEmail(): String = prefs.getString(KEY_EMAIL, "") ?: ""

    fun getPassword(): String = prefs.getString(KEY_PASSWORD, "") ?: ""

    fun saveSourceFolder(uri: String, name: String) {
        prefs.edit()
            .putString(KEY_SOURCE_FOLDER_URI, uri)
            .putString(KEY_SOURCE_FOLDER_NAME, name)
            .apply()
    }

    fun getSourceFolderUri(): String? = prefs.getString(KEY_SOURCE_FOLDER_URI, null)

    fun getSourceFolderName(): String = prefs.getString(KEY_SOURCE_FOLDER_NAME, "") ?: ""

    fun saveOutputDir(uri: String, name: String) {
        prefs.edit()
            .putString(KEY_OUTPUT_DIR_URI, uri)
            .putString(KEY_OUTPUT_DIR_NAME, name)
            .apply()
    }

    fun getOutputDirUri(): String? = prefs.getString(KEY_OUTPUT_DIR_URI, null)

    fun getOutputDirName(): String = prefs.getString(KEY_OUTPUT_DIR_NAME, "") ?: ""

    /** Parent folder whose subfolders the in-app picker lists. */
    fun saveParentFolder(uri: String, name: String) {
        prefs.edit()
            .putString(KEY_PARENT_FOLDER_URI, uri)
            .putString(KEY_PARENT_FOLDER_NAME, name)
            .apply()
    }

    fun getParentFolderUri(): String? = prefs.getString(KEY_PARENT_FOLDER_URI, null)

    fun getParentFolderName(): String = prefs.getString(KEY_PARENT_FOLDER_NAME, "") ?: ""

    fun saveFolderSort(sortByDate: Boolean, ascending: Boolean) {
        prefs.edit()
            .putBoolean(KEY_FOLDER_SORT_BY_DATE, sortByDate)
            .putBoolean(KEY_FOLDER_SORT_ASC, ascending)
            .apply()
    }

    fun getFolderSortByDate(): Boolean = prefs.getBoolean(KEY_FOLDER_SORT_BY_DATE, false)

    fun getFolderSortAscending(): Boolean = prefs.getBoolean(KEY_FOLDER_SORT_ASC, true)

    /** Stable per-install device fingerprint sent to the API (40 hex chars, like the web client's). */
    fun getOrCreateFingerprint(): String = getOrCreate(KEY_FINGERPRINT) {
        val bytes = ByteArray(20).also { SecureRandom().nextBytes(it) }
        bytes.joinToString("") { "%02x".format(it) }
    }

    /** Stable per-install client UUID sent to the API. */
    fun getOrCreateClientUuid(): String = getOrCreate(KEY_CLIENT_UUID) { UUID.randomUUID().toString() }

    private fun getOrCreate(key: String, create: () -> String): String {
        prefs.getString(key, null)?.let { return it }
        val value = create()
        prefs.edit().putString(key, value).apply()
        return value
    }

    companion object {
        private const val KEY_EMAIL = "email"
        private const val KEY_PASSWORD = "password"
        private const val KEY_SOURCE_FOLDER_URI = "source_folder_uri"
        private const val KEY_SOURCE_FOLDER_NAME = "source_folder_name"
        private const val KEY_OUTPUT_DIR_URI = "output_dir_uri"
        private const val KEY_OUTPUT_DIR_NAME = "output_dir_name"
        private const val KEY_PARENT_FOLDER_URI = "parent_folder_uri"
        private const val KEY_PARENT_FOLDER_NAME = "parent_folder_name"
        private const val KEY_FOLDER_SORT_BY_DATE = "folder_sort_by_date"
        private const val KEY_FOLDER_SORT_ASC = "folder_sort_asc"
        private const val KEY_FINGERPRINT = "fingerprint"
        private const val KEY_CLIENT_UUID = "client_uuid"
    }
}
