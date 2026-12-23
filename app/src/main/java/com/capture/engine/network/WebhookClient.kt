package com.capture.engine.network

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class WebhookResult(
    val isSuccess: Boolean,
    val statusCode: Int?,
    val responseTimeMs: Long,
    val responseBody: String?,
    val errorMessage: String?
)

class WebhookClient(private val okHttpClient: OkHttpClient = defaultClient()) {

    suspend fun sendPayload(
        url: String,
        jsonPayload: String,
        apiKey: String? = null
    ): WebhookResult = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        val cleanUrl = url.replace(Regex("[\\r\\n]+"), "").trim()
        val cleanSecret = apiKey?.replace(Regex("[\\r\\n]+"), "")?.trim()?.takeIf { it.isNotEmpty() }

        try {
            val mediaType = "application/json; charset=utf-8".toMediaType()
            val requestBody = jsonPayload.toRequestBody(mediaType)

            val requestBuilder = Request.Builder()
                .url(cleanUrl)
                .post(requestBody)
                .addHeader("User-Agent", "CaptureEngine-Android/1.0")

            if (cleanSecret != null) {
                val timestampSec = (System.currentTimeMillis() / 1000L).toString()
                val signature = hmacSha256Hex(cleanSecret, "$timestampSec.$jsonPayload")
                requestBuilder.addHeader("X-Loom-Timestamp", timestampSec)
                requestBuilder.addHeader("X-Loom-Signature", "sha256=$signature")
            }

            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val duration = System.currentTimeMillis() - startTime
                val body = response.body?.string()
                val bodySnippet = body?.trim()?.takeIf { it.isNotEmpty() }?.take(300)

                WebhookResult(
                    isSuccess = response.isSuccessful,
                    statusCode = response.code,
                    responseTimeMs = duration,
                    responseBody = body,
                    errorMessage = if (!response.isSuccessful) {
                        val base = "HTTP ${response.code}: ${response.message}".trimEnd(':', ' ')
                        if (bodySnippet != null) "$base — $bodySnippet" else base
                    } else null
                )
            }
        } catch (e: IOException) {
            val duration = System.currentTimeMillis() - startTime
            Log.e("WebhookClient", "Network error sending payload", e)
            WebhookResult(
                isSuccess = false,
                statusCode = null,
                responseTimeMs = duration,
                responseBody = null,
                errorMessage = e.localizedMessage ?: "Unknown network failure"
            )
        } catch (e: Exception) {
            val duration = System.currentTimeMillis() - startTime
            Log.e("WebhookClient", "Unexpected error", e)
            WebhookResult(
                isSuccess = false,
                statusCode = null,
                responseTimeMs = duration,
                responseBody = null,
                errorMessage = e.localizedMessage ?: "Unexpected error"
            )
        }
    }

    companion object {
        internal fun hmacSha256Hex(secret: String, message: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return mac.doFinal(message.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }

        fun defaultClient(): OkHttpClient {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            }
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .addInterceptor(logging)
                .build()
        }
    }
}
