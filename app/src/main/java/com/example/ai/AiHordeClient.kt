package com.example.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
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
class AiHordeClient(private val apiKeyProvider: suspend () -> String) {

    suspend fun generateImage(
        prompt: String,
        width: Int = 640,
        height: Int = 640,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): Bitmap = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim().ifBlank { ANONYMOUS_KEY }
        val requestId = submit(prompt, width, height, apiKey)
        awaitGeneration(requestId, apiKey, timeoutMs)
    }

    private fun submit(prompt: String, width: Int, height: Int, apiKey: String): String {
        val body = JSONObject().apply {
            put("prompt", prompt)
            put(
                "params",
                JSONObject().apply {
                    put("cfg_scale", 7.0)
                    put("width", width)
                    put("height", height)
                    put("n", 1)
                }
            )
            put("nsfw", false)
            put("trusted_workers", false)
            // Ask for a returned image URL instead of base64 payloads.
            put("r2", true)
        }
        val connection = openConnection("$API_BASE/generate/async", apiKey, method = "POST")
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        connection.connect()
        val code = connection.responseCode
        val text = readBody(connection)
        connection.disconnect()
        if (code !in 200..299) {
            throw IOException("AI Horde rejected the image request (HTTP $code): ${errorDetail(text)}")
        }
        val id = JSONObject(text).optString("id").trim()
        if (id.isBlank()) throw IOException("AI Horde did not return a generation id.")
        return id
    }

    private suspend fun awaitGeneration(requestId: String, apiKey: String, timeoutMs: Long): Bitmap {
        val deadlineMs = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadlineMs) {
            val check = httpGetJson("$API_BASE/generate/check/$requestId", apiKey)
            if (check.optBoolean("faulted", false)) {
                throw IOException("AI Horde generation failed on the worker side.")
            }
            if (check.optBoolean("done", false)) {
                return downloadFirstGeneration(requestId, apiKey)
            }
            // The check endpoint is cached for ~1s server-side; poll gently.
            delay(POLL_INTERVAL_MS)
        }
        throw IOException("AI Horde image generation timed out after ${timeoutMs / 1000}s. Try again later.")
    }

    private fun downloadFirstGeneration(requestId: String, apiKey: String): Bitmap {
        val status = httpGetJson("$API_BASE/generate/status/$requestId", apiKey)
        if (status.optBoolean("faulted", false)) {
            throw IOException("AI Horde generation faulted before finishing.")
        }
        val generations = status.optJSONArray("generations")
        val imageUrl = generations?.optJSONObject(0)?.optString("img").orEmpty()
        if (imageUrl.isBlank()) {
            throw IOException("AI Horde finished without returning an image.")
        }
        val connection = openConnection(imageUrl, apiKey = null, method = "GET")
        connection.connect()
        if (connection.responseCode !in 200..299) {
            val code = connection.responseCode
            connection.disconnect()
            throw IOException("Downloading the AI Horde image failed (HTTP $code).")
        }
        val bytes = connection.inputStream.use { it.readBytes() }
        connection.disconnect()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IOException("AI Horde returned an unreadable image.")
    }

    private fun httpGetJson(url: String, apiKey: String): JSONObject {
        val connection = openConnection(url, apiKey, method = "GET")
        connection.connect()
        val code = connection.responseCode
        val text = readBody(connection)
        connection.disconnect()
        if (code !in 200..299) {
            throw IOException("AI Horde request failed (HTTP $code): ${errorDetail(text)}")
        }
        return JSONObject(text)
    }

    private fun openConnection(url: String, apiKey: String?, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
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

    private fun readBody(connection: HttpURLConnection): String = try {
        val stream = if (connection.responseCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream
        }
        stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ""
    }

    private fun errorDetail(jsonText: String): String {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return jsonText.take(200)
        return root.optString("message").ifBlank { root.optString("error") }
            .ifBlank { jsonText.take(200) }
    }

    private companion object {
        const val API_BASE = "https://stablehorde.net/api/v2"
        const val ANONYMOUS_KEY = "0000000000"
        const val USER_AGENT = "AI-Social-Media-Android"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val POLL_INTERVAL_MS = 3_000L
        const val DEFAULT_TIMEOUT_MS = 240_000L
    }
}
