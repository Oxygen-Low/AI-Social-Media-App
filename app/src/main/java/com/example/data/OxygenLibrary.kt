package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class OxygenItem(
    val id: String,
    val universe: Boolean,
    val name: String,
    val handle: String,
    val bio: String,
    val lore: String,
    val image: String = "",
    val author: String = ""
)

data class OxygenPage(val items: List<OxygenItem>, val more: Boolean)

object OxygenLibrary {
    const val origin = "https://oxygenlow.com"
    private const val api = "/api/ai-social/v1"
    private const val flags = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

    fun verifier(): String = Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) }, flags)

    fun challenge(verifier: String): String = Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), flags
    )

    private fun request(path: String, body: JSONObject? = null): ByteArray {
        require(path.startsWith("$api/") || path.startsWith("/api/storage/download/Storage/"))
        val connection = URL(origin + path).openConnection() as HttpsURLConnection
        return try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            connection.useCaches = false
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            check(connection.responseCode == 200)
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(output.size() + count <= 5 * 1024 * 1024)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    internal fun parse(json: JSONObject): OxygenPage {
        val rows = json.getJSONArray("items")
        val items = List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            OxygenItem(
                row.getString("id"), row.getBoolean("universe"), row.getString("name"),
                row.getString("handle"), row.getString("bio"), row.getString("lore"),
                row.optString("image").removePrefix(origin).takeIf {
                    it.startsWith("$api/image/") || it.startsWith("/api/storage/download/Storage/")
                }.orEmpty(), row.optString("author")
            )
        }
        require(items.distinctBy { it.id }.size == items.size)
        return OxygenPage(items, json.optBoolean("more"))
    }

    suspend fun browse(kind: String, query: String, offset: Int) = withContext(Dispatchers.IO) {
        parse(JSONObject(String(request("$api/public?kind=$kind&q=${Uri.encode(query)}&offset=$offset"))))
    }

    suspend fun details(id: String) = withContext(Dispatchers.IO) {
        parse(JSONObject(String(request("$api/public/${Uri.encode(id)}")))).items
    }

    suspend fun redeem(uri: Uri, verifier: String) = withContext(Dispatchers.IO) {
        require(uri.scheme == "aisocialmedia" && uri.host == "oxygen" && uri.path == "/import")
        require(uri.getQueryParameter("challenge") == challenge(verifier))
        val id = requireNotNull(uri.getQueryParameter("id"))
        val key = requireNotNull(uri.fragment)
        require(listOf(id, key).all { it.matches(Regex("[a-zA-Z0-9_-]{43}")) })
        val body = JSONObject().put("id", id).put("verifier", verifier)
        val response = JSONObject(String(request("$api/redeem", body)))
        val bytes = Base64.decode(response.getString("payload"), flags)
        decrypt(bytes, Base64.decode(key, flags))
    }

    internal fun decrypt(bytes: ByteArray, key: ByteArray): List<OxygenItem> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, bytes, 0, 12))
        val plaintext = cipher.doFinal(bytes, 12, bytes.size - 12)
        return parse(JSONObject(String(plaintext))).items.also {
            require(it.isNotEmpty() && it.count { item -> item.universe } <= 1)
        }
    }

    suspend fun portrait(path: String): Bitmap? = withContext(Dispatchers.IO) {
        val bytes = request(path)
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inSampleSize = 1
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outWidth in 1..16384 && options.outHeight in 1..16384)
        options.inJustDecodeBounds = false
        while (maxOf(options.outHeight, options.outWidth) / options.inSampleSize > 1024) {
            options.inSampleSize *= 2
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
