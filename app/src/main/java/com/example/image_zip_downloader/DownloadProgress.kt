package com.example.image_zip_downloader

/**
 * Download percentage of the result zip.
 *
 * Uses the Content-Length when the server sends one. Otherwise it estimates against
 * [estimatedTotal] (the uploaded zip's size, since the result holds the same pages)
 * and stops at 99% because the real size can be larger than the estimate.
 */
data class DownloadProgress(val percent: Int, val isEstimate: Boolean) {
    val label: String
        get() = if (isEstimate) "Downloading (~$percent%)" else "Downloading ($percent%)"

    companion object {
        private const val MAX_ESTIMATE_PERCENT = 99

        /** Null when there is neither a Content-Length nor an estimate to measure against. */
        fun of(received: Long, total: Long, estimatedTotal: Long): DownloadProgress? = when {
            total > 0 -> DownloadProgress((received * 100 / total).toInt().coerceIn(0, 100), false)
            estimatedTotal > 0 -> DownloadProgress(
                (received * 100 / estimatedTotal).toInt().coerceIn(0, MAX_ESTIMATE_PERCENT),
                true
            )
            else -> null
        }
    }
}
