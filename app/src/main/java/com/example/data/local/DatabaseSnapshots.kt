package com.example.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** On-disk database file name (also the legacy-rename target). */
internal const val DATABASE_FILE_NAME = "ai_social_media_offline.db"

private const val SNAPSHOT_TAG = "DatabaseSnapshots"
private const val MAX_PRE_MIGRATION_SNAPSHOTS = 5

/**
 * Raw pre-migration snapshots of the SQLite file, taken before Room opens a
 * database whose version differs from the running build. If a future schema
 * change or migration ever misbehaves, the exact pre-upgrade bytes are still
 * in files/backups/ (recoverable via `adb run-as` on debug builds, and a
 * valid source for a manual restore into a fixed build). This complements —
 * never replaces — the explicit migrations in DatabaseMigrations.kt and the
 * user-facing zip backups in BackupManager.kt.
 */
object DatabaseSnapshots {

    fun backupDir(context: Context): File =
        File(context.filesDir, "backups").apply { if (!exists()) mkdirs() }

    /**
     * If the database file exists at a version other than
     * [CURRENT_DB_VERSION], checkpoint its WAL and copy the file (plus any
     * sidecars) into files/backups/, pruning to the newest
     * [MAX_PRE_MIGRATION_SNAPSHOTS]. Returns the snapshot, or null when no
     * migration is pending / the file cannot be read.
     */
    fun snapshotBeforeMigration(context: Context): File? {
        val dbFile = context.getDatabasePath(DATABASE_FILE_NAME)
        if (!dbFile.exists()) return null
        val oldVersion = readVersionAndCheckpoint(dbFile) ?: return null
        if (oldVersion == CURRENT_DB_VERSION) return null

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dest = File(
            backupDir(context),
            "pre-migration-v$oldVersion-to-v$CURRENT_DB_VERSION-$stamp.db"
        )
        return try {
            dbFile.copyTo(dest, overwrite = true)
            for (suffix in listOf("-wal", "-shm", "-journal")) {
                val sidecar = File(dbFile.path + suffix)
                if (sidecar.exists()) {
                    runCatching { sidecar.copyTo(File(dest.path + suffix), overwrite = true) }
                }
            }
            pruneBackups(backupDir(context), prefix = "pre-migration-", keep = MAX_PRE_MIGRATION_SNAPSHOTS)
            Log.i(
                SNAPSHOT_TAG,
                "Snapshotted database v$oldVersion before migration to v$CURRENT_DB_VERSION: ${dest.name}"
            )
            dest
        } catch (e: Exception) {
            Log.w(SNAPSHOT_TAG, "Failed to snapshot database before migration", e)
            dest.delete()
            null
        }
    }

    private fun readVersionAndCheckpoint(dbFile: File): Int? = try {
        SQLiteDatabase.openDatabase(
            dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE
        ).use { db ->
            // Fold any WAL frames into the main file so the copy is complete,
            // then report the schema version Room is about to migrate from.
            runCatching {
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
            db.version
        }
    } catch (e: Exception) {
        Log.w(SNAPSHOT_TAG, "Could not inspect database version before migration", e)
        null
    }

    /** Deletes all but the [keep] newest files in [dir] whose name starts
     *  with [prefix]. Shared by pre-migration snapshots and zip backups. */
    fun pruneBackups(dir: File, prefix: String, keep: Int) {
        val files = dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(prefix) }
            // Timestamped names break lastModified ties deterministically.
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }.thenByDescending { it.name }
            )
            ?: return
        files.drop(keep).forEach { stale ->
            runCatching { stale.delete() }
        }
    }
}
