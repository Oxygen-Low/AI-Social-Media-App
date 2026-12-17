package com.example.data.local

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Thrown when a file cannot be used as a backup (wrong format, corrupt, or
 *  created by a newer app/database version than this build understands). */
class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A typed DataStore preference value, as stored in a backup archive. */
sealed interface BackupPreferenceValue {
    data class Str(val value: String) : BackupPreferenceValue
    data class Bool(val value: Boolean) : BackupPreferenceValue
    data class IntVal(val value: Int) : BackupPreferenceValue
    data class LongVal(val value: Long) : BackupPreferenceValue
    data class FloatVal(val value: Float) : BackupPreferenceValue
    data class StringSetVal(val value: Set<String>) : BackupPreferenceValue

    companion object {
        fun fromAny(value: Any): BackupPreferenceValue? = when (value) {
            is String -> Str(value)
            is Boolean -> Bool(value)
            is Int -> IntVal(value)
            is Long -> LongVal(value)
            is Float -> FloatVal(value)
            is Set<*> -> StringSetVal(value.filterIsInstance<String>().toSet())
            else -> null
        }
    }
}

/** Summary of a backup, shown before the user confirms a restore. */
data class BackupManifest(
    val formatVersion: Int,
    val dbVersion: Int,
    val appVersionName: String,
    val appVersionCode: Int,
    val createdAtEpochMs: Long,
    val saveSlotCount: Int,
    val characterCount: Int,
    val postCount: Int,
    val messageCount: Int,
    val mediaFileCount: Int
)

/** Everything needed to recreate the user's world on any install: the live
 *  workspace, every save slot (with its own snapshot), all preferences, and
 *  — separately in the zip — the referenced media files. */
data class BackupPayload(
    val createdAtEpochMs: Long,
    val appVersionName: String,
    val appVersionCode: Int,
    val dbVersion: Int = CURRENT_DB_VERSION,
    val liveWorkspace: WorkspaceSnapshot,
    val saveSlots: List<SaveSlotEntity>,
    val preferences: Map<String, BackupPreferenceValue>
)

data class LoadedBackup(
    val payload: BackupPayload,
    val manifest: BackupManifest,
    /** Basename -> extracted file (under the caller's staging directory). */
    val mediaFiles: Map<String, File>
)

/** An automatic on-device backup in files/backups/. [reason] is the
 *  triggering event encoded in the file name (e.g. "slot-save",
 *  "pre-update", "pre-restore", "auto", "manual"); "" if unparseable. */
data class InternalBackupInfo(
    val file: File,
    val createdAtEpochMs: Long,
    val sizeBytes: Long,
    val reason: String = ""
)

/** A backup the user picked (file or latest automatic) awaiting confirmation. */
data class PendingBackupRestore(
    val manifest: BackupManifest,
    val sourceFile: File,
    val fromInternalBackup: Boolean
)

/**
 * Reads and writes versioned zip backups:
 * ```
 * backup.json          manifest + live workspace + save slots + preferences
 * media/<basename>     every referenced photo/avatar that exists on disk
 * ```
 * Entity paths inside the JSON are absolute device paths, so on restore they
 * are remapped to the new install's media directory by basename (see
 * [remapMediaPaths]). Old backups restore into newer builds because the
 * snapshot codec fills missing fields with defaults; backups from a newer
 * database version than this build are refused rather than silently losing
 * fields this build does not know about.
 */
object BackupArchive {
    const val FORMAT_ID = "ai-social-media-backup"
    const val FORMAT_VERSION = 1
    private const val BACKUP_JSON_ENTRY = "backup.json"
    private const val MEDIA_ENTRY_PREFIX = "media/"

    // Decompression limits: a crafted zip must not be able to OOM the app or
    // fill the cache directory during inspect/restore.
    private const val MAX_BACKUP_JSON_BYTES = 256L * 1024 * 1024
    private const val MAX_MEDIA_ENTRY_BYTES = 64L * 1024 * 1024
    private const val MAX_MEDIA_TOTAL_BYTES = 2L * 1024 * 1024 * 1024
    private const val MAX_MEDIA_ENTRIES = 5000

