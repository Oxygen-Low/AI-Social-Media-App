package com.example.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext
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
    const val QWEN_UNBOUND = "iamroot/vllm8002-vision/Qwen4-35B-A3B-Unbound"
    const val ORNITH = "Cgg507/ornith-1.5-35b-a3b-reap20-v3"

    /** Fallback order for every text request, most preferred first. */
    val preferred: List<String> = listOf(GLM_STEAM, QWEN_UNBOUND, ORNITH)

    /** Models verified to accept image input (checked against GET /v1/models). */
    val visionCapable: Set<String> = setOf(GLM_STEAM, QWEN_UNBOUND)

    /**
     * Context windows used to skip models a prompt cannot fit in. GLM is
     * intentionally first for quick, small prompts, but long-memory prompts
     * must skip it instead of burning a failed attempt. Qwen advertises 1M
     * but its capability check verified 131,072, so use the verified length.
     */
    val contextWindowTokens: Map<String, Int> = mapOf(
        GLM_STEAM to 32_000,
        QWEN_UNBOUND to 131_072,
        // Not advertised reliably; use a conservative value that still handles memory.
        ORNITH to 65_536
    )

    /** "iamroot/vllm8000-reasoning/GLM-..." -> "vllm8000-reasoning/GLM-..." (queue endpoint naming). */
    fun bareName(modelId: String): String = modelId.substringAfter('/', modelId)

    /**
     * Canonical key for matching a model against /v1/queue names, which drop
     * leading path segments: GLM's full id, its queue name
     * ("vllm8000-reasoning/GLM-..."), and its tail ("GLM-...") all map here.
     */
    fun queueMatchKey(modelId: String): String =
        modelId.trim().substringAfterLast('/').lowercase()

    /**
     * Busy means any slot occupied or anyone waiting. These upstreams have
     * a single slot, so any active generation (or a non-empty queue) means a
     * new request would only sit in the upstream queue; skip to the next
     * model instead.
     */
    fun isQueueBusy(waitingForSlot: Int, activeCount: Int, queueLength: Int, full: Boolean): Boolean =
        full || waitingForSlot > 0 || queueLength > 0 || activeCount > 0

    private fun optIntOrZero(obj: JSONObject, name: String): Int =
        if (obj.isNull(name)) 0 else obj.optInt(name, 0)

    /**
     * Match keys of busy models in a GET /v1/queue payload. Both upstream
     * (entry) and per-model counters are considered; entries may report
     * maxConcurrency as null, which is treated as 0.
     */
    fun parseBusyQueueModels(payload: String): Set<String> {
        val entries = JSONObject(payload).optJSONArray("data") ?: JSONArray()
        val busy = mutableSetOf<String>()
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            val entryQueueLength = maxOf(
                optIntOrZero(entry, "queueLength"),
                entry.optJSONArray("queue")?.length() ?: 0
            )
            val entryBusy = isQueueBusy(
                waitingForSlot = optIntOrZero(entry, "waitingForSlot"),
                activeCount = optIntOrZero(entry, "activeCount"),
                queueLength = entryQueueLength,
                full = entry.optBoolean("full", false)
            )
            val models = entry.optJSONArray("models")
            if (models == null || models.length() == 0) {
                // Entry-level-only payload: keep its model name when busy.
                val name = entry.optString("model").trim()
                if (entryBusy && name.isNotBlank()) busy += queueMatchKey(name)
                continue
            }
            for (j in 0 until models.length()) {
                val model = models.optJSONObject(j) ?: continue
                val name = model.optString("model").trim()
                if (name.isBlank()) continue
                val modelQueueLength = maxOf(
                    optIntOrZero(model, "queueLength"),
                    model.optJSONArray("queue")?.length() ?: 0
                )
                val modelBusy = isQueueBusy(
                    waitingForSlot = optIntOrZero(model, "waitingForSlot"),
                    activeCount = optIntOrZero(model, "activeCount"),
                    queueLength = modelQueueLength,
                    full = model.optBoolean("full", false)
                )
                if (entryBusy || modelBusy) busy += queueMatchKey(name)
            }
        }
        return busy
    }

    /**
     * Adds models this client already has in flight to the busy set, so a
     * concurrent request does not join the upstream queue behind them
     * instead of using the next model.
     */
    fun withInFlightModels(queuedBareModels: Set<String>, inFlightModels: Set<String>): Set<String> =
        queuedBareModels + inFlightModels

    /** True when [modelId] appears (in any naming form) in a busy-queue set. */
    fun isQueued(modelId: String, queuedBareModels: Set<String>): Boolean {
        val key = queueMatchKey(modelId)
        return queuedBareModels.any { queueMatchKey(it) == key }
    }

    /** Conservative character-based estimate; English is ~4 chars per token. */
    fun estimatePromptTokens(vararg text: String): Int =
        text.sumOf { it.length } / 4 + 128

    fun fitsContext(model: String, promptTokens: Int, maxOutputTokens: Int): Boolean {
        val window = contextWindowTokens[model] ?: 32_000
        return promptTokens + maxOutputTokens + 512 <= window
    }

    /**
     * Models to try for one request, in order. Any model whose upstream is
     * generating or has a queue is skipped entirely for this request;
     * vision-incapable models are skipped when the request includes an image;
     * and models whose context is too small for this prompt+output are
     * skipped before the call.
     */
    fun orderedModels(
        hasImage: Boolean,
        queuedBareModels: Set<String>,
        promptTokens: Int = 0,
        maxOutputTokens: Int = 0
    ): List<String> {
        // Entries may be full ids, queue names, or tails; normalize both sides.
        val queuedKeys = queuedBareModels.mapTo(mutableSetOf()) { queueMatchKey(it) }
        return preferred.filter { model ->
            (!hasImage || model in visionCapable) &&
                queueMatchKey(model) !in queuedKeys &&
                (promptTokens <= 0 || fitsContext(model, promptTokens, maxOutputTokens))
        }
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
 *  - Every model is checked against a fresh GET /v1/queue snapshot right
 *    before its attempt is sent, and skipped for this request while its
 *    upstream is generating or has a queue (including models this client
 *    already has in flight). If every candidate is queued, the request
 *    waits briefly and restarts selection from the top priority model
 *    instead of sitting in an upstream queue.
 */
class BeaverNetClient(
    private val apiKeyProvider: suspend () -> String,
    private val keyIssuePauseHandler: suspend (String) -> Unit = {}
) {

    private class BeaverHttpException(
        val kind: BeaverErrorKind,
        httpCode: Int,
        val retryAfterSeconds: Long?,
        detail: String = ""
    ) : ProviderHttpException(httpCode, ("HTTP $httpCode $detail").trim())

    /** One model's failure, keeping the underlying cause for the aggregate error. */
    private data class ModelFailure(val model: String, val kind: BeaverErrorKind, val detail: String)

    private fun BeaverHttpException.failureDetail(): String = message ?: "HTTP $httpCode"

    private fun Throwable.failureDetail(): String =
        "${javaClass.simpleName}${message?.let { ": $it" } ?: ""}".take(160)

    private val unavailableLock = Any()
    private val unavailableUntilMs = mutableMapOf<String, Long>()

    private val inFlightLock = Any()
    private val inFlightModels = mutableMapOf<String, Int>()

    /** Serializes key-issue pauses: the handler is single-shot in the UI, so
     *  two concurrent requests pausing at once would orphan one waiter. */
    private val keyPauseMutex = Mutex()

    suspend fun completeJson(
        system: String,
        userPrompt: String,
        imageBitmap: Bitmap? = null,
        maxTokens: Int = 4096
    ): String {
        var pausesLeft = MAX_KEY_PAUSES_PER_REQUEST
        val failures = mutableListOf<ModelFailure>()
        val promptTokens = BeaverNetModels.estimatePromptTokens(system, userPrompt)
        // After this long of every candidate being queued, stop avoiding
        // queues and take the top candidate anyway, so a busy period cannot
        // stall a request forever.
        var queueWaitStartedAtMs = 0L
        var forceQueueAttempt = false

        while (true) {
            val key = apiKeyProvider().trim()
            if (key.isBlank()) {
                if (pausesLeft > 0) {
                    pausesLeft--
                    pauseForKeyIssue(MISSING_KEY_MESSAGE)
                    continue
                }
                throw MissingBeaverApiKeyException()
            }

            failures.clear()
            val models = candidateModels(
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
            var attemptedAnyModel = false

            for (model in models) {
                // Fresh queue check right before this attempt is sent: a
                // queue that started on the model we just picked must not
                // slow this request down, so skip down the list instead.
                if (!forceQueueAttempt && isQueueBusyNow(model)) continue
                // Reserve atomically: a concurrent request that passed the
                // queue check too takes the next model, not this upstream.
                if (!tryMarkInFlight(model)) continue
                attemptedAnyModel = true
                try {
                    val content = withTimeout(ATTEMPT_TIMEOUT_MS) {
                        retryProviderRequest("BeaverNet completion") {
                            postChatCompletion(model, key, messages, imageBitmap, maxTokens)
                        }
                    }
                    val json = extractJsonObject(content)
                    // The envelope parsed, but the inner content must also be
                    // JSON: otherwise every downstream JSONObject(...) throws
                    // and no other model is tried.
                    try {
                        JSONObject(json)
                    } catch (jsonError: Exception) {
                        throw BeaverHttpException(
                            BeaverErrorKind.TRANSIENT, 200, null,
                            "model returned non-JSON content"
                        )
                    }
                    return json
                } catch (e: CancellationException) {
                    throw e
                } catch (e: BeaverHttpException) {
                    Log.w(TAG, "BeaverNet model $model failed (${e.kind})", e)
                    failures += ModelFailure(model, e.kind, e.failureDetail())
                    when (e.kind) {
                        BeaverErrorKind.KEY_OR_QUOTA -> {
                            if (pausesLeft > 0) {
                                pausesLeft--
                                pauseForKeyIssue(keyIssueMessage(e.httpCode))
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
                        BeaverErrorKind.BAD_REQUEST -> {
                            if (e.httpCode == 404 || e.httpCode == 410) {
                                // The model itself is gone: cool it down, next model.
                                markUnavailable(model, e.retryAfterSeconds ?: 300L)
                            } else {
                                // 400/422: this request is bad (too long,
                                // unsupported content). The same payload would
                                // fail on every model, so don't poison them all.
                                throw BeaverNetException(
                                    "BeaverNet rejected this request (HTTP ${e.httpCode}). " +
                                        "It may be too long or contain unsupported content.",
                                    e
                                )
                            }
                        }
                        BeaverErrorKind.TRANSIENT -> Unit
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "BeaverNet model $model failed (TRANSIENT)", e)
                    failures += ModelFailure(model, BeaverErrorKind.TRANSIENT, e.failureDetail())
                } finally {
                    clearInFlight(model)
                }
            }
            if (!retryAfterPause) {
                if (!attemptedAnyModel) {
                    // Every candidate (down to the bottom priority model)
                    // had a queue at its pre-send check: wait briefly, then
                    // restart selection from the top priority model.
                    val now = System.currentTimeMillis()
                    if (queueWaitStartedAtMs == 0L) queueWaitStartedAtMs = now
                    if (!forceQueueAttempt && now - queueWaitStartedAtMs >= MAX_QUEUE_WAIT_MS) {
                        // Queues never cleared: accept a queue on the top
                        // candidate instead of waiting forever.
                        forceQueueAttempt = true
                        continue
                    }
                    delay(QUEUE_RETRY_DELAY_MS)
                    continue
                }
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
        // See completeJson: cap the all-queued wait.
        var queueWaitStartedAtMs = 0L
        var forceQueueAttempt = false

        while (true) {
            val key = apiKeyProvider().trim()
            if (key.isBlank()) {
                if (pausesLeft > 0) {
                    pausesLeft--
                    pauseForKeyIssue(MISSING_KEY_MESSAGE)
                    continue
                }
                throw MissingBeaverApiKeyException()
            }

            failures.clear()
            val models = candidateModels(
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
            var attemptedAnyModel = false

            for (model in models) {
                // Fresh queue check right before this attempt is sent (see
                // completeJson); after streaming starts we never restart.
                if (!forceQueueAttempt && isQueueBusyNow(model)) continue
                if (!tryMarkInFlight(model)) continue
                attemptedAnyModel = true
                val buffer = StringBuilder()
                var receivedDelta = false
                try {
                    withTimeout(ATTEMPT_TIMEOUT_MS) {
                        retryProviderRequest("BeaverNet stream", canReplay = { !receivedDelta }) {
                            streamChatCompletion(model, key, messages) { delta ->
                                receivedDelta = true
                                buffer.append(delta)
                                // Cap full-buffer snapshots to bound copying on long replies.
                                if (buffer.length <= MAX_STREAM_SNAPSHOT_CHARS) {
                                    onPartial(buffer.toString())
                                }
                            }
                        }
                    }
                    if (!receivedDelta) {
                        throw BeaverHttpException(
                            BeaverErrorKind.TRANSIENT, 200, null, "stream returned no content"
                        )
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
                                pauseForKeyIssue(keyIssueMessage(e.httpCode))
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
                        BeaverErrorKind.BAD_REQUEST -> {
                            if (!receivedDelta && (e.httpCode == 404 || e.httpCode == 410)) {
                                markUnavailable(model, e.retryAfterSeconds ?: 300L)
                            } else if (!receivedDelta) {
                                // Request-specific 400/422: don't poison other models.
                                throw BeaverNetException(
                                    "BeaverNet rejected this request (HTTP ${e.httpCode}). " +
                                        "It may be too long or contain unsupported content.",
                                    e
                                )
                            }
                        }
                        BeaverErrorKind.TRANSIENT -> Unit
                    }
                    if (receivedDelta) throw aggregateFailure(failures)
                } catch (e: Exception) {
                    Log.w(TAG, "BeaverNet model $model failed (TRANSIENT)", e)
                    failures += ModelFailure(model, BeaverErrorKind.TRANSIENT, e.failureDetail())
                    if (receivedDelta) throw aggregateFailure(failures)
                } finally {
                    clearInFlight(model)
                }
            }
            if (!retryAfterPause) {
                if (!attemptedAnyModel) {
                    // Every candidate was queued at its pre-send check:
                    // wait briefly, then restart from the top priority model.
                    val now = System.currentTimeMillis()
                    if (queueWaitStartedAtMs == 0L) queueWaitStartedAtMs = now
                    if (!forceQueueAttempt && now - queueWaitStartedAtMs >= MAX_QUEUE_WAIT_MS) {
                        forceQueueAttempt = true
                        continue
                    }
                    delay(QUEUE_RETRY_DELAY_MS)
                    continue
                }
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

    /** Atomically reserves [model] if this client has nothing in flight on
     *  it. Reserving before the queue check closes the check-then-mark race
     *  between two concurrent requests. */
    private fun tryMarkInFlight(model: String): Boolean = synchronized(inFlightLock) {
        if ((inFlightModels[model] ?: 0) > 0) return false
        inFlightModels[model] = 1
        true
    }

    private fun clearInFlight(model: String) {
        synchronized(inFlightLock) {
            val remaining = (inFlightModels[model] ?: 1) - 1
            if (remaining <= 0) inFlightModels.remove(model) else inFlightModels[model] = remaining
        }
    }

    private fun inFlightSnapshot(): Set<String> = synchronized(inFlightLock) {
        inFlightModels.keys.toSet()
    }

    private suspend fun pauseForKeyIssue(message: String) {
        keyPauseMutex.withLock { keyIssuePauseHandler(message) }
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
     * Match keys of models whose upstream is currently generating or has a
     * queue, from GET /v1/queue (needs no key). Fetched fresh on every
     * check, never cached: a snapshot even a few seconds old could send
     * the request into a queue that has just formed. Failures are logged
     * and simply mean no model is skipped on queue grounds for this check.
     */
    private suspend fun fetchBusyQueueModels(): Set<String> = withContext(Dispatchers.IO) {
        try {
            val connection = openConnection(QUEUE_URL, bearerKey = null)
            connection.requestMethod = "GET"
            connection.connectTimeout = QUEUE_TIMEOUT_MS
            connection.readTimeout = QUEUE_TIMEOUT_MS
            try {
                connection.connect()
                val code = connection.responseCode
                if (code !in 200..299) {
                    Log.w(TAG, "BeaverNet queue pre-check failed with HTTP $code")
                    return@withContext emptySet()
                }
                BeaverNetModels.parseBusyQueueModels(readBody(connection))
            } finally {
                connection.disconnect()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "BeaverNet queue pre-check failed", e)
            emptySet()
        }
    }

    /**
     * Candidates for one request in priority order, ignoring queues (those
     * are checked per attempt in [isQueueBusyNow]): vision/context fit plus
     * rate-limit cooldowns already expired are applied here.
     */
    private fun candidateModels(
        hasImage: Boolean,
        promptTokens: Int,
        maxOutputTokens: Int
    ): List<String> {
        val curated = BeaverNetModels.orderedModels(
            hasImage = hasImage,
            queuedBareModels = emptySet(),
            promptTokens = promptTokens,
            maxOutputTokens = maxOutputTokens
        )
        return BeaverNetModels.filterUnavailable(
            curated, unavailableSnapshot(), System.currentTimeMillis()
        )
    }

    /**
     * Fresh queue check for one model, called right before its attempt is
     * sent. Models this client already has in flight count as busy too.
     */
    private suspend fun isQueueBusyNow(model: String): Boolean {
        val busy = BeaverNetModels.withInFlightModels(
            fetchBusyQueueModels(), inFlightSnapshot()
        )
        return BeaverNetModels.isQueued(model, busy)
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
        // Cancellation (attempt timeout, user leaving) must interrupt a thread
        // parked in a blocking socket read: disconnecting closes the socket.
        val cancellationHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            // Cancelled or timed out: close the socket so a blocked read returns.
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            connection.connect()
            val code = connection.responseCode
            if (code !in 200..299) {
                val errorBody = readErrorBody(connection)
                val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                throw BeaverHttpException(
                    classifyBeaverError(code, errorBody, retryAfter), code, retryAfter
                )
            }
            val text = readBody(connection)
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
        } finally {
            cancellationHandle?.dispose()
            runCatching { connection.disconnect() }
        }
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
            // Bound the reply: context fitting reserved this much output.
            put("max_tokens", STREAM_OUTPUT_RESERVE_TOKENS)
            // Ask BeaverNet to report queue position as SSE comments while waiting.
            // (No response_format here: chat replies are plain text, not JSON.)
        }
        val connection = openConnection(CHAT_COMPLETIONS_URL, bearerKey = key)
        // Cancellation must interrupt a blocked read (see postChatCompletion).
        val cancellationHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            // Cancelled or timed out: close the socket so a blocked read returns.
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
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
                throw BeaverHttpException(
                    classifyBeaverError(code, errorBody, retryAfter), code, retryAfter
                )
            }
            var sawTerminal = false
            var sawDelta = false
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val current = line.orEmpty()
                    if (!current.startsWith("data:")) continue // ": queue N ..." comments land here
                    val payload = current.removePrefix("data:").trim()
                    if (payload == "[DONE]") {
                        sawTerminal = true
                        break
                    }
                    if (payload.isEmpty()) continue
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
                    val choice = event.optJSONArray("choices")?.optJSONObject(0)
                    if (!choice?.optString("finish_reason").isNullOrBlank()) sawTerminal = true
                    val delta = (choice?.optJSONObject("delta")?.opt("content") as? String).orEmpty()
                    if (delta.isNotEmpty()) {
                        sawDelta = true
                        onDelta(delta)
                    }
                }
            }
            // EOF without [DONE]/finish_reason is a truncated reply, not a
            // success: surface it so the caller can fall back or report it.
            if (!sawTerminal) {
                throw BeaverHttpException(
                    BeaverErrorKind.TRANSIENT, code, null,
                    if (sawDelta) "stream ended before completion" else "empty stream"
                )
            }
        } finally {
            cancellationHandle?.dispose()
            runCatching { connection.disconnect() }
        }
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
        // A failed/recycled-bitmap encode would send an empty image and get a
        // 400 that then looks like a bad request for the whole payload.
        if (bitmap.isRecycled || !bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) {
            throw BeaverNetException("Could not encode the attached image.")
        }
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
        const val QUEUE_RETRY_DELAY_MS = 2_000L
        const val MAX_QUEUE_WAIT_MS = 30_000L
        const val QUEUE_TIMEOUT_MS = 5_000
        const val MAX_KEY_PAUSES_PER_REQUEST = 2
        const val STREAM_OUTPUT_RESERVE_TOKENS = 2048
        const val MAX_STREAM_SNAPSHOT_CHARS = 100_000
        const val DEFAULT_MODEL_COOLDOWN_SEC = 60L
        const val MISSING_KEY_MESSAGE =
            "No BeaverNet API key has been entered yet, and text generation needs one. " +
                "Paste your key below (get one at net.beaverai.org), then press Continue " +
                "to resume this generation. Cancelling stops it."
    }
}
