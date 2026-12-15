package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Data for a newer AI Social Media build published as a GitHub Release.
 *
 * Releases are produced by .github/workflows/release.yml and contain:
 *  - AI-Social-Media-<versionName>.apk  (release-signed, installed in place)
 *  - update.json                (machine-readable version info for this updater:
 *                                versionName, versionCode, apkUrl, apkName, sha256)
 *  - AI-Social-Media-<versionName>.apk.sha256
 */
data class AvailableUpdate(
    val versionName: String,
    val versionCode: Int,
    val tag: String,
    val apkUrl: String,
    val apkName: String,
    val sha256: String? = null,
    val notes: String? = null
)

/**
 * Checks GitHub Releases for a newer build, downloads it, and hands it to the
 * system installer. No third-party networking dependency: plain
 * [HttpURLConnection] + org.json, which is all the GitHub REST API needs here.
 *
 * An update is offered only when it is signed with the same key as the running
 * app (Android refuses the install otherwise) and its versionCode is greater
 * than the running app's — see the release workflow for how versionCode is set.
 */
object AppUpdateRepository {

    const val GITHUB_REPO = "Oxygen-Low/AI-Social-Media-App"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
    private const val UPDATE_JSON_ASSET = "update.json"
    private const val USER_AGENT = "AI-Social-Media-Android/${BuildConfig.VERSION_NAME}"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    /**
     * Returns the newest release if it is newer than the running app, else null.
     *
     * The preferred path reads the release's `update.json` asset (exact
     * versionCode + APK URL + SHA-256). If a release has no update.json, it
     * falls back to comparing the release tag's version name against
     * [BuildConfig.VERSION_NAME].
     *
     * @throws IOException on network / HTTP failures (e.g. no releases yet -> 404),
     * so a manual check can tell the user what went wrong. Callers doing a
     * silent startup check should catch and ignore.
     */
    suspend fun checkForUpdate(): AvailableUpdate? = withContext(Dispatchers.IO) {
        val latest = JSONObject(httpGetText(LATEST_RELEASE_API))
        val tag = latest.optString("tag_name").trim()
        if (tag.isBlank()) return@withContext null

        val assets = latest.optJSONArray("assets")
        fun assetUrl(name: String): String? {
            if (assets == null) return null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (asset.optString("name").equals(name, ignoreCase = true)) {
                    return asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                }
            }
            return null
        }

        val updateJsonUrl = assetUrl(UPDATE_JSON_ASSET)
        if (updateJsonUrl != null) {
            val info = JSONObject(httpGetText(updateJsonUrl))
            val remoteVersionCode = info.optInt("versionCode", 0)
            val remoteVersionName = info.optString("versionName").trim()
                .ifBlank { tag.removePrefix("v") }
            val apkUrl = info.optString("apkUrl").trim().ifBlank { assetUrlFromJson(info) }
            if (apkUrl.isNotBlank() &&
                isNewer(remoteVersionCode, BuildConfig.VERSION_CODE) &&
                (remoteVersionCode > 0 ||
                    compareVersionNames(remoteVersionName, BuildConfig.VERSION_NAME) > 0)
            ) {
                return@withContext AvailableUpdate(
                    versionName = remoteVersionName,
                    versionCode = remoteVersionCode,
                    tag = tag,
                    apkUrl = apkUrl,
                    apkName = sanitizeApkName(info.optString("apkName"), apkUrl),
                    sha256 = info.optString("sha256").trim().takeIf { it.isNotBlank() },
                    notes = info.optString("notes").trim().takeIf { it.isNotBlank() }
                        ?: latest.optString("body").trim().takeIf { it.isNotBlank() }
                )
            }
            return@withContext null
        }

