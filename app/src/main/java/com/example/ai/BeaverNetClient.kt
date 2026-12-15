package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Thrown when no BeaverNet API key has been entered in Global Settings. */
class MissingBeaverApiKeyException : IllegalStateException(
    "BeaverNet API key required. Add your key in Global Settings > API Keys, then try again."
)

/**
 * Thrown when the key's own usage/quota is exhausted and the user either
 * cancelled the pause dialog or the issue persisted after re-checking.
 */
class BeaverUsageExhaustedException(detail: String) : IllegalStateException(
    "BeaverNet usage for your API key has run out" +
        (if (detail.isNotBlank()) " ($detail)" else "") +
        ". Reset or replace your BeaverNet key in Global Settings > API Keys, then try again."
)

class BeaverNetException(message: String, cause: Throwable? = null) : IOException(message, cause)

data class BeaverChatMessage(val role: String, val content: String)

enum class BeaverErrorKind {
    /**
     * The key itself is the problem: rejected (401) or its usage/quota is gone
     * (403/429 key quota). Generation pauses and asks the user to re-check or
     * reset the key, then Continue resumes the same request.
     */
    KEY_OR_QUOTA,

    /**
     * Model-side rate limit (per-model 429): mark that model unavailable for a
     * cooldown and skip to the next model. Does not involve the user's key.
     */
    QUOTA,

    /** Provider temporarily not serving this caller (403 blocked_by_provider): skip the model. */
    BLOCKED_BY_PROVIDER,
    /** Too many of *our* requests already waiting in a queue: skip the model briefly. */
    QUEUE_FULL,
    /** 400/404/422: this model can't (or can no longer) serve the request: skip it. */
    BAD_REQUEST,
    TRANSIENT
}

fun classifyBeaverError(httpCode: Int, body: String, retryAfterSeconds: Long?): BeaverErrorKind {
    val text = body.lowercase()
    return when (httpCode) {
        401 -> BeaverErrorKind.KEY_OR_QUOTA
        403 -> when {
            "blocked_by_provider" in text -> BeaverErrorKind.BLOCKED_BY_PROVIDER
            "quota" in text || "limit" in text || "usage" in text || "disabled" in text ||
                "expired" in text || "insufficient" in text || "exhausted" in text ||
                "invalid" in text || "unauthorized" in text -> BeaverErrorKind.KEY_OR_QUOTA
            else -> BeaverErrorKind.BLOCKED_BY_PROVIDER
        }
        429 -> when {
            "queue" in text && ("waiting" in text || "too many" in text) ->
                BeaverErrorKind.QUEUE_FULL
            // A 429 that talks about *your key's* quota/usage is a key-usage issue (pause);
            // plain per-model rate limits are model-side (skip that model).
            "key" in text && ("quota" in text || "usage" in text || "exhausted" in text ||
                "limit reached" in text || "out of" in text) -> BeaverErrorKind.KEY_OR_QUOTA
            else -> BeaverErrorKind.QUOTA
        }
        400, 404, 422 -> BeaverErrorKind.BAD_REQUEST
        else -> BeaverErrorKind.TRANSIENT
    }
}

/** Extracts the outermost JSON object from model output (fences/prose tolerant). */
fun extractJsonObject(raw: String): String {
    var text = raw.trim()
    if (text.startsWith("```")) {
        text = text.removePrefix("```json").removePrefix("```")
            .trimEnd().removeSuffix("```").trim()
    }
    val first = text.indexOf('{')
    val last = text.lastIndexOf('}')
    return if (first >= 0 && last > first) text.substring(first, last + 1) else text
}

object BeaverNetModels {
    const val GLM_STEAM = "iamroot/vllm8000-reasoning/GLM-Steam-320B-A18B-v2"
    const val DEEPSEEK_FLASH = "blue/DeepSeek-V4.1-Flash"
    const val ARTEMIS = "Sheer/Artemis-31B-1.2-Q8"
    const val ORNITH = "Cgg507/ornith-1.5-35b-a3b-reap20-v3"

