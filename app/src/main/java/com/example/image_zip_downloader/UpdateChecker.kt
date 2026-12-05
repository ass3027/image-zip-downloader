package com.example.image_zip_downloader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** A newer release published on GitHub, with its APK asset. */
data class AppUpdate(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long
)

/**
 * Checks GitHub Releases (published by release.sh) for a newer version,
 * downloads its APK into the cache and hands it to the system installer.
 */
object UpdateChecker {
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/ass3027/image-zip-downloader/releases/latest"
    private const val APK_DIR = "updates"
    private const val APK_NAME = "update.apk"

    private val client = OkHttpClient()
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Release(
        @SerialName("tag_name") val tagName: String,
        val body: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<Asset> = emptyList()
    )

    @Serializable
    private data class Asset(
        val name: String,
        val size: Long = 0,
        @SerialName("browser_download_url") val downloadUrl: String
    )

    fun currentVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    /** Returns the latest release if it is newer than [currentVersion], or null (also on any error). */
    suspend fun check(currentVersion: String): AppUpdate? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(LATEST_RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val release = json.decodeFromString(Release.serializer(), response.body?.string() ?: return@withContext null)
                if (release.draft || release.prerelease) return@withContext null
                if (!isNewer(release.tagName, currentVersion)) return@withContext null
                val apk = release.assets.firstOrNull { it.name.endsWith(".apk") }
                    ?: return@withContext null
                AppUpdate(
                    version = release.tagName.removePrefix("v"),
                    notes = release.body.orEmpty(),
                    apkUrl = apk.downloadUrl,
                    apkSize = apk.size
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Downloads the APK into the cache, reporting progress in 0..1. */
    suspend fun download(
        context: Context,
        update: AppUpdate,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, APK_DIR).apply { mkdirs() }
        val target = File(dir, APK_NAME)
        val partial = File(dir, "$APK_NAME.part")
        val request = Request.Builder().url(update.apkUrl).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Download failed: HTTP ${response.code}")
            val body = response.body ?: error("Empty download")
            val total = body.contentLength().takeIf { it > 0 } ?: update.apkSize
            body.byteStream().use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read = 0L
                    var lastPercent = -1
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        read += n
                        if (total > 0) {
                            val fraction = (read.toFloat() / total).coerceIn(0f, 1f)
                            val percent = (fraction * 100).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(fraction)
                            }
                        }
                    }
                }
            }
        }
        target.delete()
        if (!partial.renameTo(target)) error("Could not save the update")
        target
    }

    /** True when the app may launch the installer (Android 8+ asks the user once per app). */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        )
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /** Removes a downloaded APK left over from an earlier update. */
    fun clearDownloads(context: Context) {
        File(context.cacheDir, APK_DIR).deleteRecursively()
    }

    /** Compares dotted versions ("v1.10.0" > "1.9.2"); a leading "v" and suffixes like "-beta" are ignored. */
    fun isNewer(latest: String, current: String): Boolean {
        val a = parse(latest)
        val b = parse(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parse(version: String): List<Int> =
        version.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
            .split('.')
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
}

private sealed interface UpdateState {
    data object Idle : UpdateState
    data class Available(val update: AppUpdate) : UpdateState
    data class Downloading(val update: AppUpdate, val progress: Float) : UpdateState
    data class Ready(val update: AppUpdate, val apk: File) : UpdateState
    data class Failed(val update: AppUpdate, val message: String) : UpdateState
}

/** Checks for an update once on launch and walks the user through download and install. */
@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { UpdateChecker.clearDownloads(context) }
        UpdateChecker.check(UpdateChecker.currentVersion(context))?.let {
            state = UpdateState.Available(it)
        }
    }

    fun startDownload(update: AppUpdate) {
        state = UpdateState.Downloading(update, 0f)
        scope.launch {
            state = try {
                val apk = UpdateChecker.download(context, update) { p ->
                    scope.launch { state = UpdateState.Downloading(update, p) }
                }
                UpdateState.Ready(update, apk)
            } catch (e: Exception) {
                UpdateState.Failed(update, e.message ?: "Download failed")
            }
        }
    }

    fun install(apk: File) {
        if (UpdateChecker.canInstall(context)) {
            UpdateChecker.install(context, apk)
        } else {
            UpdateChecker.openInstallPermissionSettings(context)
        }
    }

    when (val s = state) {
        UpdateState.Idle -> Unit
        is UpdateState.Available -> AlertDialog(
            onDismissRequest = { state = UpdateState.Idle },
            title = { Text("업데이트 있음 (v${s.update.version})") },
            text = {
                Column {
                    Text("현재 버전: v${UpdateChecker.currentVersion(context)}")
                    if (s.update.notes.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            s.update.notes,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState())
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { startDownload(s.update) }) { Text("업데이트") }
            },
            dismissButton = {
                TextButton(onClick = { state = UpdateState.Idle }) { Text("나중에") }
            }
        )
        is UpdateState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("다운로드 중 (v${s.update.version})") },
            text = {
                Column {
                    LinearProgressIndicator(
                        progress = { s.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("${(s.progress * 100).toInt()}%")
                }
            },
            confirmButton = {}
        )
        is UpdateState.Ready -> AlertDialog(
            onDismissRequest = { state = UpdateState.Idle },
            title = { Text("설치 준비 완료") },
            text = {
                Text(
                    if (UpdateChecker.canInstall(context)) {
                        "v${s.update.version}을 설치합니다."
                    } else {
                        "설치하려면 이 앱의 '출처를 알 수 없는 앱 설치'를 허용한 뒤 다시 '설치'를 누르세요."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = { install(s.apk) }) { Text("설치") }
            },
            dismissButton = {
                TextButton(onClick = { state = UpdateState.Idle }) { Text("나중에") }
            }
        )
        is UpdateState.Failed -> AlertDialog(
            onDismissRequest = { state = UpdateState.Idle },
            title = { Text("업데이트 실패") },
            text = { Text(s.message) },
            confirmButton = {
                TextButton(onClick = { startDownload(s.update) }) { Text("다시 시도") }
            },
            dismissButton = {
                TextButton(onClick = { state = UpdateState.Idle }) { Text("닫기") }
            }
        )
    }
}
