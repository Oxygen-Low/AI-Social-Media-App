package com.example.ai

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.util.logging.Logger

internal open class ProviderHttpException(val httpCode: Int, message: String) : IOException(message) {
    val isRetryableRequestError: Boolean get() = httpCode == 400 || httpCode == 404
}

private val retryLogger = Logger.getLogger("ProviderRetry")
private val retryDelaysMs = longArrayOf(1_000L, 2_000L, 4_000L)

/** Retry only the failed HTTP operation, never the surrounding generation. */
internal suspend fun <T> retryProviderRequest(
    operation: String,
    deadlineMs: Long = Long.MAX_VALUE,
    canReplay: () -> Boolean = { true },
    request: suspend () -> T
): T {
    var retries = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        try {
            return request()
        } catch (e: ProviderHttpException) {
            if (!e.isRetryableRequestError || !canReplay()) throw e
            val waitMs = retryDelaysMs.getOrNull(retries) ?: throw e
            if (System.currentTimeMillis() + waitMs >= deadlineMs) throw e
            retries++
            retryLogger.info("$operation HTTP ${e.httpCode}, retry $retries/${retryDelaysMs.size} in $waitMs ms")
            delay(waitMs)
            if (System.currentTimeMillis() >= deadlineMs) throw e
        }
    }
}
