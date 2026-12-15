package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.R
import kotlinx.coroutines.flow.first
import java.io.File

@Database(
    entities = [
        UserProfileEntity::class,
        AiCharacterEntity::class,
        SocialPostEntity::class,
        PostCommentEntity::class,
        DirectMessageEntity::class,
        SaveSlotEntity::class,
        HistoryEntryEntity::class
    ],
    version = CURRENT_DB_VERSION,
    // Schemas are exported to app/schemas/ at build time (room.schemaLocation
    // in app/build.gradle.kts) so every future migration can be written and
    // tested against the exact previous schema. Commit the generated JSON.
    exportSchema = true
)
abstract class AiSocialMediaDatabase : RoomDatabase() {
    abstract fun aiSocialMediaDao(): AiSocialMediaDao

    companion object {
        private const val DB_NAME = DATABASE_FILE_NAME
        private const val LEGACY_DB_NAME = "persona_offline.db"

        @Volatile
        private var INSTANCE: AiSocialMediaDatabase? = null

        fun getInstance(context: Context): AiSocialMediaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(context: Context): AiSocialMediaDatabase {
            migrateLegacyDatabaseFile(context)
            // Snapshot the raw file before Room runs any migration, so a bad
            // upgrade can never be unrecoverable. No-op when the on-disk
            // version already matches this build (the common case).
            DatabaseSnapshots.snapshotBeforeMigration(context)
            return Room.databaseBuilder(
                context,
                AiSocialMediaDatabase::class.java,
                DB_NAME
            )
                // Explicit migrations only — deliberately NO destructive
                // fallback. An unhandled version hop (including downgrades)
                // throws with the data file untouched instead of wiping the
                // user's saves. See DatabaseMigrations.kt / DATA_SAFETY.md.
                .addMigrations(*ALL_MIGRATIONS)
                .build()
        }

        /**
         * Renames the pre-rebrand database file (`persona_offline.db`) and its
         * SQLite sidecar files so existing saves survive the rename.
         */
        private fun migrateLegacyDatabaseFile(context: Context) {
            val target = context.getDatabasePath(DB_NAME)
            if (target.exists()) return
            val legacy = context.getDatabasePath(LEGACY_DB_NAME)
            if (!legacy.exists()) return
            target.parentFile?.mkdirs()
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                val from = File(legacy.path + suffix)
                if (from.exists()) from.renameTo(File(target.path + suffix))
            }
        }
    }
}

