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
                BeaverNetModels.QWEN_UNBOUND,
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
        assertEquals(BeaverNetModels.QWEN_UNBOUND, ordered.first())
    }

    @Test
    fun `any queued model is skipped for this request`() {
        // Middle model queued: go down the list around it.
        val queuedMiddle = setOf(BeaverNetModels.bareName(BeaverNetModels.QWEN_UNBOUND))
        assertEquals(
            listOf(BeaverNetModels.GLM_STEAM, BeaverNetModels.ORNITH),
            BeaverNetModels.orderedModels(hasImage = false, queuedBareModels = queuedMiddle)
        )

        // Top two queued: only the bottom priority model remains.
        val queuedTopTwo = setOf(
            BeaverNetModels.bareName(BeaverNetModels.GLM_STEAM),
            BeaverNetModels.bareName(BeaverNetModels.QWEN_UNBOUND)
        )
        assertEquals(
            listOf(BeaverNetModels.ORNITH),
            BeaverNetModels.orderedModels(hasImage = false, queuedBareModels = queuedTopTwo)
        )

        // Every model queued: no queue-free candidate (the client waits and
        // restarts selection from the top instead of joining a queue).
        val queuedAll = BeaverNetModels.preferred.map { BeaverNetModels.bareName(it) }.toSet()
        assertTrue(
            BeaverNetModels.orderedModels(hasImage = false, queuedBareModels = queuedAll).isEmpty()
        )
        assertTrue(BeaverNetModels.isQueued(BeaverNetModels.ORNITH, queuedAll))
        assertFalse(BeaverNetModels.isQueued(BeaverNetModels.ORNITH, emptySet()))
    }

    @Test
    fun `image requests only use vision-capable models`() {
        val ordered = BeaverNetModels.orderedModels(hasImage = true, queuedBareModels = emptySet())
        assertEquals(
            listOf(BeaverNetModels.GLM_STEAM, BeaverNetModels.QWEN_UNBOUND),
            ordered
        )
    }

    @Test
    fun `long memory prompts skip models with a small context window`() {
        assertEquals(
            listOf(
                BeaverNetModels.QWEN_UNBOUND,
                BeaverNetModels.ORNITH
            ),
            BeaverNetModels.orderedModels(
                hasImage = false,
                queuedBareModels = emptySet(),
                promptTokens = 30_000,
                maxOutputTokens = 4_096
            )
        )

        assertEquals(
            listOf(BeaverNetModels.QWEN_UNBOUND),
            BeaverNetModels.orderedModels(
                hasImage = false,
                queuedBareModels = emptySet(),
                promptTokens = 100_000,
                maxOutputTokens = 4_096
            )
        )
    }

    @Test
    fun `large image prompts keep only vision models that fit`() {
        assertEquals(
            listOf(BeaverNetModels.QWEN_UNBOUND),
            BeaverNetModels.orderedModels(
                hasImage = true,
                queuedBareModels = emptySet(),
                promptTokens = 30_000,
                maxOutputTokens = 8_192
            )
        )
    }

    @Test
    fun `prompt token estimate grows with characters`() {
        val small = BeaverNetModels.estimatePromptTokens("hello")
        val large = BeaverNetModels.estimatePromptTokens("x".repeat(40_000))
        assertTrue(large > small)
        assertEquals(10_128, large)
    }

    @Test
    fun `d20 references are stripped from saved prose`() {
        assertEquals(
            "The crowd gasped at a dramatic turn before the applause.",
            stripD20References("The crowd gasped at a critical success before the applause.")
        )
        assertEquals(
            "It was a dramatic turn, and the shop noticed.",
            stripD20References("It was rolled a 15, and the shop noticed.")
        )
        assertFalse(stripD20References("The d20 result was 15/20.").contains("d20"))
        assertFalse(stripD20References("The d20 result was 15/20.").contains("15/20"))
    }

    @Test
    fun `rate-limited models are filtered out during cooldown only`() {
        val now = 1_000_000L
        val unavailable = mapOf(
            BeaverNetModels.GLM_STEAM to now + 60_000L,
            BeaverNetModels.QWEN_UNBOUND to now - 1L
        )
        val filtered = BeaverNetModels.filterUnavailable(
            BeaverNetModels.preferred, unavailable, now
        )
        assertFalse(BeaverNetModels.GLM_STEAM in filtered)
        assertTrue(BeaverNetModels.QWEN_UNBOUND in filtered)
        assertEquals(2, filtered.size)
    }

    @Test
    fun `queue busy detection covers generating, queue, waiting slots, and full`() {
        assertTrue(BeaverNetModels.isQueueBusy(1, 0, 0, false))
        assertTrue(BeaverNetModels.isQueueBusy(0, 1, 0, false))
        assertTrue(BeaverNetModels.isQueueBusy(0, 0, 3, false))
        assertTrue(BeaverNetModels.isQueueBusy(0, 0, 0, true))
        assertFalse(BeaverNetModels.isQueueBusy(0, 0, 0, false))
    }

    @Test
    fun `real queue payload marks GLM busy and it is skipped`() {
        // Shape of GET /v1/queue when GLM is generating with requests waiting.
        val payload = """{"data":[
          {"upstreamId":"7a4a","maxConcurrency":null,"activeCount":1,"queueLength":2,
           "queue":[{"position":1},{"position":2}],"waitingForSlot":2,"full":false,
           "models":[{"model":"vllm8000-reasoning/GLM-Steam-320B-A18B-v2",
                      "maxConcurrency":1,"activeCount":1,"waitingForSlot":2}],
           "name":"r00t"},
          {"upstreamId":"idle","maxConcurrency":null,"activeCount":0,"queueLength":0,
           "queue":[],"waitingForSlot":0,"full":false,"models":[],"name":"Idle"}
        ]}"""
        val busy = BeaverNetModels.parseBusyQueueModels(payload)
        assertEquals(setOf(BeaverNetModels.queueMatchKey(BeaverNetModels.GLM_STEAM)), busy)

        val ordered = BeaverNetModels.orderedModels(hasImage = false, queuedBareModels = busy)
        assertFalse(BeaverNetModels.GLM_STEAM in ordered)
        assertEquals(BeaverNetModels.QWEN_UNBOUND, ordered.first())
    }

    @Test
    fun `GLM is skipped while it is generating even with no queue`() {
        val payload = """{"data":[{"models":[{"model":"vllm8000-reasoning/GLM-Steam-320B-A18B-v2",
          "maxConcurrency":8,"activeCount":1,"waitingForSlot":0}]}]}"""
        val busy = BeaverNetModels.parseBusyQueueModels(payload)
        assertFalse(
            BeaverNetModels.GLM_STEAM in
                BeaverNetModels.orderedModels(hasImage = false, queuedBareModels = busy)
        )
    }

    @Test
    fun `GLM is skipped based on upstream queue counters alone`() {
        val payload = """{"data":[{"waitingForSlot":2,"queueLength":2,
          "models":[{"model":"vllm8000-reasoning/GLM-Steam-320B-A18B-v2",
                     "maxConcurrency":1,"activeCount":0,"waitingForSlot":0}]}]}"""
        val busy = BeaverNetModels.parseBusyQueueModels(payload)
        assertTrue(BeaverNetModels.queueMatchKey(BeaverNetModels.GLM_STEAM) in busy)
    }

    @Test
    fun `GLM queue matching accepts full, queue, and tail names`() {
        val forms = listOf(
            BeaverNetModels.GLM_STEAM,
            BeaverNetModels.bareName(BeaverNetModels.GLM_STEAM),
            "GLM-Steam-320B-A18B-v2"
        )
        for (form in forms) {
            assertFalse(
                "form=$form",
                BeaverNetModels.GLM_STEAM in BeaverNetModels.orderedModels(
                    hasImage = false, queuedBareModels = setOf(form)
                )
            )
        }
    }

    @Test
    fun `models are skipped while another request from this client is in flight`() {
        val queued = BeaverNetModels.withInFlightModels(
            emptySet(),
            setOf(BeaverNetModels.GLM_STEAM, BeaverNetModels.QWEN_UNBOUND)
        )
        val ordered = BeaverNetModels.orderedModels(hasImage = false, queuedBareModels = queued)
        assertFalse(BeaverNetModels.GLM_STEAM in ordered)
        assertFalse(BeaverNetModels.QWEN_UNBOUND in ordered)
        assertEquals(listOf(BeaverNetModels.ORNITH), ordered)
        assertTrue(
            BeaverNetModels.GLM_STEAM in BeaverNetModels.orderedModels(
                hasImage = false,
                queuedBareModels = BeaverNetModels.withInFlightModels(emptySet(), emptySet())
            )
        )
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