        // Fallback for releases published before update.json existed (or by hand).
        val remoteVersionName = tag.removePrefix("v")
        if (compareVersionNames(remoteVersionName, BuildConfig.VERSION_NAME) <= 0) {
            return@withContext null
        }
        var apkUrl: String? = null
        var apkName = "AI-Social-Media-update.apk"
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url").takeIf { it.isNotBlank() }
                    apkName = sanitizeApkName(name, apkUrl.orEmpty())
                    break
                }
            }
        }
        if (apkUrl == null) return@withContext null
        AvailableUpdate(
            versionName = remoteVersionName,
            versionCode = 0,
            tag = tag,
            apkUrl = apkUrl,
            apkName = apkName,
            notes = latest.optString("body").trim().takeIf { it.isNotBlank() }
        )
    }

    private fun assetUrlFromJson(info: JSONObject): String =
        info.optString("downloadUrl").trim().ifBlank { info.optString("url").trim() }

    /**
     * Downloads [update]'s APK into cacheDir/updates and verifies its SHA-256
     * when the release provides one. [onProgress] receives 0f..1f, or null when
     * the size is unknown (indeterminate progress).
     */
    suspend fun downloadUpdate(
        context: Context,
        update: AvailableUpdate,
        onProgress: (Float?) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, update.apkName)
        if (target.exists()) target.delete()

        val connection = openConnection(update.apkUrl)
        connection.connect()
        if (connection.responseCode !in 200..299) {
            connection.disconnect()
            throw IOException("Download failed (HTTP ${connection.responseCode}).")
        }
        val total = connection.contentLength.takeIf { it > 0 }?.toLong()
        var downloaded = 0L
        connection.inputStream.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    downloaded += read
                    onProgress(total?.let { downloaded.toFloat() / it.toFloat() })
                }
            }
        }
        connection.disconnect()

        val expectedSha = update.sha256
        if (!expectedSha.isNullOrBlank() &&
            !sha256Hex(target).equals(expectedSha, ignoreCase = true)
        ) {
            target.delete()
            throw IOException("Downloaded APK failed its checksum check. Please try again.")
        }
        target
    }

    /**
     * Opens the system installer for a downloaded APK.
     *
     * @return true if the installer was launched; false if the user was sent to
     * Android's "install unknown apps" settings first (Android 8+ requires that
     * grant per-app) and should tap Install again when they return.
     */
    fun openInstaller(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return false
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        return true
    }

    // --- Pure helpers (unit-tested on the JVM) -------------------------------

    fun isNewer(remoteVersionCode: Int, localVersionCode: Int): Boolean =
        remoteVersionCode > localVersionCode

    /**
     * Compares dotted version names ("1.2.3" style). Numeric components compare
     * numerically, other components lexically; missing components count as 0,
     * so "1.2" == "1.2.0" and "1.10" > "1.9". A leading "v" is ignored.
     * Returns a negative value, 0, or a positive value like compareTo.
     */
    fun compareVersionNames(left: String, right: String): Int {
        val a = versionParts(left)
        val b = versionParts(right)
        val length = maxOf(a.size, b.size)
        for (i in 0 until length) {
            val cmp = comparePart(a.getOrNull(i) ?: "0", b.getOrNull(i) ?: "0")
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun versionParts(version: String): List<String> =
        version.trim().removePrefix("v").trimStart('v', 'V')
            .split('.', '-', '_', '+')
            .map { it.trim() }

    private fun comparePart(a: String, b: String): Int {
        if (a == b) return 0
        val aNum = a.toIntOrNull()
        val bNum = b.toIntOrNull()
        return when {
            aNum != null && bNum != null -> aNum.compareTo(bNum)
            aNum != null -> -1 // numeric components sort before text (e.g. "1" < "beta")
            bNum != null -> 1
            else -> a.compareTo(b)
        }
    }

    fun sanitizeApkName(rawName: String, fallbackUrl: String): String {
        val fromUrl = fallbackUrl.substringAfterLast('/').substringBefore('?')
        val candidate = rawName.substringAfterLast('/').trim()
            .ifBlank { fromUrl }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (candidate.endsWith(".apk", ignoreCase = true) && candidate.length > 4) {
            candidate
        } else {
            "AI-Social-Media-update.apk"
        }
    }

    // --- HTTP ----------------------------------------------------------------

    private fun httpGetText(url: String): String {
        val connection = openConnection(url)
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        val code = connection.responseCode
        if (code !in 200..299) {
            connection.disconnect()
            throw IOException("GitHub request failed (HTTP $code).")
        }
        return connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8).also { connection.disconnect() } }
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Encoding", "identity")
        }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