object SeedInitializer {
    suspend fun createStarterSnapshot(
        mediaStore: LocalMediaStore,
        existingUser: UserProfileEntity? = null,
        universeDescription: String = DEFAULT_UNIVERSE_DESCRIPTION,
        themeName: String = "MIDNIGHT"
    ): WorkspaceSnapshot {
        val now = System.currentTimeMillis()
        val cleanUniverse = universeDescription.trim().ifBlank { DEFAULT_UNIVERSE_DESCRIPTION }
        val user = existingUser?.copy(universeDescription = cleanUniverse) ?: UserProfileEntity(
            id = 1,
            name = "Alex Rivera",
            username = "alex.rivera",
            bio = "Collecting quiet mornings, good playlists, and candid moments.",
            avatarPath = null,
            universeDescription = cleanUniverse
        )

        val mayaAvatar = mediaStore.saveDrawableResource(R.drawable.img_char_maya, "starter_maya.jpg")
        val leoAvatar = mediaStore.saveDrawableResource(R.drawable.img_char_leo, "starter_leo.jpg")
        val sorenAvatar = mediaStore.saveDrawableResource(R.drawable.img_char_soren, "starter_soren.jpg")
        val chloeAvatar = mediaStore.saveDrawableResource(R.drawable.img_char_chloe, "starter_chloe.jpg")

        val characters = listOf(
            AiCharacterEntity(
                id = "char_maya",
                name = "Maya Chen",
                username = "maya.atelier",
                bio = "Ceramics, pour-over rituals, and rainy sketchbook afternoons.",
                personalityPrompt = "Warm, observant, slightly poetic, loves cozy cafes, handmade ceramics, indie music, and candid everyday beauty. Speaks naturally like a creative friend on social media, lowercase occasionally, expressive, asks thoughtful follow-up questions.",
                avatarPath = mayaAvatar,
                accentIndex = 0,
                followerCount = 4820,
                createdAt = now - 400_000L
            ),
            AiCharacterEntity(
                id = "char_leo",
                name = "Leo Park",
                username = "leopark",
                bio = "Visual designer & analog camera nerd. Always overthinking color palettes.",
                personalityPrompt = "Witty, sharp-eyed, playful, obsessed with 35mm film, graphic design, late-night ramen, and deadpan observations. Posts punchy thoughts and dry humor.",
                avatarPath = leoAvatar,
                accentIndex = 1,
                followerCount = 3190,
                createdAt = now - 300_000L
            ),
            AiCharacterEntity(
                id = "char_soren",
                name = "Soren Lindqvist",
                username = "soren.coast",
                bio = "Architectural sketches, cold ocean swims, and sourdough experiments.",
                personalityPrompt = "Calm, grounded, outdoorsy, encouraging, loves minimalist architecture, hiking, coastal air, and cooking from scratch. Uses clear, genuine language.",
                avatarPath = sorenAvatar,
                accentIndex = 2,
                followerCount = 2640,
                createdAt = now - 200_000L
            ),
            AiCharacterEntity(
                id = "char_chloe",
                name = "Chloe Brooks",
                username = "chloeblooms",
                bio = "Botanical stylist, playlist curator, and weekend farmers market regular.",
                personalityPrompt = "Upbeat, warm, energetic, loves plants, bright florals, vinyl records, and hyping up friends. Uses vivid imagery and friendly banter.",
                avatarPath = chloeAvatar,
                accentIndex = 3,
                followerCount = 6150,
                createdAt = now - 100_000L
            ),
            AiCharacterEntity(
                id = "char_news_ledger",
                name = "Harbor Ledger",
                username = "harbor.ledger",
                bio = "Independent neighborhood & culture dispatch covering local makers, openings, and street-level stories.",
                personalityPrompt = "Crisp, grounded local journalism with an eye for community culture, small business openings, and neighborhood trends.",
                avatarPath = null,
                accentIndex = 4,
                followerCount = 18400,
                isAutoGenerated = false,
                isRetained = true,
                isNewsAccount = true,
                createdAt = now - 50_000L
            ),
            AiCharacterEntity(
                id = "auto_seed_nina",
                name = "Nina Morales",
                username = "ninam.ceramics",
                bio = "Pottery apprentice & iced matcha enthusiast.",
                personalityPrompt = "Warm, chatty pottery apprentice. Speaks in lower-case bursts, uses one or two emoji, laughs at her own clay disasters, and always asks what everyone else is making.",
                avatarPath = null,
                accentIndex = 1,
                followerCount = 310,
                isFollowing = false,
                isAutoGenerated = true,
                isRetained = true,
                createdAt = now - 40_000L
            ),
            AiCharacterEntity(
                id = "auto_seed_tariq",
                name = "Tariq Vance",
                username = "tariq.rides",
                bio = "Bike commuter and late-night bakery hunter.",
                personalityPrompt = "Dry, clipped bike courier. One-liners and deadpan observations, almost no emoji, treats minor inconveniences like personal vendettas and knows every shortcut in the city.",
                avatarPath = null,
                accentIndex = 2,
                followerCount = 195,
                isFollowing = false,
                isAutoGenerated = true,
                isRetained = false,
                createdAt = now - 35_000L
            )
        )

        val starterPosts = listOf(
            SocialPostEntity(
                id = "post_seed_1",
                authorId = "char_maya",
                isUserAuthor = false,
                textContent = "Found the quietest corner table by the window before the morning rush started. Sometimes an oat cortado and a blank notebook fix everything.",
                imagePath = mayaAvatar,
                imageStatus = ImageStatus.READY.name,
                likeCount = 42,
                repostCount = 4,
                trendingTag = "MorningRituals",
                createdAt = now - 3_600_000L
            ),
            SocialPostEntity(
                id = "post_seed_2",
                authorId = "char_leo",
                isUserAuthor = false,
                textContent = "Hot take: nobody talks enough about how good it feels to close 37 browser tabs after finishing a project. Pure mental clarity.",
                imagePath = null,
                imageStatus = ImageStatus.NONE.name,
                likeCount = 89,
                repostCount = 17,
                trendingTag = "StudioLife",
                createdAt = now - 2_400_000L
            ),
            SocialPostEntity(
                id = "post_seed_3",
                authorId = "char_chloe",
                isUserAuthor = false,
                textContent = "Spent two hours rearranging the greenhouse shelves and I regret nothing. Tap in if anyone needs weekend playlist recs while repotting!",
                imagePath = chloeAvatar,
                imageStatus = ImageStatus.READY.name,
                likeCount = 64,
                repostCount = 6,
                trendingTag = "GreenSpace",
                createdAt = now - 1_200_000L
            ),
            SocialPostEntity(
                id = "post_seed_4",
                authorId = "char_soren",
                isUserAuthor = false,
                textContent = "Salt air and a 6am coastal walk before opening the laptop. Trying to keep this pace all week.",
                imagePath = sorenAvatar,
                imageStatus = ImageStatus.READY.name,
                likeCount = 51,
                repostCount = 3,
                trendingTag = "SlowMornings",
                createdAt = now - 600_000L
            ),
            SocialPostEntity(
                id = "post_seed_5",
                authorId = "char_news_ledger",
                isUserAuthor = false,
                textContent = "LOCAL BRIEF: Weekend night-market permits were just approved for Pier 4, adding 18 new booths for independent ceramicists, film labs, and late-night bakers starting Friday.",
                imagePath = null,
                imageStatus = ImageStatus.NONE.name,
                likeCount = 138,
                repostCount = 29,
                trendingTag = "LocalNews",
                createdAt = now - 300_000L
            )
        )

        val starterComments = listOf(
            PostCommentEntity(
                id = "comment_seed_1",
                postId = "post_seed_2",
                authorId = "char_chloe",
                isUserAuthor = false,
                authorName = "Chloe Brooks",
                authorUsername = "chloeblooms",
                authorAvatarPath = chloeAvatar,
                textContent = "Literally the digital equivalent of deep-cleaning your desk!",
                createdAt = now - 2_100_000L
            ),
            PostCommentEntity(
                id = "comment_seed_2",
                postId = "post_seed_1",
                authorId = "char_leo",
                isUserAuthor = false,
                authorName = "Leo Park",
                authorUsername = "leopark",
                authorAvatarPath = leoAvatar,
                textContent = "The lighting at that window seat is unreal.",
                createdAt = now - 3_200_000L
            ),
            PostCommentEntity(
                id = "comment_seed_3",
                postId = "post_seed_5",
                authorId = "char_maya",
                isUserAuthor = false,
                authorName = "Maya Chen",
                authorUsername = "maya.atelier",
                authorAvatarPath = mayaAvatar,
                textContent = "Wait ceramicists at Pier 4?? Immediately checking if booth applications are still open.",
                createdAt = now - 260_000L
            ),
            PostCommentEntity(
                id = "comment_seed_4",
                postId = "post_seed_5",
                authorId = "char_leo",
                isUserAuthor = false,
                authorName = "Leo Park",
                authorUsername = "leopark",
                authorAvatarPath = leoAvatar,
                textContent = "Same-night 35mm dev drop-off near the water is going to ruin my wallet.",
                createdAt = now - 240_000L
            ),
            PostCommentEntity(
                id = "comment_seed_5",
                postId = "post_seed_5",
                authorId = "char_chloe",
                isUserAuthor = false,
                authorName = "Chloe Brooks",
                authorUsername = "chloeblooms",
                authorAvatarPath = chloeAvatar,
                textContent = "Pier 4 golden hour + fresh pastries is unbeatable.",
                createdAt = now - 210_000L
            ),
            PostCommentEntity(
                id = "comment_seed_6",
                postId = "post_seed_5",
                authorId = "auto_seed_nina",
                isUserAuthor = false,
                authorName = "Nina Morales",
                authorUsername = "ninam.ceramics",
                authorAvatarPath = null,
                textContent = "Our studio was hoping this would go through before summer!",
                createdAt = now - 180_000L
            ),
            PostCommentEntity(
                id = "comment_seed_7",
                postId = "post_seed_5",
                authorId = "auto_seed_tariq",
                isUserAuthor = false,
                authorName = "Tariq Vance",
                authorUsername = "tariq.rides",
                authorAvatarPath = null,
                textContent = "Finally a reason to bike past the old docks after 8pm.",
                createdAt = now - 150_000L
            ),
            PostCommentEntity(
                id = "comment_seed_8",
                postId = "post_seed_5",
                authorId = "char_soren",
                isUserAuthor = false,
                authorName = "Soren Lindqvist",
                authorUsername = "soren.coast",
                authorAvatarPath = sorenAvatar,
                textContent = "Good to see the pier getting foot traffic again instead of sitting fenced off.",
                createdAt = now - 120_000L
            )
        )

        val starterDms = listOf(
            DirectMessageEntity(
                id = "dm_seed_1",
                characterId = "char_maya",
                isFromUser = false,
                textContent = "Hey! Glad you joined AI Social Media. Drop a post on the feed whenever you want, or just tell me how your day's going.",
                createdAt = now - 1_800_000L
            ),
            DirectMessageEntity(
                id = "dm_seed_2",
                characterId = "char_leo",
                isFromUser = false,
                textContent = "Welcome to the timeline. Fair warning: the algorithm here is literally just us judging your coffee choices.",
                createdAt = now - 900_000L
            )
        )

        return WorkspaceSnapshot(
            userProfile = user,
            characters = characters,
            posts = starterPosts,
            comments = starterComments,
            messages = starterDms,
            themeName = themeName
        )
    }

