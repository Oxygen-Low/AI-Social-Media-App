package com.example.ai

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class AiHordeClientTest {
    private class Response(url: URL, val code: Int, val body: String = "") : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = code
        val requestBody = ByteArrayOutputStream()
        override fun getOutputStream() = requestBody
        override fun getInputStream() = body.byteInputStream()
        override fun getErrorStream() = body.byteInputStream()
    }

    @Test
    fun submissionUsesSmallerSquareOnlyForAnonymousKeys() = runTest {
        for (key in listOf("", "  ", " 0000000000 ", " personal-key ")) {
            val response = Response(URL("https://example.org"), 403, """{"message":"Access denied"}""")
            val client = AiHordeClient({ key }, StandardTestDispatcher(testScheduler)) { response }
            val error = runCatching { client.generateImage("test", 640, 640) }.exceptionOrNull()
            assertEquals(403, (error as ProviderHttpException).httpCode)
            assertTrue(error.message.orEmpty().endsWith("Access denied"))
            val params = JSONObject(response.requestBody.toString("UTF-8")).getJSONObject("params")
            val expected = if (key.trim() == "personal-key") 640 else 512
            assertEquals(expected, params.getInt("width"))
            assertEquals(expected, params.getInt("height"))
            assertEquals(key.trim().ifBlank { "0000000000" }, response.getRequestProperty("apikey"))
        }
    }

    @Test
    fun upfrontKudosRejectionExplainsHowToRecover() = runTest {
        val client = AiHordeClient({ "" }, StandardTestDispatcher(testScheduler)) { url ->
            Response(url, 403, """{"rc":"KudosUpfront","message":"Insufficient balance"}""")
        }
        val error = runCatching { client.generateImage("test") }.exceptionOrNull()
        assertEquals(403, (error as ProviderHttpException).httpCode)
        assertTrue(error.message.orEmpty().contains("more kudos"))
        assertTrue(error.message.orEmpty().contains("Try again later"))
    }

    @Test
    fun persistentCheckFailureDoesNotRestartPollingOrResubmit() = runTest {
        val paths = mutableListOf<String>()
        val client = AiHordeClient({ "" }, StandardTestDispatcher(testScheduler)) { url ->
            paths += url.path
            if (url.path.endsWith("/async")) Response(url, 200, """{"id":"job"}""")
            else Response(url, 404)
        }
        val error = runCatching { client.generateImage("test") }.exceptionOrNull()
        assertEquals(404, (error as ProviderHttpException).httpCode)
        assertEquals(listOf("/api/v2/generate/async") + List(4) { "/api/v2/generate/check/job" }, paths)
    }

    @Test
    fun eachStageRetriesOnlyItsOwnRequest() = runTest {
        val counts = mutableMapOf<String, Int>()
        val client = AiHordeClient({ "" }, StandardTestDispatcher(testScheduler)) { url ->
            val path = url.path
            val attempt = counts.getOrDefault(path, 0) + 1
            counts[path] = attempt
            when {
                attempt == 1 -> Response(url, 400)
                path.endsWith("/async") -> Response(url, 200, """{"id":"job"}""")
                path.endsWith("/check/job") -> Response(url, 200, """{"done":true}""")
                path.endsWith("/status/job") ->
                    Response(url, 200, """{"generations":[{"img":"https://example.org/image"}]}""")
                path == "/image" -> Response(url, 404)
                else -> error("Unexpected path $path")
            }
        }
        val error = runCatching { client.generateImage("test") }.exceptionOrNull()
        assertEquals(404, (error as ProviderHttpException).httpCode)
        assertEquals(
            mapOf(
                "/api/v2/generate/async" to 2,
                "/api/v2/generate/check/job" to 2,
                "/api/v2/generate/status/job" to 2,
                "/image" to 4
            ),
            counts
        )
    }
}
