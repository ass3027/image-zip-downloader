package com.example.image_zip_downloader

import com.example.image_zip_downloader.model.CurrentUserResponse
import com.example.image_zip_downloader.model.JobStatusResponse
import com.example.image_zip_downloader.model.LoginRequest
import com.example.image_zip_downloader.model.LoginResponse
import com.example.image_zip_downloader.model.TranslationModelsResponse
import com.example.image_zip_downloader.model.UploadCompleteRequest
import com.example.image_zip_downloader.model.UploadInitRequest
import com.example.image_zip_downloader.model.UploadInitResponse
import com.example.image_zip_downloader.model.UploadProgressResponse
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : Exception(message)

/**
 * Client for the Ichigo translator API. See api-spec.md.
 *
 * Auth cookies (access_cookie, refresh_token_cookie, and the load-balancer cookie)
 * live in an in-memory cookie jar, filled by /auth/login and /auth/refresh.
 * A 401 on any non-auth request triggers /auth/refresh, then a fresh login with
 * the last credentials, then one retry.
 */
class TranslatorApiService(
    private val fingerprint: String,
    private val clientUuid: String
) : TranslatorApi {

    private val baseUrl = BASE_URL.toHttpUrl()
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json".toMediaType()
    private val octetMedia = "application/octet-stream".toMediaType()

    @Volatile private var credentials: Pair<String, String>? = null

    private val cookieJar = object : CookieJar {
        private val store = mutableMapOf<String, Cookie>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            for (c in cookies) store["${c.domain}|${c.path}|${c.name}"] = c
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            store.values.removeAll { it.expiresAt < now }
            return store.values.filter { it.matches(url) }
        }
    }

    private val authenticator = object : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            val path = response.request.url.encodedPath
            if (path.startsWith("/auth/") || response.priorResponse != null) return null
            return if (reauthenticate()) response.request.newBuilder().build() else null
        }
    }

    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .authenticator(authenticator)
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    // ---- auth ----

    override fun login(email: String, password: String): LoginResponse {
        val body = json.encodeToString(LoginRequest.serializer(), LoginRequest(email, password))
        val response = postJson("auth/login", body, LoginResponse.serializer())
        credentials = email to password
        return response
    }

    @Synchronized
    private fun reauthenticate(): Boolean {
        val refreshed = runCatching {
            client.newCall(Request.Builder().url(url("auth/refresh")).post(EMPTY_BODY).build())
                .execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (refreshed) return true

        val (email, password) = credentials ?: return false
        return runCatching { login(email, password) }.isSuccess
    }

    // ---- account / models ----

    override fun getCurrentUser(): CurrentUserResponse {
        val u = baseUrl.newBuilder().addPathSegment("metrics")
            .addQueryParameter("clientUuid", clientUuid)
            .addQueryParameter("fingerprint", fingerprint)
            .build()
        val request = Request.Builder().url(u).header("Client-Version", "1.0.1").get().build()
        return execute(request, CurrentUserResponse.serializer())
    }

    override fun getUploadModels(): TranslationModelsResponse =
        execute(Request.Builder().url(url("translate/models/upload")).get().build(),
            TranslationModelsResponse.serializer())

    // ---- upload (init -> chunks -> complete) ----

    override fun upload(
        zipFile: File,
        targetLangCode: String,
        translationModel: String,
        onProgress: (sent: Long, total: Long) -> Unit
    ): JobStatusResponse {
        val total = zipFile.length()
        val initBody = json.encodeToString(
            UploadInitRequest.serializer(),
            UploadInitRequest(
                fileName = zipFile.name,
                fileSize = total,
                lastModified = zipFile.lastModified(),
                contentType = "application/zip",
                targetLangCode = targetLangCode,
                translationModel = translationModel
            )
        )
        val init = postJson("translate/as-reader-format/upload/init", initBody, UploadInitResponse.serializer())
        val uploadId = init.uploadId
        var offset = init.bytesReceived
        val chunkSize = init.chunkSize.coerceAtLeast(MIN_CHUNK_SIZE)
        onProgress(offset, total)

        RandomAccessFile(zipFile, "r").use { raf ->
            var failures = 0
            while (offset < total) {
                val len = minOf(chunkSize, total - offset).toInt()
                val buf = ByteArray(len)
                raf.seek(offset)
                raf.readFully(buf)
                try {
                    val request = Request.Builder()
                        .url(url("translate/as-reader-format/upload/$uploadId"))
                        .header("Upload-Offset", offset.toString())
                        .post(buf.toRequestBody(octetMedia))
                        .build()
                    offset = execute(request, UploadProgressResponse.serializer()).bytesReceived
                    failures = 0
                    onProgress(offset, total)
                } catch (e: IOException) {
                    if (++failures >= MAX_CHUNK_RETRIES) throw e
                    Thread.sleep(RETRY_DELAY_MS)
                    // Resync with what the server actually has.
                    offset = execute(
                        Request.Builder().url(url("translate/as-reader-format/upload/$uploadId")).get().build(),
                        UploadProgressResponse.serializer()
                    ).bytesReceived
                }
            }
        }

        val completeBody = json.encodeToString(UploadCompleteRequest.serializer(), UploadCompleteRequest(fingerprint))
        return postJson("translate/as-reader-format/upload/$uploadId/complete", completeBody, JobStatusResponse.serializer())
    }

    // ---- job ----

    override fun getStatus(jobId: String): JobStatusResponse {
        val u = baseUrl.newBuilder().addPathSegments("translate/as-reader-format/get")
            .addQueryParameter("jobId", jobId).build()
        return execute(Request.Builder().url(u).get().build(), JobStatusResponse.serializer())
    }

    override fun download(jobId: String, dest: File, onProgress: (received: Long, total: Long) -> Unit) {
        val u = baseUrl.newBuilder().addPathSegments("translate/as-reader-format/download")
            .addQueryParameter("jobId", jobId).build()
        client.newCall(Request.Builder().url(u).get().build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw ApiException(response.code, "Download failed (${response.code})")
            }
            val body = response.body ?: throw IOException("Empty download response")
            val total = body.contentLength() // -1 when the server streams without Content-Length
            var received = 0L
            onProgress(received, total)
            body.byteStream().use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(DEFAULT_BUFFER_SIZE * 8)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        received += n
                        onProgress(received, total)
                    }
                }
            }
        }
    }

    // ---- helpers ----

    private fun url(path: String): HttpUrl = baseUrl.newBuilder().addPathSegments(path).build()

    private fun <T> postJson(path: String, body: String, serializer: KSerializer<T>): T =
        execute(Request.Builder().url(url(path)).post(body.toRequestBody(jsonMedia)).build(), serializer)

    private fun <T> execute(request: Request, serializer: KSerializer<T>): T {
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw ApiException(
                    response.code,
                    "${request.url.encodedPath} failed (${response.code}): ${text.take(300)}"
                )
            }
            if (text.isBlank()) throw IOException("Empty response from ${request.url.encodedPath}")
            return json.decodeFromString(serializer, text)
        }
    }

    companion object {
        const val BASE_URL = "https://ichigo.moe"
        private const val MIN_CHUNK_SIZE = 256L * 1024
        private const val MAX_CHUNK_RETRIES = 5
        private const val RETRY_DELAY_MS = 2000L
        private val EMPTY_BODY = ByteArray(0).toRequestBody(null)
    }
}
