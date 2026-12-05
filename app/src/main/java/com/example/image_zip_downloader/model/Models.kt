package com.example.image_zip_downloader.model

import kotlinx.serialization.Serializable

@Serializable
data class LoginRequest(
    val email: String,
    val password: String
)

@Serializable
data class LoginResponse(
    val user: User,
    val tokens: Tokens,
    val subscription: Map<String, String> = emptyMap()
)

@Serializable
data class User(
    val email: String,
    val dateCreated: String,
    val emailStatus: String
)

@Serializable
data class Tokens(
    val accessToken: String,
    val refreshToken: String
)

@Serializable
data class CurrentUserResponse(
    val email: String? = null,
    val subscriptionTier: String = "free"
)

@Serializable
data class UploadInitRequest(
    val fileName: String,
    val fileSize: Long,
    val lastModified: Long,
    val contentType: String,
    val targetLangCode: String,
    val translationModel: String
)

@Serializable
data class UploadInitResponse(
    val uploadId: String,
    val chunkSize: Long,
    val bytesReceived: Long = 0
)

@Serializable
data class UploadProgressResponse(
    val bytesReceived: Long
)

@Serializable
data class UploadCompleteRequest(
    val fingerprint: String
)

@Serializable
data class TranslationModel(
    val modelId: String,
    val displayName: String = "",
    val tier: String = ""
)

@Serializable
data class TranslationModelsResponse(
    val defaultFreeModel: String = "",
    val defaultTier1Model: String = "",
    val defaultTier2Model: String = "",
    val models: List<TranslationModel> = emptyList()
) {
    fun defaultFor(tier: String): String = when (tier) {
        "tier-2" -> defaultTier2Model
        "tier-1" -> defaultTier1Model
        else -> defaultFreeModel
    }.ifBlank { defaultFreeModel }
}

@Serializable
data class JobStatusResponse(
    val jobId: String,
    val totalImageCount: Int = 0,
    val translatedImageCount: Int = 0,
    val contextPageCount: Int = 0,
    val translationTokenCount: Int = 0,
    val status: String = "",
    val subscriptionTier: String = "",
    val targetLangCode: String = "",
    val translationModel: String = "",
    val fileName: String = "",
    val contentType: String = "",
    val imageLimit: Int = 0,
    val createdAt: String = "",
    val completedAt: String? = null,
    val expiresAt: String? = null,
    val canContinue: Boolean = false
) {
    val isFinished: Boolean
        get() = status == STATUS_COMPLETE || status == STATUS_PARTIAL || status == STATUS_ERROR

    /**
     * In-progress label, worded like ichigo.moe's upload page. The server does not count
     * translated images until the very end, so each phase shows the counter that moves:
     * context pages while building context, words (tokens) while translating.
     */
    val progressLabel: String
        get() = when (status) {
            "processing" -> "Processing $translatedImageCount/$totalImageCount"
            "building-context" -> "Building context + glossary $contextPageCount/$totalImageCount"
            "translating" -> "Translating (${String.format(java.util.Locale.US, "%,d", translationTokenCount)} words)"
            "overlaying" -> "Overlaying translations $translatedImageCount/$totalImageCount"
            else -> "Waiting"
        }

    /** Determinate progress (current to total) for the phase, or null when only words move. */
    val progressCount: Pair<Int, Int>?
        get() = when (status) {
            "processing", "overlaying" -> translatedImageCount to totalImageCount
            "building-context" -> contextPageCount to totalImageCount
            else -> null
        }?.takeIf { it.second > 0 }

    companion object {
        const val STATUS_COMPLETE = "complete"
        const val STATUS_PARTIAL = "partial-complete"
        const val STATUS_ERROR = "error"
    }
}

@Serializable
data class Job(
    val jobId: String,
    val folderName: String,
    val status: String,
    val outputPath: String,
    val createdAt: Long
)
