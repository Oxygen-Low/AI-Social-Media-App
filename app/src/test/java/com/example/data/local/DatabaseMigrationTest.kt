package com.example.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        for (name in listOf(TEST_DB_NAME, DATABASE_FILE_NAME)) {
            context.deleteDatabase(name)
            deleteSidecars(context.getDatabasePath(name))
        }
        DatabaseSnapshots.backupDir(context).listFiles()?.forEach { it.delete() }
    }

    private fun deleteSidecars(dbFile: File) {
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            File(dbFile.path + suffix).delete()
        }
    }

    /** Creates a database file at [version] with the given DDL/DML applied,
     *  the way an older build's Room would have left it on disk. */
    private fun createOldDatabase(name: String, version: Int, statements: List<String>): File {
        val dbFile = context.getDatabasePath(name)
        dbFile.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            statements.forEach { db.execSQL(it) }
            db.version = version
        }
        return dbFile
    }

    private fun openRoom(name: String) = Room.databaseBuilder(
        context, AiSocialMediaDatabase::class.java, name
    )
        .addMigrations(*ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun migrate7To8PreservesAllData() {
        createOldDatabase(
            TEST_DB_NAME, version = 7,
            statements = V8_DDL.filterNot { it.contains("history_entries") } + listOf(
                V7_HISTORY_DDL,
                "INSERT INTO user_profile VALUES (1, 'Alex Rivera', 'alex.rivera', 'bio text', NULL, 'universe', 'lore', 111)",
                "INSERT INTO ai_characters VALUES ('char_maya', 'Maya Chen', 'maya.atelier', 'ceramics', 'warm', '', NULL, 0, 4820, 1, 0, 1, 0, 1, 42, 'Close Friend', 1000)",
                "INSERT INTO social_posts VALUES ('post_1', 'char_maya', 0, 'hello feed', NULL, NULL, 'NONE', NULL, 7, 0, 2, 0, 'MorningRituals', 2000)",
                "INSERT INTO post_comments VALUES ('cmt_1', 'post_1', 'char_maya', 0, 'Maya Chen', 'maya.atelier', NULL, 'nice', 2100)",
                "INSERT INTO direct_messages VALUES ('dm_1', 'char_maya', 0, 'hey there', 2200)",
                "INSERT INTO save_slots VALUES ('slot_1', 1, 'Main Timeline', '', 'universe', 1, 'Alex Rivera', 'alex.rivera', NULL, 1, 1, 1, 'MIDNIGHT', '{}', 3000)",
                "INSERT INTO history_entries VALUES ('hist_1', 'EVENT', 'Pier Art Walk', 'desc', 'result', 'impact', '[]', 1, 'Join in', 1, 17, '[]', NULL, NULL, 4000)"
            )
        )

        val db = openRoom(TEST_DB_NAME)
        try {
            runBlocking {
                val dao = db.aiSocialMediaDao()
                assertEquals("Alex Rivera", dao.getUserProfileOnce()?.name)
                assertEquals("lore", dao.getUserProfileOnce()?.loreDescription)
                val characters = dao.getAllCharactersOnce()
                assertEquals(1, characters.size)
                // v8 -> v9: the personality text moved into the description.
                assertEquals("warm", characters.single().loreDescription)
                assertEquals(42, characters.single().relationshipScore)
                assertEquals("Close Friend", characters.single().relationshipTitle)
                assertEquals(1, dao.getAllPostsOnce().size)
                assertEquals(7, dao.getAllPostsOnce().single().likeCount)
                assertEquals(1, dao.getAllCommentsOnce().size)
                assertEquals(1, dao.getAllMessagesOnce().size)
                assertEquals(1, dao.getAllSaveSlotsOnce().size)
                // v7-only dice columns are dropped; every surviving field stays.
                val history = dao.getAllHistoryEntriesOnce().single()
                assertEquals("Pier Art Walk", history.title)
                assertEquals("Join in", history.selectedOptionLabel)
                assertEquals(4000L, history.createdAt)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate8To9MergesPersonalityIntoDescription() {
        createOldDatabase(
            TEST_DB_NAME, version = 8,
            statements = V8_DDL + listOf(
                V8_HISTORY_DDL_FOR_TEST,
                "INSERT INTO user_profile VALUES (1, 'Alex Rivera', 'alex.rivera', 'bio text', NULL, 'universe', 'lore', 111)",
                "INSERT INTO ai_characters VALUES ('char_both', 'Both Case', 'both.case', 'bio', 'Warm and witty.', 'Started by the pier.', NULL, 1, 100, 1, 0, 1, 0, 1, 7, 'Friend', 1000)",
                "INSERT INTO ai_characters VALUES ('char_voice_only', 'Voice Only', 'voice.only', 'bio', 'Dry courier voice.', '', NULL, 2, 200, 1, 1, 1, 0, 0, 0, 'New Acquaintance', 1100)",
                "INSERT INTO ai_characters VALUES ('char_lore_only', 'Lore Only', 'lore.only', 'bio', '', 'Only lore here.', NULL, 3, 300, 0, 0, 1, 0, 0, 0, 'New Acquaintance', 1200)"
            )
        )

        val db = openRoom(TEST_DB_NAME)
        try {
            runBlocking {
                val byId = db.aiSocialMediaDao().getAllCharactersOnce().associateBy { it.id }
                assertEquals(3, byId.size)
                // Both texts survive, personality first; nothing is dropped.
                assertEquals(
                    "Warm and witty. Started by the pier.",
                    byId.getValue("char_both").loreDescription
                )
                assertEquals("Dry courier voice.", byId.getValue("char_voice_only").loreDescription)
                assertEquals("Only lore here.", byId.getValue("char_lore_only").loreDescription)
                // Every other field is copied unchanged.
                val both = byId.getValue("char_both")
                assertEquals("Both Case", both.name)
                assertEquals(1, both.accentIndex)
                assertEquals(100, both.followerCount)
                assertEquals(true, both.isUserCreated)
                assertEquals(7, both.relationshipScore)
                assertEquals("Friend", both.relationshipTitle)
                assertEquals(1000L, both.createdAt)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate9To10AddsDayIndexStampedDayOne() {
        createOldDatabase(
            TEST_DB_NAME, version = 9,
            statements = V9_DDL + listOf(
                V8_HISTORY_DDL_FOR_TEST,
                "INSERT INTO user_profile VALUES (1, 'Alex Rivera', 'alex.rivera', 'bio text', NULL, 'universe', 'lore', 111)",
                "INSERT INTO ai_characters VALUES ('char_maya', 'Maya Chen', 'maya.atelier', 'ceramics', 'warm', NULL, 0, 4820, 1, 0, 1, 0, 1, 42, 'Close Friend', 1000)",
                "INSERT INTO social_posts VALUES ('post_1', 'char_maya', 0, 'day one post', NULL, NULL, 'NONE', NULL, 7, 0, 2, 0, 'MorningRituals', 2000)",
                "INSERT INTO post_comments VALUES ('cmt_1', 'post_1', 'char_maya', 0, 'Maya Chen', 'maya.atelier', NULL, 'nice', 2100)",
                "INSERT INTO direct_messages VALUES ('dm_1', 'char_maya', 0, 'hey there', 2200)",
                "INSERT INTO history_entries VALUES ('hist_1', 'EVENT', 'Pier Art Walk', 'desc', 'result', 'impact', '[]', 1, 'Join in', '[]', NULL, NULL, 4000)"
            )
        )

        val db = openRoom(TEST_DB_NAME)
        try {
            runBlocking {
                val dao = db.aiSocialMediaDao()
                val post = dao.getAllPostsOnce().single()
                assertEquals("day one post", post.textContent)
                assertEquals(1, post.dayIndex)
                assertEquals(1, dao.getAllCommentsOnce().single().dayIndex)
                assertEquals(1, dao.getAllMessagesOnce().single().dayIndex)
                val history = dao.getAllHistoryEntriesOnce().single()
                assertEquals("Pier Art Walk", history.title)
                assertTrue(history.relationshipsJson == null && history.checkpoint == null)
                assertTrue(post.checkpoint == null)
                assertEquals(1, history.dayIndex)
                assertEquals(42, dao.getAllCharactersOnce().single().relationshipScore)
                assertEquals(1, dao.getCurrentDayOnce())
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun salvageMigrationFromUnknownOldVersionPreservesData() {
        // A plausible pre-v7 schema: several columns/entities missing, one
        // table (history_entries) not existing at all. The salvage migration
        // must copy what exists and default the rest — never wipe.
        createOldDatabase(
            TEST_DB_NAME, version = 3,
            statements = listOf(
                "CREATE TABLE IF NOT EXISTS `user_profile` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `username` TEXT NOT NULL, `bio` TEXT NOT NULL, `avatarPath` TEXT, `universeDescription` TEXT NOT NULL, PRIMARY KEY(`id`))",
                "CREATE TABLE IF NOT EXISTS `ai_characters` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `username` TEXT NOT NULL, `bio` TEXT NOT NULL, `personalityPrompt` TEXT NOT NULL, `avatarPath` TEXT, `accentIndex` INTEGER NOT NULL, `followerCount` INTEGER NOT NULL, `isFollowing` INTEGER NOT NULL, `isAutoGenerated` INTEGER NOT NULL, `isRetained` INTEGER NOT NULL, `isNewsAccount` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                "CREATE TABLE IF NOT EXISTS `social_posts` (`id` TEXT NOT NULL, `authorId` TEXT NOT NULL, `isUserAuthor` INTEGER NOT NULL, `textContent` TEXT NOT NULL, `imagePath` TEXT, `likeCount` INTEGER NOT NULL, `repostCount` INTEGER NOT NULL, `trendingTag` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                CREATE_POST_COMMENTS_V8_FOR_TEST,
                CREATE_DIRECT_MESSAGES_V8_FOR_TEST,
                CREATE_SAVE_SLOTS_V8_FOR_TEST,
                "INSERT INTO user_profile VALUES (1, 'Old User', 'old.user', 'old bio', NULL, 'old universe')",
                "INSERT INTO ai_characters VALUES ('char_old', 'Old Cast', 'old.cast', 'bio', 'prompt', NULL, 3, 900, 1, 0, 1, 0, 500)",
                "INSERT INTO social_posts VALUES ('post_old', 'char_old', 0, 'an old post', NULL, 9, 1, 'OldTag', 600)",
                "INSERT INTO save_slots VALUES ('slot_1', 1, 'Main Timeline', '', 'old universe', 1, 'Old User', 'old.user', NULL, 1, 1, 0, 'MIDNIGHT', '{}', 700)"
            )
        )

        val db = openRoom(TEST_DB_NAME)
        try {
            runBlocking {
                val dao = db.aiSocialMediaDao()
                val user = dao.getUserProfileOnce()
                assertEquals("Old User", user?.name)
                assertEquals("", user?.loreDescription)
                assertEquals(0L, user?.updatedAt)

                val character = dao.getAllCharactersOnce().single()
                assertEquals("Old Cast", character.name)
                // Legacy personality column is merged into the description.
                assertEquals("prompt", character.loreDescription)
                assertEquals(3, character.accentIndex)
                assertEquals(0, character.relationshipScore)
                assertEquals("New Acquaintance", character.relationshipTitle)
                assertEquals(false, character.isUserCreated)

                val post = dao.getAllPostsOnce().single()
                assertEquals("an old post", post.textContent)
                assertEquals(9, post.likeCount)
                assertEquals(ImageStatus.NONE.name, post.imageStatus)
                assertEquals(1, post.dayIndex)

                assertEquals(1, dao.getAllSaveSlotsOnce().size)
                assertTrue(dao.getAllHistoryEntriesOnce().isEmpty())
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun snapshotBeforeMigrationOnlyWhenVersionDiffers() {
        val dbFile = context.getDatabasePath(DATABASE_FILE_NAME)
        dbFile.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(CREATE_USER_PROFILE_V8_FOR_TEST)
            db.execSQL("INSERT INTO user_profile VALUES (1, 'Alex', 'alex', 'bio', NULL, 'universe', '', 1)")
            db.version = 7
        }

        val snapshot = DatabaseSnapshots.snapshotBeforeMigration(context)
        assertNotNull(snapshot)
        assertTrue(snapshot!!.exists())
        assertTrue(snapshot.name.contains("v7-to-v$CURRENT_DB_VERSION"))
        val snapshotVersion = SQLiteDatabase.openDatabase(
            snapshot.absolutePath, null, SQLiteDatabase.OPEN_READONLY
        ).use { it.version }
        assertEquals(7, snapshotVersion)

        // Once on the current version, plain launches take no snapshot.
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { it.version = CURRENT_DB_VERSION }
        assertNull(DatabaseSnapshots.snapshotBeforeMigration(context))
    }

    @Test
    fun replaceAllSaveSlotsSwapsTableAtomically() {
        val db = Room.inMemoryDatabaseBuilder(context, AiSocialMediaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking {
                val dao = db.aiSocialMediaDao()
                dao.upsertSaveSlots(
                    listOf(
                        SaveSlotEntity(id = "slot_a", slotNumber = 1, title = "A"),
                        SaveSlotEntity(id = "slot_b", slotNumber = 2, title = "B")
                    )
                )
                dao.replaceAllSaveSlots(
                    listOf(SaveSlotEntity(id = "slot_c", slotNumber = 1, title = "C"))
                )
                assertEquals(listOf("slot_c"), dao.getAllSaveSlotsOnce().map { it.id })
            }
        } finally {
            db.close()
        }
    }

    private companion object {
        const val TEST_DB_NAME = "migration_test.db"

        // v8 DDL (same statements Room generates) for building old files.
        val V8_DDL = listOf(
            "CREATE TABLE IF NOT EXISTS `user_profile` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `username` TEXT NOT NULL, `bio` TEXT NOT NULL, `avatarPath` TEXT, `universeDescription` TEXT NOT NULL, `loreDescription` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `ai_characters` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `username` TEXT NOT NULL, `bio` TEXT NOT NULL, `personalityPrompt` TEXT NOT NULL, `loreDescription` TEXT NOT NULL, `avatarPath` TEXT, `accentIndex` INTEGER NOT NULL, `followerCount` INTEGER NOT NULL, `isFollowing` INTEGER NOT NULL, `isAutoGenerated` INTEGER NOT NULL, `isRetained` INTEGER NOT NULL, `isNewsAccount` INTEGER NOT NULL, `isUserCreated` INTEGER NOT NULL, `relationshipScore` INTEGER NOT NULL, `relationshipTitle` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `social_posts` (`id` TEXT NOT NULL, `authorId` TEXT NOT NULL, `isUserAuthor` INTEGER NOT NULL, `textContent` TEXT NOT NULL, `imagePath` TEXT, `imagePrompt` TEXT, `imageStatus` TEXT NOT NULL, `imageError` TEXT, `likeCount` INTEGER NOT NULL, `isLikedByUser` INTEGER NOT NULL, `repostCount` INTEGER NOT NULL, `isRepostedByUser` INTEGER NOT NULL, `trendingTag` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `post_comments` (`id` TEXT NOT NULL, `postId` TEXT NOT NULL, `authorId` TEXT NOT NULL, `isUserAuthor` INTEGER NOT NULL, `authorName` TEXT NOT NULL, `authorUsername` TEXT NOT NULL, `authorAvatarPath` TEXT, `textContent` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `direct_messages` (`id` TEXT NOT NULL, `characterId` TEXT NOT NULL, `isFromUser` INTEGER NOT NULL, `textContent` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `save_slots` (`id` TEXT NOT NULL, `slotNumber` INTEGER NOT NULL, `title` TEXT NOT NULL, `notes` TEXT NOT NULL, `universeDescription` TEXT NOT NULL, `isEmpty` INTEGER NOT NULL, `previewUserName` TEXT NOT NULL, `previewUserUsername` TEXT NOT NULL, `previewUserAvatarPath` TEXT, `characterCount` INTEGER NOT NULL, `postCount` INTEGER NOT NULL, `messageCount` INTEGER NOT NULL, `themeName` TEXT NOT NULL, `snapshotJson` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )

        const val V7_HISTORY_DDL =
            "CREATE TABLE IF NOT EXISTS `history_entries` (`id` TEXT NOT NULL, `entryType` TEXT NOT NULL, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `resultDescription` TEXT NOT NULL, `impactSummary` TEXT NOT NULL, `optionsJson` TEXT NOT NULL, `selectedOptionIndex` INTEGER NOT NULL, `selectedOptionLabel` TEXT NOT NULL, `diceRollEnabled` INTEGER NOT NULL, `d20Value` INTEGER NOT NULL, `accountThoughtsJson` TEXT NOT NULL, `linkedPostId` TEXT, `trendingTag` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"

        const val CREATE_USER_PROFILE_V8_FOR_TEST =
            "CREATE TABLE IF NOT EXISTS `user_profile` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `username` TEXT NOT NULL, `bio` TEXT NOT NULL, `avatarPath` TEXT, `universeDescription` TEXT NOT NULL, `loreDescription` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        const val CREATE_POST_COMMENTS_V8_FOR_TEST =
            "CREATE TABLE IF NOT EXISTS `post_comments` (`id` TEXT NOT NULL, `postId` TEXT NOT NULL, `authorId` TEXT NOT NULL, `isUserAuthor` INTEGER NOT NULL, `authorName` TEXT NOT NULL, `authorUsername` TEXT NOT NULL, `authorAvatarPath` TEXT, `textContent` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        const val CREATE_DIRECT_MESSAGES_V8_FOR_TEST =
            "CREATE TABLE IF NOT EXISTS `direct_messages` (`id` TEXT NOT NULL, `characterId` TEXT NOT NULL, `isFromUser` INTEGER NOT NULL, `textContent` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        const val CREATE_SAVE_SLOTS_V8_FOR_TEST =
            "CREATE TABLE IF NOT EXISTS `save_slots` (`id` TEXT NOT NULL, `slotNumber` INTEGER NOT NULL, `title` TEXT NOT NULL, `notes` TEXT NOT NULL, `universeDescription` TEXT NOT NULL, `isEmpty` INTEGER NOT NULL, `previewUserName` TEXT NOT NULL, `previewUserUsername` TEXT NOT NULL, `previewUserAvatarPath` TEXT, `characterCount` INTEGER NOT NULL, `postCount` INTEGER NOT NULL, `messageCount` INTEGER NOT NULL, `themeName` TEXT NOT NULL, `snapshotJson` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        const val V8_HISTORY_DDL_FOR_TEST =
            "CREATE TABLE IF NOT EXISTS `history_entries` (`id` TEXT NOT NULL, `entryType` TEXT NOT NULL, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `resultDescription` TEXT NOT NULL, `impactSummary` TEXT NOT NULL, `optionsJson` TEXT NOT NULL, `selectedOptionIndex` INTEGER NOT NULL, `selectedOptionLabel` TEXT NOT NULL, `accountThoughtsJson` TEXT NOT NULL, `linkedPostId` TEXT, `trendingTag` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"

        // v9 DDL: ai_characters without personalityPrompt; every other table
        // identical to v8 (timeline tables gain dayIndex only in v10).
        val V9_DDL = listOf(
            "CREATE TABLE IF NOT EXISTS `user_profile` (`id` INTEGER NOT NULL, `name` TEXT NOT NULL, `username` TEXT NOT NULL, `bio` TEXT NOT NULL, `avatarPath` TEXT, `universeDescription` TEXT NOT NULL, `loreDescription` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `ai_characters` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `username` TEXT NOT NULL, `bio` TEXT NOT NULL, `loreDescription` TEXT NOT NULL, `avatarPath` TEXT, `accentIndex` INTEGER NOT NULL, `followerCount` INTEGER NOT NULL, `isFollowing` INTEGER NOT NULL, `isAutoGenerated` INTEGER NOT NULL, `isRetained` INTEGER NOT NULL, `isNewsAccount` INTEGER NOT NULL, `isUserCreated` INTEGER NOT NULL, `relationshipScore` INTEGER NOT NULL, `relationshipTitle` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `social_posts` (`id` TEXT NOT NULL, `authorId` TEXT NOT NULL, `isUserAuthor` INTEGER NOT NULL, `textContent` TEXT NOT NULL, `imagePath` TEXT, `imagePrompt` TEXT, `imageStatus` TEXT NOT NULL, `imageError` TEXT, `likeCount` INTEGER NOT NULL, `isLikedByUser` INTEGER NOT NULL, `repostCount` INTEGER NOT NULL, `isRepostedByUser` INTEGER NOT NULL, `trendingTag` TEXT, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `post_comments` (`id` TEXT NOT NULL, `postId` TEXT NOT NULL, `authorId` TEXT NOT NULL, `isUserAuthor` INTEGER NOT NULL, `authorName` TEXT NOT NULL, `authorUsername` TEXT NOT NULL, `authorAvatarPath` TEXT, `textContent` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `direct_messages` (`id` TEXT NOT NULL, `characterId` TEXT NOT NULL, `isFromUser` INTEGER NOT NULL, `textContent` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `save_slots` (`id` TEXT NOT NULL, `slotNumber` INTEGER NOT NULL, `title` TEXT NOT NULL, `notes` TEXT NOT NULL, `universeDescription` TEXT NOT NULL, `isEmpty` INTEGER NOT NULL, `previewUserName` TEXT NOT NULL, `previewUserUsername` TEXT NOT NULL, `previewUserAvatarPath` TEXT, `characterCount` INTEGER NOT NULL, `postCount` INTEGER NOT NULL, `messageCount` INTEGER NOT NULL, `themeName` TEXT NOT NULL, `snapshotJson` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
    }
}
