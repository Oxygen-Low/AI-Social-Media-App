package com.example.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Minimal client for AI Horde image generation (Stable Horde async API).
 *
 * Flow: POST /generate/async -> poll GET /generate/check/{id} -> fetch
 * GET /generate/status/{id} and download the first generation's image URL.
 * Without a user API key the documented anonymous key is used, which lands
 * in the lowest-priority queue (slow); see Global Settings > API Keys.
 */
class AiHordeClient internal constructor(
    private val apiKeyProvider: suspend () -> String,
    private val ioDispatcher: CoroutineDispatcher,
    private val connectionFactory: (URL) -> HttpURLConnection
) {
    constructor(apiKeyProvider: suspend () -> String) :
        this(apiKeyProvider, Dispatchers.IO, { it.openConnection() as HttpURLConnection })

    suspend fun generateImage(
        prompt: String,
        width: Int = 640,
        height: Int = 640,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): Bitmap = withContext(ioDispatcher) {
        val apiKey = apiKeyProvider().trim().ifBlank { ANONYMOUS_KEY }
        val requestId = retryProviderRequest("AI Horde submit") {
            submit(prompt, width, height, apiKey)
        }
        awaitGeneration(requestId, apiKey, timeoutMs)
    }

    private fun submit(prompt: String, width: Int, height: Int, apiKey: String): String {
        // Larger anonymous requests can require upfront kudos during heavy demand.
        val anonymous = apiKey == ANONYMOUS_KEY
        val body = JSONObject().apply {
            put("prompt", prompt)
            put(
                "params",
                JSONObject().apply {
                    put("cfg_scale", 7.0)
                    put("width", if (anonymous) ANONYMOUS_SIZE else width)
                    put("height", if (anonymous) ANONYMOUS_SIZE else height)
                    put("n", 1)
                }
            )
            put("nsfw", false)
            put("trusted_workers", false)
            // Ask for a returned image URL instead of base64 payloads.
            put("r2", true)
        }
        val connection = openConnection("$API_BASE/generate/async", apiKey, method = "POST")
        try {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            connection.connect()
            val code = connection.responseCode
            val text = readBody(connection)
            if (code !in 200..299) {
                throw ProviderHttpException(code, "AI Horde rejected the image request (HTTP $code): ${errorDetail(text)}")
            }
            val id = JSONObject(text).optString("id").trim()
            if (id.isBlank()) throw IOException("AI Horde did not return a generation id.")
            return id
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun awaitGeneration(requestId: String, apiKey: String, timeoutMs: Long): Bitmap {
        val deadlineMs = System.currentTimeMillis() + timeoutMs
        var checkFailures = 0
        while (System.currentTimeMillis() < deadlineMs) {
            // One transient 429/503/network blip must not kill a generation
            // that keeps running server-side: retry with backoff.
            val check = try {
                retryProviderRequest("AI Horde check", deadlineMs) {
                    httpGetJson("$API_BASE/generate/check/$requestId", apiKey)
                }.also { checkFailures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The request already exhausted its own 400/404 retry budget.
                if (e is ProviderHttpException && e.isRetryableRequestError) throw e
                checkFailures++
                if (checkFailures >= MAX_POLL_FAILURES ||
                    System.currentTimeMillis() >= deadlineMs
                ) {
                    throw e
                }
                delay(POLL_INTERVAL_MS * checkFailures)
                continue
            }
            if (check.optBoolean("faulted", false)) {
                throw IOException("AI Horde generation failed on the worker side.")
            }
            if (check.optBoolean("done", false)) {
                return downloadFirstGeneration(requestId, apiKey, deadlineMs)
            }
            // The check endpoint is cached for ~1s server-side; poll gently.
            delay(POLL_INTERVAL_MS)
        }
        throw IOException("AI Horde image generation timed out after ${timeoutMs / 1000}s. Try again later.")
    }

    private suspend fun downloadFirstGeneration(
        requestId: String,
        apiKey: String,
        deadlineMs: Long
    ): Bitmap {
        // done can race the status endpoint: generations may still be empty
        // for a moment. Re-poll briefly instead of failing the whole job.
        var attempts = 0
        while (true) {
            val status = retryProviderRequest("AI Horde status", deadlineMs) {
                httpGetJson("$API_BASE/generate/status/$requestId", apiKey)
            }
            if (status.optBoolean("faulted", false)) {
                throw IOException("AI Horde generation faulted before finishing.")
            }
            val imageUrl = status.optJSONArray("generations")
                ?.optJSONObject(0)?.optString("img").orEmpty()
            if (imageUrl.isNotBlank()) {
                return retryProviderRequest("AI Horde download", deadlineMs) {
                    downloadImage(imageUrl)
                }
            }
            attempts++
            if (attempts >= MAX_STATUS_RETRIES || System.currentTimeMillis() >= deadlineMs) {
                throw IOException("AI Horde finished without returning an image.")
            }
            delay(POLL_INTERVAL_MS)
        }
    }

    private fun downloadImage(imageUrl: String): Bitmap {
        val connection = openConnection(imageUrl, apiKey = null, method = "GET")
        try {
            connection.connect()
            val code = connection.responseCode
            if (code !in 200..299) {
                throw ProviderHttpException(code, "Downloading the AI Horde image failed (HTTP $code).")
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IOException("AI Horde returned an unreadable image.")
        } finally {
            connection.disconnect()
        }
    }

    private fun httpGetJson(url: String, apiKey: String): JSONObject {
        val connection = openConnection(url, apiKey, method = "GET")
        try {
            connection.connect()
            val code = connection.responseCode
            val text = readBody(connection)
            if (code !in 200..299) {
                throw ProviderHttpException(code, "AI Horde request failed (HTTP $code): ${errorDetail(text)}")
            }
            return JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(url: String, apiKey: String?, method: String): HttpURLConnection =
        connectionFactory(URL(url)).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Encoding", "identity")
            // AI Horde expects the key in the "apikey" header (anonymous key when unset).
            setRequestProperty("apikey", apiKey.orEmpty())
            setRequestProperty(
                "Client-Agent",
                "AI-Social-Media:${BuildConfig.VERSION_NAME}:Oxygen-Low/AI-Social-Media-App"
            )
        }

    /**
     * Reads the response body. Only a missing error stream is tolerated; a
     * mid-body IO failure must surface as itself instead of as an opaque
     * "unexpected end of JSON" from the caller.
     */
    private fun readBody(connection: HttpURLConnection): String {
        val stream = if (connection.responseCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream
        } ?: return ""
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun errorDetail(jsonText: String): String {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return jsonText.take(200)
        if (root.optString("rc") == "KudosUpfront") {
            return "Demand is high and this request needs more kudos than are available. " +
                "Try again later or use an AI Horde key with enough kudos."
        }
        return root.optString("message").ifBlank { root.optString("error") }
            .ifBlank { jsonText.take(200) }
    }

    private companion object {
        const val API_BASE = "https://stablehorde.net/api/v2"
        const val ANONYMOUS_KEY = "0000000000"
        const val ANONYMOUS_SIZE = 512
        const val USER_AGENT = "AI-Social-Media-Android"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val POLL_INTERVAL_MS = 3_000L
        const val DEFAULT_TIMEOUT_MS = 240_000L
        const val MAX_POLL_FAILURES = 5
        const val MAX_STATUS_RETRIES = 5
    }
}
