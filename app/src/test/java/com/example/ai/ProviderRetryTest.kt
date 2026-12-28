package com.example.ai

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProviderRetryTest {
    @Test
    fun recoversOnEachRetryWithoutRepeatingSuccessfulWork() = runTest {
        for (failures in 1..3) {
            val start = currentTime
            val times = mutableListOf<Long>()
            val id = retryProviderRequest("submit") {
                times += currentTime - start
                if (times.size <= failures) throw ProviderHttpException(400, "bad request")
                "job"
            }
            assertEquals("job", id)
            assertEquals(listOf(0L, 1000L, 3000L, 7000L).take(failures + 1), times)
        }
    }

    @Test
    fun only400And404RetryAndTheLastErrorSurfaces() = runTest {
        for (code in listOf(400, 404, 401, 403, 422, 429, 503)) {
            val errors = mutableListOf<ProviderHttpException>()
            val result = runCatching {
                retryProviderRequest<Unit>("check") {
                    throw ProviderHttpException(code, "failed").also { errors += it }
                }
            }
            assertEquals(if (code == 400 || code == 404) 4 else 1, errors.size)
            assertSame(errors.last(), result.exceptionOrNull())
        }
    }

    @Test
    fun neverReplaysAfterFirstStreamDelta() = runTest {
        val output = StringBuilder()
        val failure = ProviderHttpException(404, "stream failure")
        val result = runCatching {
            retryProviderRequest<Unit>("stream", canReplay = { output.isEmpty() }) {
                output.append("hello")
                throw failure
            }
        }
        assertSame(failure, result.exceptionOrNull())
        assertEquals("hello", output.toString())
    }

    @Test
    fun cancellationDuringBackoffStopsImmediately() = runTest {
        var calls = 0
        val job = launch {
            retryProviderRequest<Unit>("download") {
                calls++
                throw ProviderHttpException(404, "not ready")
            }
        }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(1, calls)
        assertEquals(0L, currentTime)
    }

    @Test
    fun skipsBackoffThatWouldExceedDeadline() = runTest {
        val failure = ProviderHttpException(404, "not ready")
        val result = runCatching {
            retryProviderRequest<Unit>("status", System.currentTimeMillis() + 500) {
                throw failure
            }
        }
        assertSame(failure, result.exceptionOrNull())
        assertEquals(0L, currentTime)
    }
}
