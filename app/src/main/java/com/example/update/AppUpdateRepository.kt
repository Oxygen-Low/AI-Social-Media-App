package com.example.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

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
    /**
     * Commits shipped since the running app's version, grouped by the version
     * that introduced them (newest version first, newest commit first within
     * each group, at most [AppUpdateRepository.MAX_UPDATE_COMMITS] commits in
     * total). Empty when GitHub could not supply the list; the update is still
     * offered without a changelog in that case.
     */
    val commitsByVersion: List<UpdateVersionCommits> = emptyList()
)

/**
 * One commit in an update's changelog: its subject line (first line of the
 * commit message — the commit's "name") and its committer date. Nothing else
 * about the commit is shown to the user.
 */
data class UpdateCommit(
    val subject: String,
    val dateEpochMs: Long? = null
)

/**
 * The shown commits that shipped in a single version. One version may contain
 * many commits when several were pushed together, and a version whose tag
 * points at the same commit as its predecessor has no group at all.
 */
data class UpdateVersionCommits(
    val versionName: String,
    val tag: String,
    val commits: List<UpdateCommit>
)

/** Minimal stable-release info needed to segment commits by version. */
data class ReleaseRef(
    val tag: String,
    val versionName: String,
    val publishedAt: String? = null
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

    /** Max commits shown in the update dialog, counting every version shown. */
    const val MAX_UPDATE_COMMITS = 8

    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
    private const val RELEASES_API =
        "https://api.github.com/repos/$GITHUB_REPO/releases"
    private const val COMPARE_API =
        "https://api.github.com/repos/$GITHUB_REPO/compare"
    private const val COMMITS_API =
        "https://api.github.com/repos/$GITHUB_REPO/commits"
    private const val UPDATE_JSON_ASSET = "update.json"
    private const val USER_AGENT = "AI-Social-Media-Android/${BuildConfig.VERSION_NAME}"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val CHANGELOG_BUDGET_MS = 60_000L
    private const val MAX_EMPTY_SEGMENTS = 3

    /**
     * Returns the newest release if it is newer than the running app, else null.
     *
     * The preferred path reads the release's `update.json` asset (exact
     * versionCode + APK URL + SHA-256). If a release has no update.json, it
     * falls back to comparing the release tag's version name against
     * [BuildConfig.VERSION_NAME].
     *
     * A returned update also carries the commits shipped since the running
     * app's version (see [AvailableUpdate.commitsByVersion]), grouped by the
     * version each belongs to. Loading that list is best-effort: any failure
     * leaves it empty rather than failing the update check itself.
     *
     * @throws IOException on network / HTTP failures (e.g. no releases yet -> 404),
     * so a manual check can tell the user what went wrong. Callers doing a
     * silent startup check should catch and ignore.
     */
    suspend fun checkForUpdate(): AvailableUpdate? = withContext(Dispatchers.IO) {
        val latest = JSONObject(httpGetText(LATEST_RELEASE_API))
        val tag = latest.optCleanString("tag_name")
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
            val remoteVersionName = info.optCleanString("versionName")
                .ifBlank { tag.removePrefix("v") }
            val apkUrl = info.optCleanString("apkUrl").ifBlank { assetUrlFromJson(info) }
            // An explicit versionCode wins; without one, compare names. (The
            // old expression ANDed isNewer with the name check, which made
            // the name fallback dead code.)
            val isNewerRelease = if (remoteVersionCode > 0) {
                isNewer(remoteVersionCode, BuildConfig.VERSION_CODE)
            } else {
                compareVersionNames(remoteVersionName, BuildConfig.VERSION_NAME) > 0
            }
            if (apkUrl.isNotBlank() && isNewerRelease) {
                return@withContext AvailableUpdate(
                    versionName = remoteVersionName,
                    versionCode = remoteVersionCode,
                    tag = tag,
                    apkUrl = apkUrl,
                    apkName = sanitizeApkName(info.optCleanString("apkName"), apkUrl),
                    sha256 = info.optCleanString("sha256").takeIf { it.isNotBlank() },
                    commitsByVersion = loadCommitsByVersionSafely(BuildConfig.VERSION_NAME)
                )
            }
            // Unusable/not-newer update.json: fall through to the tag+asset
            // path below instead of reporting "no update".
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
            commitsByVersion = loadCommitsByVersionSafely(BuildConfig.VERSION_NAME)
        )
    }

    /**
     * Loads the changelog for an update from the running app's version:
     * lists stable releases, then walks newest-first comparing each release
     * tag against its predecessor, so commits pushed together under one
     * version stay grouped under that version. Stops once
     * [MAX_UPDATE_COMMITS] commits are collected, so a user many versions
     * behind costs only a few extra requests. Any failure (offline,
     * rate-limited, a tag since deleted, ...) yields an empty list: the
     * changelog must never block the update itself.
     */
    private suspend fun loadCommitsByVersionSafely(
        currentVersionName: String
    ): List<UpdateVersionCommits> =
        try {
            // Overall budget: many same-commit tags on a slow network could
            // otherwise delay the update offer for minutes (each request has
            // its own 15s+30s timeouts). On timeout the update is still shown,
            // just without (further) changelog.
            withTimeoutOrNull(CHANGELOG_BUDGET_MS) {
                val releases = parseReleaseRefs(httpGetText("$RELEASES_API?per_page=100"))
                buildVersionCommits(releases, currentVersionName) { baseTag, headTag ->
                    try {
                        fetchVersionSegmentCommits(baseTag, headTag)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Keep the groups already fetched instead of
                        // discarding the whole changelog for one failed call.
                        emptyList()
                    }
                }
            } ?: emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }

    /**
     * Commits in `baseTag..headTag`, oldest first. With no previous tag (the
     * first release ever) there is nothing to compare against, so the commits
     * reachable from the tag are listed instead (the API returns those
     * newest-first, hence the reversal).
     */
    private fun fetchVersionSegmentCommits(
        baseTag: String?,
        headTag: String
    ): List<UpdateCommit> =
        if (baseTag == null) {
            parseCommitList(
                httpGetText("$COMMITS_API?sha=${urlEncode(headTag)}&per_page=100")
            ).reversed()
        } else {
            parseCompareCommits(
                httpGetText(
                    "$COMPARE_API/${urlEncode(baseTag)}...${urlEncode(headTag)}"
                )
            )
        }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun assetUrlFromJson(info: JSONObject): String =
        info.optCleanString("downloadUrl").ifBlank { info.optCleanString("url") }

    /**
     * Android's org.json returns the *string* "null" for JSON null, so a
     * `"sha256": null` would otherwise pass isNotBlank() checks and later fail
     * the checksum, or `"apkUrl": null` would become URL("null").
     */
    private fun JSONObject.optCleanString(name: String): String {
        if (!has(name) || isNull(name)) return ""
        return optString(name).trim().takeIf { it.isNotBlank() && it != "null" }.orEmpty()
    }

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
        try {
            connection.connect()
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Download failed (HTTP $code).")
            val total = connection.contentLength.takeIf { it > 0 }?.toLong()
            var read = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        read += count
                        onProgress(total?.let { read.toFloat() / it.toFloat() })
                    }
                }
            }
            // A silently truncated download must not reach the installer
            // (the checksum is absent on the tag+asset fallback path).
            if (total != null && read != total) {
                throw IOException("Download was incomplete ($read of $total bytes). Please try again.")
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            connection.disconnect()
        }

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

    /** A commit's name: the first line of its message, trimmed. */
    fun commitSubject(message: String): String =
        message.lineSequence().firstOrNull()?.trim().orEmpty()

    /**
     * Parses a GitHub ISO-8601 commit date ("2026-12-15T13:06:25Z", with an
     * offset, or with fractional seconds) to epoch millis, or null when the
     * value is blank or unparseable. SimpleDateFormat rather than java.time:
     * minSdk is 24 and java.time needs API 26+.
     */
    fun parseCommitDate(isoDate: String?): Long? {
        val text = isoDate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        for (pattern in patterns) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                format.parse(text)?.let { return it.time }
            } catch (e: Exception) {
                // Not this pattern; try the next one.
            }
        }
        return null
    }

    /**
     * Parses a `GET /releases` response into stable releases only (drafts and
     * prereleases excluded), in the order returned. Blank tags are skipped.
     */
    fun parseReleaseRefs(jsonText: String): List<ReleaseRef> {
        val releases = JSONArray(jsonText)
        val refs = mutableListOf<ReleaseRef>()
        for (i in 0 until releases.length()) {
            val release = releases.optJSONObject(i) ?: continue
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) continue
            val tag = release.optString("tag_name").trim()
            if (tag.isBlank()) continue
            refs += ReleaseRef(
                tag = tag,
                versionName = tag.removePrefix("v"),
                publishedAt = release.optString("published_at").trim()
                    .ifBlank { release.optString("created_at").trim() }
                    .takeIf { it.isNotBlank() }
            )
        }
        return refs
    }

    /**
     * Parses a compare response (`GET /compare/base...head`) into its commits,
     * in the order returned (oldest first).
     */
    fun parseCompareCommits(jsonText: String): List<UpdateCommit> {
        val commits = JSONObject(jsonText).optJSONArray("commits") ?: return emptyList()
        return parseCommitEntries(commits)
    }

    /**
     * Parses a commit-list response (`GET /commits`) into its commits, in the
     * order returned (newest first).
     */
    fun parseCommitList(jsonText: String): List<UpdateCommit> =
        parseCommitEntries(JSONArray(jsonText))

    private fun parseCommitEntries(commits: JSONArray): List<UpdateCommit> {
        val result = mutableListOf<UpdateCommit>()
        for (i in 0 until commits.length()) {
            val entry = commits.optJSONObject(i) ?: continue
            val commit = entry.optJSONObject("commit") ?: continue
            val subject = commitSubject(commit.optString("message"))
            if (subject.isBlank()) continue
            val dateText = commit.optJSONObject("committer")
                ?.optString("date")?.trim()?.takeIf { it.isNotBlank() }
                ?: commit.optJSONObject("author")?.optString("date")
            result += UpdateCommit(subject = subject, dateEpochMs = parseCommitDate(dateText))
        }
        return result
    }

    /**
     * Groups the commits shipped after [currentVersionName] by version.
     *
     * [releases] is every stable release in any order; [fetchSegment] returns
     * one version's commits oldest-first for `baseTag..headTag`, where
     * `baseTag` is the previous release's tag (null for the first release —
     * several commits pushed together form one such segment, i.e. one
     * version). Versions are returned newest-first with newest commits
     * first, capped at [maxCommits] commits in total: walking newest-first
     * means the cap drops the oldest commits of the oldest shown version,
     * and versions contribute nothing once the cap is reached (they are not
     * even fetched). Versions with no commits (e.g. two tags on one commit)
     * are skipped.
     */
    fun buildVersionCommits(
        releases: List<ReleaseRef>,
        currentVersionName: String,
        maxCommits: Int = MAX_UPDATE_COMMITS,
        fetchSegment: (baseTag: String?, headTag: String) -> List<UpdateCommit>
    ): List<UpdateVersionCommits> {
        if (maxCommits <= 0) return emptyList()
        val sorted = releases
            .filter { it.tag.isNotBlank() && it.versionName.isNotBlank() }
            .distinctBy { it.tag }
            .sortedWith { a, b ->
                val byVersion = compareVersionNames(a.versionName, b.versionName)
                when {
                    byVersion != 0 -> byVersion
                    a.publishedAt != b.publishedAt ->
                        (a.publishedAt.orEmpty()).compareTo(b.publishedAt.orEmpty())
                    else -> a.tag.compareTo(b.tag)
                }
            }
        val sinceCurrent = sorted.withIndex()
            .filter { compareVersionNames(it.value.versionName, currentVersionName) > 0 }

        var remaining = maxCommits
        var emptySegments = 0
        val groups = mutableListOf<UpdateVersionCommits>()
        for ((index, release) in sinceCurrent.asReversed()) {
            if (remaining <= 0) break
            val baseTag = sorted.getOrNull(index - 1)?.tag
            val segment = fetchSegment(baseTag, release.tag)
            if (segment.isEmpty()) {
                // Same-commit tags produce empty segments; don't walk forever.
                emptySegments++
                if (emptySegments >= MAX_EMPTY_SEGMENTS) break
                continue
            }
            emptySegments = 0
            val shown = segment.asReversed().take(remaining)
            groups += UpdateVersionCommits(
                versionName = release.versionName,
                tag = release.tag,
                commits = shown
            )
            remaining -= shown.size
        }
        return groups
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
        try {
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("GitHub request failed (HTTP $code).")
            }
            return connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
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
