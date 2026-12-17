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
        // Cheap common-case check: with no pending WAL frames the header's
        // user_version is authoritative, so an up-to-date database is
        // skipped without opening it (this runs on every cold start).
        val wal = File(dbFile.path + "-wal")
        if (!(wal.exists() && wal.length() > 0) && readHeaderVersion(dbFile) == CURRENT_DB_VERSION) {
            return null
        }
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
            prunePreMigrationSnapshots(backupDir(context), keep = MAX_PRE_MIGRATION_SNAPSHOTS)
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

    /**
     * Reads the SQLite `user_version` straight from the file header (offset
     * 60, big-endian). Only meaningful when no WAL frames are pending; null
     * when the file is missing/short/not a SQLite database.
     */
    private fun readHeaderVersion(dbFile: File): Int? = runCatching {
        dbFile.inputStream().use { input ->
            val header = ByteArray(100)
            var read = 0
            while (read < header.size) {
                val n = input.read(header, read, header.size - read)
                if (n <= 0) return@use null
                read += n
            }
            val magic = String(header, 0, 16, Charsets.ISO_8859_1)
            if (magic != "SQLite format 3\u0000") return@use null
            ((header[60].toInt() and 0xFF) shl 24) or
                ((header[61].toInt() and 0xFF) shl 16) or
                ((header[62].toInt() and 0xFF) shl 8) or
                (header[63].toInt() and 0xFF)
        }
    }.getOrNull()

    /**
     * Prunes pre-migration snapshots by snapshot (a `.db` plus its WAL/SHM/
     * journal sidecars), keeping the [keep] newest databases. The shared
     * [pruneBackups] counts files, which would let 2–3 sidecars exhaust the
     * whole budget and could delete a `.db` while keeping its sidecars.
     */
    private fun prunePreMigrationSnapshots(dir: File, keep: Int) {
        val dbs = dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("pre-migration-") && it.name.endsWith(".db") }
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }.thenByDescending { it.name }
            )
            ?: return
        val keptNames = dbs.take(keep).map { it.name }.toSet()
        dbs.drop(keep).forEach { db ->
            runCatching { db.delete() }
            SIDECAR_SUFFIXES.forEach { suffix -> runCatching { File(db.path + suffix).delete() } }
        }
        // Orphan sidecars left by earlier (file-count based) pruning runs.
        dir.listFiles()?.forEach { file ->
            if (!file.isFile || !file.name.startsWith("pre-migration-")) return@forEach
            if (file.name.endsWith(".db")) return@forEach
            val base = SIDECAR_SUFFIXES.fold(file.name) { name, suffix -> name.removeSuffix(suffix) }
            if (base !in keptNames) runCatching { file.delete() }
        }
    }

    private val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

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
