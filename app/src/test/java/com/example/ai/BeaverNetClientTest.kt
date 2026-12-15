package com.example.ai

import com.example.data.local.GenerationProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeaverNetClientTest {

    @Test
    fun `models are tried in the preferred fallback order`() {
        assertEquals(
            listOf(
                BeaverNetModels.GLM_STEAM,
                BeaverNetModels.DEEPSEEK_FLASH,
                BeaverNetModels.ARTEMIS,
                BeaverNetModels.ORNITH
            ),
            BeaverNetModels.orderedModels(hasImage = false, queuedBareModels = emptySet())
        )
    }

    @Test
    fun `first model is skipped while its queue is busy`() {
        val queued = setOf(BeaverNetModels.bareName(BeaverNetModels.GLM_STEAM))
        val ordered = BeaverNetModels.orderedModels(hasImage = false, queuedBareModels = queued)
        assertFalse(BeaverNetModels.GLM_STEAM in ordered)
        assertEquals(BeaverNetModels.DEEPSEEK_FLASH, ordered.first())
    }

    @Test
    fun `image requests only use vision-capable models`() {
        val ordered = BeaverNetModels.orderedModels(hasImage = true, queuedBareModels = emptySet())
        assertEquals(
            listOf(BeaverNetModels.GLM_STEAM, BeaverNetModels.DEEPSEEK_FLASH),
            ordered
        )
    }

    @Test
    fun `rate-limited models are filtered out during cooldown only`() {
        val now = 1_000_000L
        val unavailable = mapOf(
            BeaverNetModels.GLM_STEAM to now + 60_000L,
            BeaverNetModels.DEEPSEEK_FLASH to now - 1L
        )
        val filtered = BeaverNetModels.filterUnavailable(
            BeaverNetModels.preferred, unavailable, now
        )
        assertFalse(BeaverNetModels.GLM_STEAM in filtered)
        assertTrue(BeaverNetModels.DEEPSEEK_FLASH in filtered)
        assertEquals(3, filtered.size)
    }

    @Test
    fun `queue busy detection covers waiting slots and full concurrency`() {
        assertTrue(BeaverNetModels.isQueueBusy(1, 0, 8, false))
        assertTrue(BeaverNetModels.isQueueBusy(0, 8, 8, false))
        assertTrue(BeaverNetModels.isQueueBusy(0, 0, 0, true))
        assertFalse(BeaverNetModels.isQueueBusy(0, 1, 8, false))
        assertFalse(BeaverNetModels.isQueueBusy(0, 0, 0, false))
    }

    @Test
    fun `error classification separates key usage from model-side limits`() {
        // Key-usage issues pause generation and ask the user to re-check the key.
        assertEquals(
            BeaverErrorKind.KEY_OR_QUOTA,
            classifyBeaverError(401, "invalid API key", null)
        )
        assertEquals(
            BeaverErrorKind.KEY_OR_QUOTA,
            classifyBeaverError(429, "Your API key has reached its usage quota", 3600)
        )
        assertEquals(
            BeaverErrorKind.KEY_OR_QUOTA,
            classifyBeaverError(403, "quota exhausted for this key", null)
        )
        // Model-side issues just skip that model.
        assertEquals(
            BeaverErrorKind.QUOTA,
            classifyBeaverError(429, "rate limit exceeded for this model", 10)
        )
        assertEquals(
            BeaverErrorKind.QUEUE_FULL,
            classifyBeaverError(429, "too many requests waiting in queue", 5)
        )
        assertEquals(
            BeaverErrorKind.BLOCKED_BY_PROVIDER,
            classifyBeaverError(403, """{"code":"blocked_by_provider"}""", null)
        )
        assertEquals(
            BeaverErrorKind.BAD_REQUEST,
            classifyBeaverError(404, "model not found", null)
        )
        assertEquals(
            BeaverErrorKind.TRANSIENT,
            classifyBeaverError(503, "upstream unavailable", null)
        )
    }

    @Test
    fun `json extraction strips fences and surrounding prose`() {
        assertEquals("""{"a":1}""", extractJsonObject("""{"a":1}"""))
        assertEquals("""{"a":1}""", extractJsonObject("```json\n{\"a\":1}\n```"))
        assertEquals("""{"a":1}""", extractJsonObject("Here you go: {\"a\":1} done"))
    }

    @Test
    fun `generation progress reports left counts and fractions`() {
        val progress = GenerationProgress(
            textDone = 7, textTotal = 10, imagesDone = 1, imagesTotal = 4, isTextPhase = true
        )
        assertEquals(3, progress.textLeft)
        assertEquals(3, progress.imagesLeft)
        assertEquals(0.7f, progress.textFraction!!, 0.001f)
        assertEquals(0.25f, progress.imagesFraction!!, 0.001f)

        val unknown = GenerationProgress(textDone = 0, textTotal = null)
        assertNull(unknown.textLeft)
        assertNull(unknown.textFraction)
        assertNull(unknown.imagesFraction)
    }
}