    /** Fallback order for every text request, most preferred first. */
    val preferred: List<String> = listOf(GLM_STEAM, DEEPSEEK_FLASH, ARTEMIS, ORNITH)

    /** Models verified to accept image input (checked against GET /v1/models). */
    val visionCapable: Set<String> = setOf(GLM_STEAM, DEEPSEEK_FLASH)

    /**
     * Context windows reported by BeaverNet. GLM is intentionally first for
     * quick, small prompts, but long-memory prompts must skip it instead of
     * burning a failed attempt.
     */
    val contextWindowTokens: Map<String, Int> = mapOf(
        GLM_STEAM to 32_000,
        DEEPSEEK_FLASH to 1_048_576,
        ARTEMIS to 109_000,
        // Not advertised reliably; use a conservative value that still handles memory.
        ORNITH to 65_536
    )

    /** "iamroot/vllm8000-reasoning/GLM-..." -> "vllm8000-reasoning/GLM-..." (queue endpoint naming). */
    fun bareName(modelId: String): String = modelId.substringAfter('/', modelId)

    fun isQueueBusy(waitingForSlot: Int, activeCount: Int, maxConcurrency: Int, full: Boolean): Boolean =
        full || waitingForSlot > 0 || (maxConcurrency > 0 && activeCount >= maxConcurrency)

    /** Conservative character-based estimate; English is ~4 chars per token. */
    fun estimatePromptTokens(vararg text: String): Int =
        text.sumOf { it.length } / 4 + 128

    fun fitsContext(model: String, promptTokens: Int, maxOutputTokens: Int): Boolean {
        val window = contextWindowTokens[model] ?: 32_000
        return promptTokens + maxOutputTokens + 512 <= window
    }

    /**
     * Models to try for one request, in order. The first-choice GLM model is
     * skipped entirely while its upstream queue is busy; vision-incapable
     * models are skipped when the request includes an image; and models whose
     * context is too small for this prompt+output are skipped before the call.
     */
    fun orderedModels(
        hasImage: Boolean,
        queuedBareModels: Set<String>,
        promptTokens: Int = 0,
        maxOutputTokens: Int = 0
    ): List<String> =
        preferred.filter { model ->
            (!hasImage || model in visionCapable) &&
                !(model == GLM_STEAM && bareName(model) in queuedBareModels) &&
                (promptTokens <= 0 || fitsContext(model, promptTokens, maxOutputTokens))
        }

    /** Drops models still inside a rate-limit cooldown (see BeaverNetClient). */
    fun filterUnavailable(
        models: List<String>,
        unavailableUntilMs: Map<String, Long>,
        nowMs: Long
    ): List<String> = models.filter { model -> (unavailableUntilMs[model] ?: 0L) <= nowMs }
}

/**
 * Minimal OpenAI-compatible client for BeaverNet (https://net.beaverai.org/v1).
 *
 * Failure handling, per request:
 *  - Model-side failures (per-model rate limit, queue full, provider block,
 *    model gone) mark that model unavailable for a cooldown and move on to
 *    the next model in [BeaverNetModels.preferred].
 *  - Key-side failures (rejected key, key usage/quota exhausted) *pause* the
 *    request: [keyIssuePauseHandler] shows a dialog asking the user to
 *    re-check/reset their key; when it returns, the same request retries
 *    (up to [MAX_KEY_PAUSES_PER_REQUEST] pauses, then it gives up).
 *  - The first-choice GLM model is also skipped pre-emptively while its
 *    upstream queue is busy (cached GET /v1/queue snapshot).
 */
