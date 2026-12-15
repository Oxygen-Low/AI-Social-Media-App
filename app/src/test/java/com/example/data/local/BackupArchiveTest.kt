package com.example.data.local

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupArchiveTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun samplePayload(mediaDir: File): BackupPayload {
        val avatar = File(mediaDir, "avatar.jpg").apply { writeBytes("fake-avatar".toByteArray()) }
        val postImage = File(mediaDir, "post.jpg").apply { writeBytes("fake-post".toByteArray()) }
        val user = UserProfileEntity(
            id = 1, name = "Alex Rivera", username = "alex.rivera", bio = "bio",
            avatarPath = avatar.absolutePath, universeDescription = "universe",
            loreDescription = "lore", updatedAt = 111L
        )
        val character = AiCharacterEntity(
            id = "char_maya", name = "Maya Chen", username = "maya.atelier", bio = "bio",
            personalityPrompt = "warm", avatarPath = postImage.absolutePath,
            accentIndex = 2, followerCount = 4820, relationshipScore = 12,
            relationshipTitle = "Friend", createdAt = 1000L
        )
        val post = SocialPostEntity(
            id = "post_1", authorId = "char_maya", isUserAuthor = false,
            textContent = "hello", imagePath = postImage.absolutePath,
            imageStatus = ImageStatus.READY.name, likeCount = 7, trendingTag = "Tag",
            createdAt = 2000L
        )
        val comment = PostCommentEntity(
            id = "cmt_1", postId = "post_1", authorId = "char_maya", isUserAuthor = false,
            authorName = "Maya Chen", authorUsername = "maya.atelier",
            authorAvatarPath = avatar.absolutePath, textContent = "nice", createdAt = 2100L
        )
        val message = DirectMessageEntity(
            id = "dm_1", characterId = "char_maya", isFromUser = false,
            textContent = "hey", createdAt = 2200L
        )
        val history = HistoryEntryEntity(
            id = "hist_1", entryType = HistoryEntryType.EVENT.name, title = "Event",
            description = "d", resultDescription = "r", impactSummary = "i",
            linkedPostId = null, trendingTag = null, createdAt = 2300L
        )
        val live = WorkspaceSnapshot(
            userProfile = user,
            characters = listOf(character),
            posts = listOf(post),
            comments = listOf(comment),
            messages = listOf(message),
            historyEntries = listOf(history),
            themeName = "MIDNIGHT"
        )
        val slotSnapshot = live
        val slots = listOf(
            SaveSlotEntity(
                id = "slot_1", slotNumber = 1, title = "Main Timeline",
                universeDescription = "universe", isEmpty = false,
                previewUserName = "Alex Rivera", previewUserUsername = "alex.rivera",
                previewUserAvatarPath = avatar.absolutePath,
                characterCount = 1, postCount = 1, messageCount = 1,
                themeName = "MIDNIGHT",
                snapshotJson = SlotSnapshotCodec.encode(slotSnapshot),
                updatedAt = 4000L
            ),
            SaveSlotEntity(
                id = "slot_2", slotNumber = 2, title = "Save Slot 2",
                isEmpty = true, snapshotJson = "", updatedAt = 4100L
            )
        )
        return BackupPayload(
            createdAtEpochMs = 1_700_000_000_000L,
            appVersionName = "1.2.3",
            appVersionCode = 42,
            liveWorkspace = live,
            saveSlots = slots,
            preferences = mapOf(
                "app_theme" to BackupPreferenceValue.Str("MIDNIGHT"),
                "auto_reactions_enabled" to BackupPreferenceValue.Bool(false),
                "dismissed_update_version_code" to BackupPreferenceValue.IntVal(42),
                "last_internal_backup_at" to BackupPreferenceValue.LongVal(123L),
                "some_float" to BackupPreferenceValue.FloatVal(1.5f),
                "some_set" to BackupPreferenceValue.StringSetVal(setOf("b", "a"))
            )
        )
    }

    private fun writeZip(payload: BackupPayload): File {
        val media = BackupArchive.referencedMediaFiles(payload)
        val zipFile = temp.newFile("backup.zip")
        FileOutputStream(zipFile).use { out ->
            BackupArchive.writeBackupZip(payload, media, out)
        }
        return zipFile
    }

    @Test
    fun roundTripPreservesPayloadAndMedia() {
        val mediaDir = temp.newFolder("deviceA-media")
        val payload = samplePayload(mediaDir)

        val referenced = BackupArchive.referencedMediaFiles(payload)
        assertEquals(setOf("avatar.jpg", "post.jpg"), referenced.keys)

        val zipFile = writeZip(payload)
        val manifest = BackupArchive.readManifest(zipFile)
        assertEquals(CURRENT_DB_VERSION, manifest.dbVersion)
        assertEquals(2, manifest.saveSlotCount)
        assertEquals(1, manifest.characterCount)
        assertEquals(1, manifest.postCount)
        assertEquals(1, manifest.messageCount)
        assertEquals(2, manifest.mediaFileCount)
        assertEquals(1_700_000_000_000L, manifest.createdAtEpochMs)

        val extractDir = temp.newFolder("extracted")
        val loaded = BackupArchive.loadBackup(zipFile, extractDir)
        assertEquals(payload.liveWorkspace, loaded.payload.liveWorkspace)
        assertEquals(payload.saveSlots, loaded.payload.saveSlots)
        assertEquals(payload.preferences, loaded.payload.preferences)
        assertEquals(setOf("avatar.jpg", "post.jpg"), loaded.mediaFiles.keys)
        assertEquals(
            "fake-avatar",
            loaded.mediaFiles.getValue("avatar.jpg").readText()
        )
        assertEquals("fake-post", loaded.mediaFiles.getValue("post.jpg").readText())
    }

    @Test
    fun remapMediaPathsRepointsToTargetDirAndDropsMissingFiles() {
        val deviceA = temp.newFolder("deviceA-media")
        val payload = samplePayload(deviceA)
        val zipFile = writeZip(payload)
        val extractDir = temp.newFolder("extracted")
        val loaded = BackupArchive.loadBackup(zipFile, extractDir)

        val targetMediaDir = temp.newFolder("deviceB-media")
        // Only avatar.jpg came with the backup; post.jpg exists on this
        // device already (e.g. from the live install), so it is kept via
        // its original path; gone.jpg exists nowhere and must be dropped.
        File(targetMediaDir, "post.jpg").writeBytes("already-here".toByteArray())
        val payloadWithMissing = loaded.payload.copy(
            liveWorkspace = loaded.payload.liveWorkspace.copy(
                posts = loaded.payload.liveWorkspace.posts.map {
                    it.copy(imagePath = "/nonexistent-device/media/gone.jpg")
                }
            )
        )

        val remapped = BackupArchive.remapMediaPaths(
            payloadWithMissing,
            targetMediaDir,
            availableBasenames = setOf("avatar.jpg", "post.jpg")
        )

        assertEquals(
            File(targetMediaDir, "avatar.jpg").absolutePath,
            remapped.liveWorkspace.userProfile?.avatarPath
        )
        assertEquals(
            File(targetMediaDir, "post.jpg").absolutePath,
            remapped.liveWorkspace.characters.single().avatarPath
        )
        assertNull(remapped.liveWorkspace.posts.single().imagePath)

        // Slot previews and the snapshot embedded inside save slots are
        // remapped too.
        val remappedSlot = remapped.saveSlots.first { it.id == "slot_1" }
        assertEquals(
            File(targetMediaDir, "avatar.jpg").absolutePath,
            remappedSlot.previewUserAvatarPath
        )
        val decodedSlot = SlotSnapshotCodec.decode(remappedSlot.snapshotJson)
        assertEquals(
            File(targetMediaDir, "post.jpg").absolutePath,
            decodedSlot.characters.single().avatarPath
        )
        // The empty slot is untouched.
        assertEquals("", remapped.saveSlots.first { it.id == "slot_2" }.snapshotJson)
    }

    @Test
    fun rejectsNonBackupFiles() {
        val notBackup = temp.newFile("not-a-backup.zip")
        ZipOutputStream(FileOutputStream(notBackup)).use { zip ->
            zip.putNextEntry(ZipEntry("backup.json"))
            zip.write(JSONObject().put("format", "something-else").toString().toByteArray())
            zip.closeEntry()
        }
        assertBackupRejected(notBackup)
    }

    @Test
    fun rejectsBackupsFromNewerDatabaseVersions() {
        val newer = temp.newFile("newer.zip")
        ZipOutputStream(FileOutputStream(newer)).use { zip ->
            zip.putNextEntry(ZipEntry("backup.json"))
            zip.write(
                JSONObject()
                    .put("format", BackupArchive.FORMAT_ID)
                    .put("formatVersion", BackupArchive.FORMAT_VERSION)
                    .put("dbVersion", CURRENT_DB_VERSION + 1)
                    .toString().toByteArray()
            )
            zip.closeEntry()
        }
        assertBackupRejected(newer)
    }

    @Test
    fun zipSlipEntriesCannotEscapeExtractionDirectory() {
        val mediaDir = temp.newFolder("media")
        val payload = samplePayload(mediaDir)
        val real = writeZip(payload)

        // Rebuild the zip with a hostile media entry added.
        val hostile = temp.newFile("hostile.zip")
        java.util.zip.ZipFile(real).use { source ->
            ZipOutputStream(FileOutputStream(hostile)).use { zip ->
                val entries = source.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    zip.putNextEntry(ZipEntry(entry.name))
                    source.getInputStream(entry).use { it.copyTo(zip) }
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry("media/../../evil.jpg"))
                zip.write("evil".toByteArray())
                zip.closeEntry()
            }
        }

        val extractDir = temp.newFolder("extract")
        BackupArchive.loadBackup(hostile, extractDir)
        assertFalse(File(extractDir.parentFile, "evil.jpg").exists())
        assertFalse(File(extractDir.parentFile.parentFile, "evil.jpg").exists())
        // The entry is contained as a plain basename inside the target dir.
        assertTrue(File(extractDir, "evil.jpg").exists())
    }

    private fun assertBackupRejected(zipFile: File) {
        try {
            BackupArchive.readManifest(zipFile)
            fail("Expected BackupException for ${zipFile.name}")
        } catch (e: BackupException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }
}
