package com.example.data.local

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hard cap on on-device zip backups (all reasons combined). When a new
 *  backup is about to be written and the cap is reached, the oldest
 *  backup(s) are deleted first. (Raw pre-migration database snapshots in
 *  the same folder are a separate mechanism with their own small cap.) */
const val MAX_INTERNAL_BACKUPS = 10
private const val AUTO_BACKUP_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L

private val BACKUP_FILE_NAME_REGEX = Regex("""^backup-(.+)-\d{8}-\d{6}(?:-\d{3})?\.zip$""")

/** The reason encoded in a backup-<reason>-<timestamp>.zip file name
 *  (both the millisecond and legacy second-resolution timestamp formats). */
fun backupReasonFromFileName(name: String): String =
    BACKUP_FILE_NAME_REGEX.matchEntire(name)?.groupValues?.get(1) ?: ""

/**
 * User-data backups: exports the live workspace, every save slot, all
 * preferences and all referenced photos to a portable zip (see
 * [BackupArchive]), keeps automatic safety copies in files/backups/, and
 * restores them back. Restores always take a fresh safety backup of the
 * current data first, so a restore can itself be undone by restoring that
 * backup. Automatic backups are also taken before an app update is handed
 * to the installer, after every save-slot save (see AiSocialMediaRepository),
 * and weekly in the background (see AiSocialMediaViewModel).
 */