class BeaverNetClient(
    private val apiKeyProvider: suspend () -> String,
    private val keyIssuePauseHandler: suspend (String) -> Unit = {}
) {

    private class BeaverHttpException(
        val kind: BeaverErrorKind,
        val httpCode: Int,
        val retryAfterSeconds: Long?,
        detail: String = ""
    ) : IOException(("HTTP $httpCode $detail").trim())

    /** One model's failure, keeping the underlying cause for the aggregate error. */
    private data class ModelFailure(val model: String, val kind: BeaverErrorKind, val detail: String)

    private fun BeaverHttpException.failureDetail(): String = message ?: "HTTP $httpCode"

    private fun Throwable.failureDetail(): String =
        "${javaClass.simpleName}${message?.let { ": $it" } ?: ""}".take(160)

    private var queuedModelsCache: Set<String> = emptySet()
    private var queuedModelsCacheAtMs = 0L

    private val unavailableLock = Any()
    private val unavailableUntilMs = mutableMapOf<String, Long>()

    suspend fun completeJson(
        system: String,
        userPrompt: String,
        imageBitmap: Bitmap? = null,
        maxTokens: Int = 4096
    ): String {
        var pausesLeft = MAX_KEY_PAUSES_PER_REQUEST
        val failures = mutableListOf<ModelFailure>()
        val promptTokens = BeaverNetModels.estimatePromptTokens(system, userPrompt)

        while (true) {
            val key = apiKeyProvider().trim()
            if (key.isBlank()) {
                if (pausesLeft > 0) {
                    pausesLeft--
                    keyIssuePauseHandler(MISSING_KEY_MESSAGE)
                    continue
                }
                throw MissingBeaverApiKeyException()
            }

            failures.clear()
            val models = orderedModels(
                hasImage = imageBitmap != null,
                promptTokens = promptTokens,
                maxOutputTokens = maxTokens
            )
            if (models.isEmpty()) {
                throw BeaverNetException(
                    "All BeaverNet models are currently rate-limited, queued, unavailable, " +
                        "or have too small a context for this request. Try again in a few minutes."
                )
            }
            val messages = listOf(
                BeaverChatMessage("system", system),
                BeaverChatMessage("user", userPrompt)
            )
            var retryAfterPause = false

            for (model in models) {
                try {
                    val content = withTimeout(ATTEMPT_TIMEOUT_MS) {
                        postChatCompletion(model, key, messages, imageBitmap, maxTokens)
                    }
                    return extractJsonObject(content)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: BeaverHttpException) {
                    Log.w(TAG, "BeaverNet model $model failed (${e.kind})", e)
                    failures += ModelFailure(model, e.kind, e.failureDetail())
                    when (e.kind) {
                        BeaverErrorKind.KEY_OR_QUOTA -> {
                            if (pausesLeft > 0) {
                                pausesLeft--
                                keyIssuePauseHandler(keyIssueMessage(e.httpCode))
                                retryAfterPause = true
                                break
                            }
                            throw BeaverUsageExhaustedException(
                                "the key still has no usage after being re-checked"
                            )
                        }
                        BeaverErrorKind.QUOTA ->
                            markUnavailable(model, e.retryAfterSeconds ?: DEFAULT_MODEL_COOLDOWN_SEC)
                        BeaverErrorKind.QUEUE_FULL ->
                            markUnavailable(model, e.retryAfterSeconds ?: 30L)
                        BeaverErrorKind.BLOCKED_BY_PROVIDER ->
                            markUnavailable(model, e.retryAfterSeconds ?: 60L)
                        BeaverErrorKind.BAD_REQUEST ->
                            markUnavailable(model, e.retryAfterSeconds ?: 300L)
                        BeaverErrorKind.TRANSIENT -> Unit
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "BeaverNet model $model failed (TRANSIENT)", e)
                    failures += ModelFailure(model, BeaverErrorKind.TRANSIENT, e.failureDetail())
                }
            }
            if (!retryAfterPause) {
                throw aggregateFailure(failures)
            }
            // User pressed Continue in the key dialog: retry the whole request.
        }
    }

    suspend fun streamChat(
        messages: List<BeaverChatMessage>,
        onPartial: (String) -> Unit
    ): String {
        var pausesLeft = MAX_KEY_PAUSES_PER_REQUEST
        val failures = mutableListOf<ModelFailure>()
        val promptTokens = BeaverNetModels.estimatePromptTokens(
            messages.joinToString("\n") { it.content }
        )

        while (true) {
            val key = apiKeyProvider().trim()
            if (key.isBlank()) {
                if (pausesLeft > 0) {
                    pausesLeft--
                    keyIssuePauseHandler(MISSING_KEY_MESSAGE)
                    continue
                }
                throw MissingBeaverApiKeyException()
            }

            failures.clear()
            val models = orderedModels(
                hasImage = false,
                promptTokens = promptTokens,
                maxOutputTokens = STREAM_OUTPUT_RESERVE_TOKENS
            )
            if (models.isEmpty()) {
                throw BeaverNetException(
                    "All BeaverNet models are currently rate-limited, queued, unavailable, " +
                        "or have too small a context for this request. Try again in a few minutes."
                )
            }
            var retryAfterPause = false

            for (model in models) {
                val buffer = StringBuilder()
                var receivedDelta = false
                try {
                    withTimeout(ATTEMPT_TIMEOUT_MS) {
                        streamChatCompletion(model, key, messages) { delta ->
                            receivedDelta = true
                            buffer.append(delta)
                            onPartial(buffer.toString())
                        }
                    }
                    return buffer.toString().trim()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: BeaverHttpException) {
                    Log.w(TAG, "BeaverNet model $model failed (${e.kind})", e)
                    failures += ModelFailure(model, e.kind, e.failureDetail())
                    when (e.kind) {
                        BeaverErrorKind.KEY_OR_QUOTA -> {
                            // Pausing/retrying mid-reply would restart text the user already saw.
                            if (receivedDelta) {
                                throw BeaverUsageExhaustedException(
                                    "the key ran out of usage mid-reply; send the message again after re-checking it"
                                )
                            }
                            if (pausesLeft > 0) {
                                pausesLeft--
                                keyIssuePauseHandler(keyIssueMessage(e.httpCode))
                                retryAfterPause = true
                                break
                            }
                            throw BeaverUsageExhaustedException(
                                "the key still has no usage after being re-checked"
                            )
                        }
                        BeaverErrorKind.QUOTA ->
                            if (!receivedDelta) {
                                markUnavailable(model, e.retryAfterSeconds ?: DEFAULT_MODEL_COOLDOWN_SEC)
                            }
                        BeaverErrorKind.QUEUE_FULL ->
                            if (!receivedDelta) markUnavailable(model, e.retryAfterSeconds ?: 30L)
                        BeaverErrorKind.BLOCKED_BY_PROVIDER ->
                            if (!receivedDelta) markUnavailable(model, e.retryAfterSeconds ?: 60L)
                        BeaverErrorKind.BAD_REQUEST ->
                            if (!receivedDelta) markUnavailable(model, e.retryAfterSeconds ?: 300L)
                        BeaverErrorKind.TRANSIENT -> Unit
                    }
                    if (receivedDelta) throw aggregateFailure(failures)
                } catch (e: Exception) {
                    Log.w(TAG, "BeaverNet model $model failed (TRANSIENT)", e)
                    failures += ModelFailure(model, BeaverErrorKind.TRANSIENT, e.failureDetail())
                    if (receivedDelta) throw aggregateFailure(failures)
                }
            }
            if (!retryAfterPause) {
                throw aggregateFailure(failures)
            }
        }
    }

    // --- Model cooldowns --------------------------------------------------------

    private fun markUnavailable(model: String, cooldownSeconds: Long) {
        val until = System.currentTimeMillis() + cooldownSeconds.coerceIn(15L, 600L) * 1000L
        synchronized(unavailableLock) {
            unavailableUntilMs[model] = until
        }
    }

    private fun unavailableSnapshot(): Map<String, Long> = synchronized(unavailableLock) {
        unavailableUntilMs.toMap()
    }

    // --- Errors -----------------------------------------------------------------

    private fun keyIssueMessage(httpCode: Int): String =
        "BeaverNet rejected this request as a key usage issue (HTTP $httpCode). " +
            "Generation is paused, so re-check your BeaverNet key/usage at net.beaverai.org " +
            "(reset it or paste a key with usage left), then press Continue to resume. " +
            "Cancelling stops this generation; anything already generated stays saved."

    private fun aggregateFailure(failures: List<ModelFailure>): Exception {
        if (failures.isEmpty()) {
            return BeaverNetException("No BeaverNet model is available for this request.")
        }
        return BeaverNetException(
            "BeaverNet request failed on all ${failures.size} model(s) " +
                failures.joinToString { "${it.model} (${it.kind}: ${it.detail})" } + "."
        )
    }

    // --- Queue pre-check --------------------------------------------------------

    /**
     * Bare names of models whose upstream currently has a queue/slot wait.
     * GET /v1/queue needs no key. Cached briefly; any failure just means
     * "unknown", in which case no model is skipped on queue grounds.
     */
    private suspend fun fetchQueuedBareModels(): Set<String> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (now - queuedModelsCacheAtMs < QUEUE_CACHE_TTL_MS) {
            return@withContext queuedModelsCache
        }
        val busy = mutableSetOf<String>()
        try {
            val connection = openConnection(QUEUE_URL, bearerKey = null)
            connection.requestMethod = "GET"
            connection.connect()
            if (connection.responseCode in 200..299) {
                val root = JSONObject(readBody(connection))
                val entries = root.optJSONArray("data") ?: JSONArray()
                for (i in 0 until entries.length()) {
                    val entry = entries.optJSONObject(i) ?: continue
                    val entryFull = entry.optBoolean("full", false)
                    val models = entry.optJSONArray("models") ?: continue
                    for (j in 0 until models.length()) {
                        val model = models.optJSONObject(j) ?: continue
                        val bare = model.optString("model").trim()
                        if (bare.isBlank()) continue
                        if (BeaverNetModels.isQueueBusy(
                                waitingForSlot = model.optInt("waitingForSlot", 0),
                                activeCount = model.optInt("activeCount", 0),
                                maxConcurrency = model.optInt("maxConcurrency", 0),
                                full = entryFull
                            )
                        ) {
                            busy += bare
                        }
                    }
                }
            }
            connection.disconnect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Unknown queue state: fall through with whatever we have (possibly empty).
        }
        queuedModelsCache = busy
        queuedModelsCacheAtMs = now
        busy
    }

    private suspend fun orderedModels(
        hasImage: Boolean,
        promptTokens: Int,
        maxOutputTokens: Int
    ): List<String> {
        val curated = BeaverNetModels.orderedModels(
            hasImage = hasImage,
            queuedBareModels = fetchQueuedBareModels(),
            promptTokens = promptTokens,
            maxOutputTokens = maxOutputTokens
        )
        return BeaverNetModels.filterUnavailable(
            curated, unavailableSnapshot(), System.currentTimeMillis()
        )
    }

    // --- HTTP -------------------------------------------------------------------

    // Blocking socket IO: must not run on the caller's (main) dispatcher, or
    // Android throws NetworkOnMainThreadException before anything is sent.
    private suspend fun postChatCompletion(
        model: String,
        key: String,
        messages: List<BeaverChatMessage>,
        imageBitmap: Bitmap?,
        maxTokens: Int
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", buildMessages(messages, imageBitmap))
            put("max_tokens", maxTokens)
            put("stream", false)
            put("response_format", JSONObject().put("type", "json_object"))
        }
        val connection = openConnection(CHAT_COMPLETIONS_URL, bearerKey = key)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        connection.connect()
        val code = connection.responseCode
        if (code !in 200..299) {
            val errorBody = readErrorBody(connection)
            val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            connection.disconnect()
            throw BeaverHttpException(
                classifyBeaverError(code, errorBody, retryAfter), code, retryAfter
            )
        }
        val text = readBody(connection)
        connection.disconnect()
        val root = JSONObject(text)
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
        // Reasoning models can return content:null (reasoning ate the token
        // budget); opt() avoids org.json turning that into the string "null".
        val content = (choice?.optJSONObject("message")?.opt("content") as? String).orEmpty()
        if (content.isBlank()) {
            val finishReason = choice?.optString("finish_reason").orEmpty()
            throw BeaverHttpException(
                BeaverErrorKind.TRANSIENT, code, null,
                "empty content (finish_reason=$finishReason)"
            )
        }
        content
    }

    // Blocking socket IO: must not run on the caller's (main) dispatcher, or
    // Android throws NetworkOnMainThreadException before anything is sent.
    private suspend fun streamChatCompletion(
        model: String,
        key: String,
        messages: List<BeaverChatMessage>,
        onDelta: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", buildMessages(messages, null))
            put("stream", true)
            // Ask BeaverNet to report queue position as SSE comments while waiting.
            // (No response_format here: chat replies are plain text, not JSON.)
        }
        val connection = openConnection(CHAT_COMPLETIONS_URL, bearerKey = key)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "text/event-stream")
        connection.setRequestProperty("X-Queue-Updates", "1")
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        connection.connect()
        val code = connection.responseCode
        if (code !in 200..299) {
            val errorBody = readErrorBody(connection)
            val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            connection.disconnect()
            throw BeaverHttpException(
                classifyBeaverError(code, errorBody, retryAfter), code, retryAfter
            )
        }
        connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val current = line.orEmpty()
                if (!current.startsWith("data:")) continue // ": queue N ..." comments land here
                val payload = current.removePrefix("data:").trim()
                if (payload == "[DONE]" || payload.isEmpty()) break
                val event = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                val error = event.optJSONObject("error")
                if (error != null) {
                    val errorCode = error.optInt("code", 500)
                    val retryAfter = error.optLong("retry_after", 0L).takeIf { it > 0 }
                    throw BeaverHttpException(
                        classifyBeaverError(errorCode, error.toString(), retryAfter),
                        errorCode,
                        retryAfter
                    )
                }
                val delta = (event.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("delta")?.opt("content") as? String).orEmpty()
                if (delta.isNotEmpty()) onDelta(delta)
            }
        }
        connection.disconnect()
    }

    private fun buildMessages(
        messages: List<BeaverChatMessage>,
        imageBitmap: Bitmap?
    ): JSONArray {
        val array = JSONArray()
        messages.forEachIndexed { index, message ->
            val obj = JSONObject().put("role", message.role)
            if (index == messages.lastIndex && imageBitmap != null) {
                val imageUrl = "data:image/jpeg;base64,${encodeJpegBase64(imageBitmap)}"
                obj.put(
                    "content",
                    JSONArray()
                        .put(JSONObject().put("type", "text").put("text", message.content))
                        .put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", imageUrl))
                        )
                )
            } else {
                obj.put("content", message.content)
            }
            array.put(obj)
        }
        return array
    }

    private fun encodeJpegBase64(bitmap: Bitmap): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun openConnection(url: String, bearerKey: String?): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Encoding", "identity")
            if (!bearerKey.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerKey")
            }
        }

    private fun readBody(connection: HttpURLConnection): String =
        connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }

    private fun readErrorBody(connection: HttpURLConnection): String = try {
        connection.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
    } catch (e: Exception) {
        ""
    }

    private companion object {
        const val TAG = "BeaverNetClient"
        const val CHAT_COMPLETIONS_URL = "https://net.beaverai.org/v1/chat/completions"
        const val QUEUE_URL = "https://net.beaverai.org/v1/queue"
        const val USER_AGENT = "AI-Social-Media-Android"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 120_000
        const val ATTEMPT_TIMEOUT_MS = 150_000L
        const val QUEUE_CACHE_TTL_MS = 30_000L
        const val MAX_KEY_PAUSES_PER_REQUEST = 2
        const val STREAM_OUTPUT_RESERVE_TOKENS = 2048
        const val DEFAULT_MODEL_COOLDOWN_SEC = 60L
        const val MISSING_KEY_MESSAGE =
            "No BeaverNet API key has been entered yet, and text generation needs one. " +
                "Paste your key below (get one at net.beaverai.org), then press Continue " +
                "to resume this generation. Cancelling stops it."
    }
}