    fun manifestOf(payload: BackupPayload, mediaFileCount: Int): BackupManifest =
        BackupManifest(
            formatVersion = FORMAT_VERSION,
            dbVersion = payload.dbVersion,
            appVersionName = payload.appVersionName,
            appVersionCode = payload.appVersionCode,
            createdAtEpochMs = payload.createdAtEpochMs,
            saveSlotCount = payload.saveSlots.size,
            characterCount = payload.liveWorkspace.characters.size,
            postCount = payload.liveWorkspace.posts.size,
            messageCount = payload.liveWorkspace.messages.size,
            mediaFileCount = mediaFileCount
        )

    /** Every media file referenced by the payload (live workspace, slot
     *  previews, and photos inside each slot's embedded snapshot) that
     *  exists on disk, keyed by basename — the name it gets in the zip. */
    fun referencedMediaFiles(payload: BackupPayload): Map<String, File> {
        val byBasename = linkedMapOf<String, File>()
        fun consider(path: String?) {
            if (path.isNullOrBlank()) return
            val file = File(path)
            if (file.isFile) byBasename.putIfAbsent(file.name, file)
        }
        fun considerWorkspace(ws: WorkspaceSnapshot) {
            consider(ws.userProfile?.avatarPath)
            ws.characters.forEach { consider(it.avatarPath) }
            ws.posts.forEach { consider(it.imagePath) }
            ws.comments.forEach { consider(it.authorAvatarPath) }
        }
        considerWorkspace(payload.liveWorkspace)
        payload.saveSlots.forEach { slot ->
            consider(slot.previewUserAvatarPath)
            if (slot.snapshotJson.isNotBlank()) {
                runCatching { SlotSnapshotCodec.decode(slot.snapshotJson) }
                    .getOrNull()?.let(::considerWorkspace)
            }
        }
        return byBasename
    }