class BackupManager(
    context: Context,
    private val dao: AiSocialMediaDao,
    private val mediaStore: LocalMediaStore,
    private val preferences: PreferencesRepository
) {
    private val appContext: Context = context.applicationContext

    private val _internalBackupsRevision = MutableStateFlow(0L)

    /** Bumped whenever the on-device backup list changes (created/deleted),
     *  so the UI can refresh without polling. */
    val internalBackupsRevision: StateFlow<Long> = _internalBackupsRevision.asStateFlow()

    private fun bumpBackupsRevision() {
        _internalBackupsRevision.value += 1
    }

    private suspend fun buildPayload(): BackupPayload {
        val theme = preferences.activeTheme.first()
        // One Room transaction: the live workspace and the slot table must
        // agree, or a restore could silently revert the feed to an older copy.
        val rows = dao.captureBackupRows(themeName = theme.name)
        return BackupPayload(
            createdAtEpochMs = System.currentTimeMillis(),
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            liveWorkspace = rows.workspace,
            saveSlots = rows.saveSlots,
            preferences = preferences.snapshotAll()
        )
    }

    /** Writes a full backup zip to [output]; returns bytes written. */
    suspend fun exportToStream(output: OutputStream): Long = withContext(Dispatchers.IO) {
        val payload = buildPayload()
        val media = BackupArchive.referencedMediaFiles(payload)
        val counting = CountingOutputStream(output)
        BackupArchive.writeBackupZip(payload, media, counting)
        counting.bytesWritten
    }

    // Millisecond stamps must be unique even for back-to-back slot saves;
    // guarantee monotonic stamps within this process.
    private var lastBackupStampMs = 0L

    @Synchronized
    private fun nextBackupStamp(): String {
        val stampMs = maxOf(System.currentTimeMillis(), lastBackupStampMs + 1)
        lastBackupStampMs = stampMs
        return SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(stampMs))
    }

    /**
     * Writes a backup into files/backups/backup-<reason>-<timestamp>.zip.
     * At most [MAX_INTERNAL_BACKUPS] on-device backups are kept: when the
     * cap is reached, the oldest backup is auto-deleted before the new one
     * is written (and the cap is re-asserted afterwards in case of
     * concurrent writes). Also stamps the last-internal-backup preference
     * (used for the weekly schedule).
     */
    suspend fun createInternalBackup(reason: String): File = withContext(Dispatchers.IO) {
        val payload = buildPayload()
        val media = BackupArchive.referencedMediaFiles(payload)
        val safeReason = reason.replace(Regex("[^A-Za-z0-9-]"), "-").ifBlank { "manual" }
        val dir = DatabaseSnapshots.backupDir(appContext)

        val file = File(dir, "backup-$safeReason-${nextBackupStamp()}.zip")
        // Write to a temp file first and rename on success: pruning BEFORE a
        // failed write used to delete the oldest good backup and leave a
        // partial zip behind. (A .tmp suffix keeps it out of the backup list.)
        val temp = File(dir, file.name + ".tmp")
        try {
            FileOutputStream(temp).use { out ->
                BackupArchive.writeBackupZip(payload, media, out)
            }
            if (!temp.renameTo(file)) throw IOException("Could not finalize ${file.name}")
        } catch (e: Exception) {
            temp.delete()
            throw e
        }

        // Only after a successful write: enforce the cap (this may delete the
        // oldest backup, which is safe now that the new one exists).
        DatabaseSnapshots.pruneBackups(dir, prefix = "backup-", keep = MAX_INTERNAL_BACKUPS)
        preferences.setLastInternalBackupAt(System.currentTimeMillis())
        bumpBackupsRevision()
        file
    }

    /** Every on-device backup, newest first (the backup manager list). */
    fun listInternalBackups(): List<InternalBackupInfo> {
        val dir = DatabaseSnapshots.backupDir(appContext)
        return dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("backup-") && it.name.endsWith(".zip") }
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }.thenByDescending { it.name }
            )
            ?.map { file ->
                InternalBackupInfo(
                    file = file,
                    createdAtEpochMs = file.lastModified(),
                    sizeBytes = file.length(),
                    reason = backupReasonFromFileName(file.name)
                )
            }
            ?: emptyList()
    }

    /** Newest automatic backup in files/backups/, if any. */
    fun latestInternalBackup(): InternalBackupInfo? = listInternalBackups().firstOrNull()

    /**
     * Deletes an on-device backup. Only files directly inside the backups
     * directory matching backup-*.zip are accepted; anything else is
     * refused so a bad caller can never delete unrelated files.
     */
    fun deleteInternalBackup(file: File): Boolean {
        val dir = DatabaseSnapshots.backupDir(appContext)
        if (file.canonicalFile.parent != dir.canonicalPath) return false
        if (!file.name.startsWith("backup-") || !file.name.endsWith(".zip") || !file.isFile) {
            return false
        }
        val deleted = file.delete()
        if (deleted) bumpBackupsRevision()
        return deleted
    }

    /** Weekly background safety backup (no-op if one was made recently). */
    suspend fun maybeCreateScheduledBackup() {
        val last = preferences.lastInternalBackupAt.first()
        val now = System.currentTimeMillis()
        if (last > 0L && now - last < AUTO_BACKUP_INTERVAL_MS) return
        // Nothing worth protecting on a pristine install.
        if (dao.getAllSaveSlotsOnce().isEmpty() && dao.getUserProfileOnce() == null) return
        runCatching { createInternalBackup("auto") }
    }

    fun inspect(file: File): BackupManifest = BackupArchive.readManifest(file)

    /**
     * Replaces the live workspace, all save slots and all preferences with
     * the contents of [zipFile], remapping photo paths to this install's
     * media directory. A safety backup of the current data is written first;
     * if that fails the restore aborts before anything is overwritten.
     *
     * @throws BackupException if the file is not a usable backup.
     */
    suspend fun restoreFromFile(zipFile: File) {
        withContext(Dispatchers.IO) {
            // Stage the source first: the safety backup below prunes the
            // capped backup list and could otherwise delete the very file
            // being restored (e.g. restoring the oldest internal backup).
            val sourceStaging =
                File(appContext.cacheDir, "restore-source-${System.currentTimeMillis()}.zip")
            zipFile.copyTo(sourceStaging, overwrite = true)
            try {
                createInternalBackup("pre-restore")

                val staging =
                    File(appContext.cacheDir, "restore-staging-${System.currentTimeMillis()}")
                val mediaStaging =
                    File(appContext.cacheDir, "restore-media-${System.currentTimeMillis()}")
                try {
                    val loaded = BackupArchive.loadBackup(sourceStaging, staging)
                    val mediaDir = mediaStore.mediaDirectory()
                    mediaDir.mkdirs()
                    mediaStaging.mkdirs()
                    // Extract media under temp names first; they are copied
                    // into the media dir only after the DB transaction commits,
                    // so a failure never overwrites photos for a restore that
                    // did not happen.
                    val stagedMedia = loaded.mediaFiles.mapValues { (basename, extracted) ->
                        File(mediaStaging, basename).also { extracted.copyTo(it, overwrite = true) }
                    }
                    val availableBasenames = stagedMedia.keys +
                        (mediaDir.listFiles()?.map { it.name }?.toSet().orEmpty())
                    val remapped = BackupArchive.remapMediaPaths(
                        payload = loaded.payload,
                        targetMediaDir = mediaDir,
                        availableBasenames = availableBasenames
                    )

                    // Workspace + slot table commit together.
                    dao.replaceWorkspaceAndSlots(remapped.liveWorkspace, remapped.saveSlots)
                    stagedMedia.forEach { (basename, temp) ->
                        temp.copyTo(File(mediaDir, basename), overwrite = true)
                    }
                    preferences.restoreAll(remapped.preferences)

                    // The restored active slot may not exist in the backup's
                    // slot table (older backup formats); fall back sensibly.
                    val restoredActive = preferences.activeSlotId.first()
                    if (restoredActive.isNullOrBlank() ||
                        remapped.saveSlots.none { it.id == restoredActive }
                    ) {
                        preferences.setActiveSlotId(
                            remapped.saveSlots.firstOrNull { !it.isEmpty }?.id
                                ?: remapped.saveSlots.firstOrNull()?.id
                        )
                    }
                } finally {
                    staging.deleteRecursively()
                    mediaStaging.deleteRecursively()
                }
            } finally {
                sourceStaging.delete()
            }
        }
    }

    internal class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            super.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            super.write(b, off, len)
            bytesWritten += len
        }
    }
}
