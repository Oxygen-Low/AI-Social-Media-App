package com.example.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ai.SocialAiService
import com.example.data.AiSocialMediaRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupManagerTest {

    private lateinit var context: Context
    private lateinit var db: AiSocialMediaDatabase
    private lateinit var dao: AiSocialMediaDao
    private lateinit var prefs: PreferencesRepository
    private lateinit var mediaStore: LocalMediaStore
    private lateinit var manager: BackupManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AiSocialMediaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.aiSocialMediaDao()
        prefs = PreferencesRepository(context)
        mediaStore = LocalMediaStore(context)
        manager = BackupManager(context, dao, mediaStore, prefs)
        DatabaseSnapshots.backupDir(context).listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedMinimalWorld() {
        dao.upsertUserProfile(
            UserProfileEntity(
                id = 1, name = "Alex Rivera", username = "alex.rivera",
                bio = "bio", updatedAt = 111L
            )
        )
        dao.upsertSaveSlot(
            SaveSlotEntity(
                id = "slot_1", slotNumber = 1, title = "Main Timeline",
                isEmpty = false, snapshotJson = "{}", updatedAt = 222L
            )
        )
    }

    @Test
    fun createInternalBackupIsListedWithReason() {
        runBlocking {
            seedMinimalWorld()
            val revisionBefore = manager.internalBackupsRevision.value

            val file = manager.createInternalBackup("slot-save")

            assertTrue(file.exists())
            assertEquals(
                DatabaseSnapshots.backupDir(context).canonicalPath,
                file.canonicalFile.parent
            )
            val listed = manager.listInternalBackups()
            assertEquals(1, listed.size)
            assertEquals("slot-save", listed.single().reason)
            assertEquals(file, listed.single().file)
            assertTrue(listed.single().sizeBytes > 0)
            assertTrue(manager.internalBackupsRevision.value > revisionBefore)
            assertEquals(file, manager.latestInternalBackup()?.file)
            // The written zip really holds the seeded world.
            assertEquals(1, manager.inspect(file).saveSlotCount)
        }
    }

    @Test
    fun backupCapOfTenAutoDeletesOldestBeforeWritingNext() {
        runBlocking {
            seedMinimalWorld()
            val created = mutableListOf<File>()
            val baseTime = 1_700_000_000_000L

            repeat(MAX_INTERNAL_BACKUPS) { index ->
                val reason = if (index % 3 == 0) "manual" else "slot-save"
                val file = manager.createInternalBackup(reason)
                // Deterministic oldest-first ordering regardless of wall clock.
                file.setLastModified(baseTime + index * 60_000L)
                created += file
            }
            assertEquals(MAX_INTERNAL_BACKUPS, manager.listInternalBackups().size)
            assertTrue(created.first().exists())

            // At the cap: writing one more must auto-delete the oldest.
            val eleventh = manager.createInternalBackup("slot-save")

            val listed = manager.listInternalBackups()
            assertEquals(MAX_INTERNAL_BACKUPS, listed.size)
            assertFalse("oldest backup should be auto-deleted", created.first().exists())
            assertTrue(created[1].exists())
            assertTrue(eleventh.exists())
            assertEquals(eleventh, listed.first().file)
            assertTrue(listed.drop(1).all { it.file in created.drop(1) })
        }
    }

    @Test
    fun deleteInternalBackupOnlyDeletesBackupsInsideBackupsDir() {
        runBlocking {
            seedMinimalWorld()
            val inside = manager.createInternalBackup("manual")
            assertTrue(manager.deleteInternalBackup(inside))
            assertFalse(inside.exists())
            assertTrue(manager.listInternalBackups().isEmpty())

            // Same-looking name outside the backups dir: refused.
            val outside = File(context.cacheDir, inside.name).apply { writeBytes(byteArrayOf(1)) }
            assertFalse(manager.deleteInternalBackup(outside))
            assertTrue(outside.exists())

            // Non-backup file inside the backups dir: refused.
            val stray = File(DatabaseSnapshots.backupDir(context), "notes.txt")
                .apply { writeText("keep me") }
            assertFalse(manager.deleteInternalBackup(stray))
            assertTrue(stray.exists())
        }
    }

    @Test
    fun savingSaveSlotTriggersAutomaticSlotSaveBackup() {
        runBlocking {
            dao.upsertUserProfile(
                UserProfileEntity(
                    id = 1, name = "Alex Rivera", username = "alex.rivera",
                    bio = "bio", updatedAt = 111L
                )
            )
            dao.upsertSaveSlot(
                SaveSlotEntity(id = "slot_1", slotNumber = 1, title = "Save Slot 1", isEmpty = true)
            )
            val repository = AiSocialMediaRepository(
                dao = dao,
                mediaStore = mediaStore,
                preferences = prefs,
                aiService = SocialAiService(
                    beaverApiKeyProvider = { "" },
                    hordeApiKeyProvider = { "" }
                ),
                backupManager = manager
            )

            val saved = repository.saveCurrentToSlot("slot_1")
            assertNotNull(saved)

            // The backup runs on the repository's background scope: poll for it.
            var found: InternalBackupInfo? = null
            val deadline = System.currentTimeMillis() + 15_000L
            while (System.currentTimeMillis() < deadline) {
                found = manager.listInternalBackups().firstOrNull { it.reason == "slot-save" }
                if (found != null) break
                Thread.sleep(50)
            }
            assertNotNull("expected an automatic slot-save backup", found)
            assertEquals(1, manager.inspect(found!!.file).saveSlotCount)
        }
    }
}