    fun writeBackupZip(
        payload: BackupPayload,
        mediaFiles: Map<String, File>,
        output: OutputStream
    ) {
        val manifest = manifestOf(payload, mediaFiles.size)
        val root = JSONObject().apply {
            put("format", FORMAT_ID)
            put("formatVersion", FORMAT_VERSION)
            put("dbVersion", payload.dbVersion)
            put("appVersionName", payload.appVersionName)
            put("appVersionCode", payload.appVersionCode)
            put("createdAt", payload.createdAtEpochMs)
            put(
                "counts",
                JSONObject().apply {
                    put("saveSlots", manifest.saveSlotCount)
                    put("characters", manifest.characterCount)
                    put("posts", manifest.postCount)
                    put("messages", manifest.messageCount)
                    put("mediaFiles", manifest.mediaFileCount)
                }
            )
            put("liveWorkspace", JSONObject(SlotSnapshotCodec.encode(payload.liveWorkspace)))
            val slotsArr = JSONArray()
            payload.saveSlots.forEach { slot -> slotsArr.put(encodeSaveSlot(slot)) }
            put("saveSlots", slotsArr)
            val prefsObj = JSONObject()
            payload.preferences.forEach { (name, value) ->
                prefsObj.put(name, encodePreference(value))
            }
            put("preferences", prefsObj)
            val mediaArr = JSONArray()
            mediaFiles.keys.sorted().forEach { mediaArr.put(MEDIA_ENTRY_PREFIX + it) }
            put("mediaFiles", mediaArr)
        }

        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(BACKUP_JSON_ENTRY))
            zip.write(root.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            mediaFiles.entries.sortedBy { it.key }.forEach { (basename, file) ->
                zip.putNextEntry(ZipEntry(MEDIA_ENTRY_PREFIX + basename))
                FileInputStream(file).use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** Reads at most [MAX_BACKUP_JSON_BYTES] from [input]; rejects larger entries. */
    private fun readBackupJson(input: java.io.InputStream): String {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            total += read
            if (total > MAX_BACKUP_JSON_BYTES) {
                throw BackupException("This backup's manifest is too large to be valid.")
            }
            buffer.write(chunk, 0, read)
        }
        return buffer.toString(Charsets.UTF_8.name())
    }

    /** Copies one zip entry into [dest], refusing oversized entries. */
    private fun extractEntry(
        input: java.io.InputStream,
        dest: File,
        maxBytes: Long
    ): Long {
        var total = 0L
        val chunk = ByteArray(64 * 1024)
        FileOutputStream(dest).use { out ->
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw BackupException("This backup contains an oversized file.")
                }
                out.write(chunk, 0, read)
            }
        }
        return total
    }

    /** Reads only the manifest (for the restore confirmation dialog). */
    fun readManifest(zipFile: File): BackupManifest {
        ZipFile(zipFile).use { zip ->
            val entry = zip.getEntry(BACKUP_JSON_ENTRY)
                ?: throw BackupException("This file is not an AI Social Media backup.")
            val root = try {
                JSONObject(zip.getInputStream(entry).use { readBackupJson(it) })
            } catch (e: BackupException) {
                throw e
            } catch (e: Exception) {
                throw BackupException("This backup file is corrupt or incomplete.", e)
            }
            return parseManifest(root)
        }
    }

    /**
     * Parses a backup zip and extracts its media files into [extractDir].
     * Entry names are reduced to basenames, so a crafted archive cannot
     * write outside [extractDir] (zip-slip safe).
     */
    fun loadBackup(zipFile: File, extractDir: File): LoadedBackup {
        if (!extractDir.exists()) extractDir.mkdirs()
        ZipFile(zipFile).use { zip ->
            val entry = zip.getEntry(BACKUP_JSON_ENTRY)
                ?: throw BackupException("This file is not an AI Social Media backup.")
            val root = try {
                JSONObject(zip.getInputStream(entry).use { readBackupJson(it) })
            } catch (e: BackupException) {
                throw e
            } catch (e: Exception) {
                throw BackupException("This backup file is corrupt or incomplete.", e)
            }
            val manifest = parseManifest(root)
            val payload = parsePayload(root, manifest)

            val mediaFiles = linkedMapOf<String, File>()
            val entries = zip.entries()
            var totalMediaBytes = 0L
            while (entries.hasMoreElements()) {
                val zipEntry = entries.nextElement()
                if (zipEntry.isDirectory) continue
                if (!zipEntry.name.startsWith(MEDIA_ENTRY_PREFIX)) continue
                val basename = File(zipEntry.name).name
                if (basename.isBlank() || basename == "." || basename == "..") continue
                if (mediaFiles.size >= MAX_MEDIA_ENTRIES) {
                    throw BackupException("This backup contains too many media files.")
                }
                val dest = File(extractDir, basename)
                val written = zip.getInputStream(zipEntry).use { input ->
                    extractEntry(input, dest, MAX_MEDIA_ENTRY_BYTES)
                }
                totalMediaBytes += written
                if (totalMediaBytes > MAX_MEDIA_TOTAL_BYTES) {
                    throw BackupException("This backup's media files are too large.")
                }
                mediaFiles[basename] = dest
            }
            return LoadedBackup(payload = payload, manifest = manifest, mediaFiles = mediaFiles)
        }
    }

    /**
     * Repoints every entity media path at [targetMediaDir]: paths whose
     * basename is in [availableBasenames] (archive contents plus files
     * already on this device) move to `<targetMediaDir>/<basename>`;
     * paths that still exist on this device are kept; anything else is
     * dropped to null so the UI shows its placeholder instead of a broken
     * reference to another device's storage.
     */
    fun remapMediaPaths(
        payload: BackupPayload,
        targetMediaDir: File,
        availableBasenames: Set<String>
    ): BackupPayload {
        val mediaDirCanonical = runCatching { targetMediaDir.canonicalPath }.getOrNull()
        fun remap(path: String?): String? {
            if (path.isNullOrBlank()) return null
            val basename = File(path).name
            return when {
                basename in availableBasenames ->
                    File(targetMediaDir, basename).absolutePath
                // Keep a path only if it is a file already inside this
                // install's media dir. A crafted backup must not be able to
                // point avatars/images at arbitrary readable files on the
                // device (they would be loaded and sent to the AI service).
                runCatching {
                    File(path).isFile && File(path).canonicalFile.parent == mediaDirCanonical
                }.getOrDefault(false) -> path
                else -> null
            }
        }

        fun remapWorkspace(ws: WorkspaceSnapshot): WorkspaceSnapshot = ws.copy(
            userProfile = ws.userProfile?.copy(avatarPath = remap(ws.userProfile.avatarPath)),
            characters = ws.characters.map { it.copy(avatarPath = remap(it.avatarPath)) },
            posts = ws.posts.map { it.copy(imagePath = remap(it.imagePath)) },
            comments = ws.comments.map { it.copy(authorAvatarPath = remap(it.authorAvatarPath)) }
        )

        val remappedSlots = payload.saveSlots.map { slot ->
            val remappedSnapshotJson = if (slot.snapshotJson.isBlank()) {
                slot.snapshotJson
            } else {
                runCatching {
                    SlotSnapshotCodec.encode(
                        remapWorkspace(SlotSnapshotCodec.decode(slot.snapshotJson))
                    )
                }.getOrDefault(slot.snapshotJson)
            }
            slot.copy(
                previewUserAvatarPath = remap(slot.previewUserAvatarPath),
                snapshotJson = remappedSnapshotJson
            )
        }

        return payload.copy(
            liveWorkspace = remapWorkspace(payload.liveWorkspace),
            saveSlots = remappedSlots
        )
    }

    // --- JSON helpers ---------------------------------------------------------

    private fun parseManifest(root: JSONObject): BackupManifest {
        val format = root.optString("format")
        if (format != FORMAT_ID) {
            throw BackupException("This file is not an AI Social Media backup.")
        }
        val formatVersion = root.optInt("formatVersion", 0)
        if (formatVersion > FORMAT_VERSION) {
            throw BackupException(
                "This backup was made by a newer version of the app. Update the app first."
            )
        }
        val dbVersion = root.optInt("dbVersion", CURRENT_DB_VERSION)
        if (dbVersion > CURRENT_DB_VERSION) {
            throw BackupException(
                "This backup uses a newer database version (v$dbVersion) than this app " +
                    "(v$CURRENT_DB_VERSION). Update the app before restoring it."
            )
        }
        val counts = root.optJSONObject("counts") ?: JSONObject()
        return BackupManifest(
            formatVersion = formatVersion,
            dbVersion = dbVersion,
            appVersionName = root.optString("appVersionName", ""),
            appVersionCode = root.optInt("appVersionCode", 0),
            createdAtEpochMs = root.optLong("createdAt", 0L),
            saveSlotCount = counts.optInt("saveSlots", 0),
            characterCount = counts.optInt("characters", 0),
            postCount = counts.optInt("posts", 0),
            messageCount = counts.optInt("messages", 0),
            mediaFileCount = counts.optInt("mediaFiles", 0)
        )
    }

    private fun parsePayload(root: JSONObject, manifest: BackupManifest): BackupPayload {
        val liveJson = root.optJSONObject("liveWorkspace")
            ?: throw BackupException("This backup is missing its saved world data.")
        val liveWorkspace = try {
            SlotSnapshotCodec.decode(liveJson.toString())
        } catch (e: Exception) {
            throw BackupException("This backup's saved world data is corrupt.", e)
        }

        val slots = mutableListOf<SaveSlotEntity>()
        val slotsArr = root.optJSONArray("saveSlots") ?: JSONArray()
        for (i in 0 until slotsArr.length()) {
            // A malformed slot element must fail as a BackupException before
            // the restore starts replacing data, not as a raw JSONException.
            val s = slotsArr.optJSONObject(i)
                ?: throw BackupException("This backup's save-slot data is corrupt.")
            slots.add(
                SaveSlotEntity(
                    id = s.optString("id").ifBlank {
                        throw BackupException("This backup's save-slot data is corrupt.")
                    },
                    slotNumber = s.optInt("slotNumber", i + 1),
                    title = s.optString("title", ""),
                    notes = s.optString("notes", ""),
                    universeDescription = s.optString(
                        "universeDescription", DEFAULT_UNIVERSE_DESCRIPTION
                    ),
                    isEmpty = s.optBoolean("isEmpty", false),
                    previewUserName = s.optString("previewUserName", ""),
                    previewUserUsername = s.optString("previewUserUsername", ""),
                    previewUserAvatarPath = s.optNullableString("previewUserAvatarPath"),
                    characterCount = s.optInt("characterCount", 0),
                    postCount = s.optInt("postCount", 0),
                    messageCount = s.optInt("messageCount", 0),
                    themeName = s.optString("themeName", "MIDNIGHT"),
                    snapshotJson = s.optString("snapshotJson", ""),
                    updatedAt = s.optLong("updatedAt", System.currentTimeMillis())
                )
            )
        }

        val preferences = mutableMapOf<String, BackupPreferenceValue>()
        val prefsObj = root.optJSONObject("preferences")
        if (prefsObj != null) {
            val keys = prefsObj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                decodePreference(prefsObj.optJSONObject(name))?.let { preferences[name] = it }
            }
        }

        return BackupPayload(
            createdAtEpochMs = manifest.createdAtEpochMs,
            appVersionName = manifest.appVersionName,
            appVersionCode = manifest.appVersionCode,
            dbVersion = manifest.dbVersion,
            liveWorkspace = liveWorkspace,
            saveSlots = slots,
            preferences = preferences
        )
    }

    private fun encodeSaveSlot(slot: SaveSlotEntity): JSONObject = JSONObject().apply {
        put("id", slot.id)
        put("slotNumber", slot.slotNumber)
        put("title", slot.title)
        put("notes", slot.notes)
        put("universeDescription", slot.universeDescription)
        put("isEmpty", slot.isEmpty)
        put("previewUserName", slot.previewUserName)
        put("previewUserUsername", slot.previewUserUsername)
        put("previewUserAvatarPath", slot.previewUserAvatarPath ?: JSONObject.NULL)
        put("characterCount", slot.characterCount)
        put("postCount", slot.postCount)
        put("messageCount", slot.messageCount)
        put("themeName", slot.themeName)
        put("snapshotJson", slot.snapshotJson)
        put("updatedAt", slot.updatedAt)
    }

    private fun encodePreference(value: BackupPreferenceValue): JSONObject =
        JSONObject().apply {
            when (value) {
                is BackupPreferenceValue.Str -> {
                    put("t", "s"); put("v", value.value)
                }
                is BackupPreferenceValue.Bool -> {
                    put("t", "b"); put("v", value.value)
                }
                is BackupPreferenceValue.IntVal -> {
                    put("t", "i"); put("v", value.value)
                }
                is BackupPreferenceValue.LongVal -> {
                    put("t", "l"); put("v", value.value)
                }
                is BackupPreferenceValue.FloatVal -> {
                    put("t", "f"); put("v", value.value.toDouble())
                }
                is BackupPreferenceValue.StringSetVal -> {
                    put("t", "set")
                    val arr = JSONArray()
                    value.value.sorted().forEach { arr.put(it) }
                    put("v", arr)
                }
            }
        }

    private fun decodePreference(obj: JSONObject?): BackupPreferenceValue? {
        if (obj == null) return null
        return try {
            when (obj.optString("t")) {
                "s" -> BackupPreferenceValue.Str(obj.optString("v", ""))
                "b" -> BackupPreferenceValue.Bool(obj.optBoolean("v", false))
                "i" -> BackupPreferenceValue.IntVal(obj.optInt("v", 0))
                "l" -> BackupPreferenceValue.LongVal(obj.optLong("v", 0L))
                "f" -> BackupPreferenceValue.FloatVal(obj.optDouble("v", 0.0).toFloat())
                "set" -> {
                    val arr = obj.optJSONArray("v") ?: JSONArray()
                    val set = mutableSetOf<String>()
                    for (i in 0 until arr.length()) set.add(arr.optString(i))
                    BackupPreferenceValue.StringSetVal(set)
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key, "")
        return value.takeIf { it.isNotBlank() && it != "null" }
    }

}