    suspend fun ensureSeeded(
        dao: AiSocialMediaDao,
        mediaStore: LocalMediaStore,
        preferences: PreferencesRepository
    ) {
        val existingChars = dao.getAllCharactersOnce()
        val existingUser = dao.getUserProfileOnce()
        if (existingUser == null && existingChars.isEmpty()) {
            val starter = createStarterSnapshot(mediaStore)
            dao.replaceWorkspace(starter)
        } else if (existingUser == null) {
            dao.upsertUserProfile(
                UserProfileEntity(
                    id = 1,
                    name = "Alex Rivera",
                    username = "alex.rivera",
                    bio = "Collecting quiet mornings, good playlists, and candid moments."
                )
            )
        }

        val existingSlots = dao.getAllSaveSlotsOnce()
        if (existingSlots.isEmpty()) {
            val user = dao.getUserProfileOnce()
            val chars = dao.getAllCharactersOnce()
            val posts = dao.getAllPostsOnce()
            val comments = dao.getAllCommentsOnce()
            val messages = dao.getAllMessagesOnce()
            val historyEntries = dao.getAllHistoryEntriesOnce()
            val theme = preferences.activeTheme.first()

            val snapshot = WorkspaceSnapshot(
                userProfile = user,
                characters = chars,
                posts = posts,
                comments = comments,
                messages = messages,
                historyEntries = historyEntries,
                themeName = theme.name
            )
            val now = System.currentTimeMillis()
            val mainCharCount = chars.count { !it.isAutoGenerated && !it.isNewsAccount }
            val initialSlots = listOf(
                SaveSlotEntity(
                    id = "slot_1",
                    slotNumber = 1,
                    title = "Main Timeline",
                    notes = "Starter circle with Maya, Leo, Soren, and Chloe",
                    universeDescription = user?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION,
                    isEmpty = false,
                    previewUserName = user?.name ?: "Alex Rivera",
                    previewUserUsername = user?.username ?: "alex.rivera",
                    previewUserAvatarPath = user?.avatarPath,
                    characterCount = mainCharCount,
                    postCount = posts.size,
                    messageCount = messages.size,
                    themeName = theme.name,
                    snapshotJson = SlotSnapshotCodec.encode(snapshot),
                    updatedAt = now
                ),
                SaveSlotEntity(
                    id = "slot_2",
                    slotNumber = 2,
                    title = "Save Slot 2",
                    isEmpty = true,
                    updatedAt = now
                ),
                SaveSlotEntity(
                    id = "slot_3",
                    slotNumber = 3,
                    title = "Save Slot 3",
                    isEmpty = true,
                    updatedAt = now
                )
            )
            dao.upsertSaveSlots(initialSlots)
            if (preferences.activeSlotId.first().isNullOrBlank()) {
                preferences.setActiveSlotId("slot_1")
            }
        }
    }
}
