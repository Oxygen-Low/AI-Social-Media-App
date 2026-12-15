package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AiSocialMediaDao {
    // User profile
    @Query("SELECT * FROM user_profile WHERE id = 1 LIMIT 1")
    fun observeUserProfile(): Flow<UserProfileEntity?>

    @Query("SELECT * FROM user_profile WHERE id = 1 LIMIT 1")
    suspend fun getUserProfileOnce(): UserProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserProfile(profile: UserProfileEntity)

    @Query("DELETE FROM user_profile")
    suspend fun clearAllUserProfiles()

    // AI Characters
    @Query("SELECT * FROM ai_characters ORDER BY createdAt ASC")
    fun observeAllCharacters(): Flow<List<AiCharacterEntity>>

    @Query("SELECT * FROM ai_characters ORDER BY createdAt ASC")
    suspend fun getAllCharactersOnce(): List<AiCharacterEntity>

    @Query("SELECT * FROM ai_characters WHERE id = :id LIMIT 1")
    fun observeCharacter(id: String): Flow<AiCharacterEntity?>

    @Query("SELECT * FROM ai_characters WHERE id = :id LIMIT 1")
    suspend fun getCharacterOnce(id: String): AiCharacterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCharacter(character: AiCharacterEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCharacters(characters: List<AiCharacterEntity>)

    @Query("DELETE FROM ai_characters WHERE id = :id")
    suspend fun deleteCharacterById(id: String)

    @Query("DELETE FROM ai_characters")
    suspend fun clearAllCharacters()

    // Posts
    @Query("SELECT * FROM social_posts ORDER BY createdAt DESC")
    fun observeAllPosts(): Flow<List<SocialPostEntity>>

    @Query("SELECT * FROM social_posts ORDER BY createdAt DESC")
    suspend fun getAllPostsOnce(): List<SocialPostEntity>

    @Query("SELECT * FROM social_posts ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentPostsOnce(limit: Int): List<SocialPostEntity>

    @Query("SELECT * FROM social_posts WHERE id = :postId LIMIT 1")
    fun observePost(postId: String): Flow<SocialPostEntity?>

    @Query("SELECT * FROM social_posts WHERE id = :postId LIMIT 1")
    suspend fun getPostOnce(postId: String): SocialPostEntity?

    /** Feed window: only posts from [fromDay] onward load until the user
     *  scrolls far enough to expand the window to earlier days. */
    @Query("SELECT * FROM social_posts WHERE dayIndex >= :fromDay ORDER BY createdAt DESC")
    fun observePostsFromDay(fromDay: Int): Flow<List<SocialPostEntity>>

    @Query("SELECT * FROM social_posts WHERE authorId = :authorId AND isUserAuthor = 0 ORDER BY createdAt DESC")
    fun observePostsByAuthor(authorId: String): Flow<List<SocialPostEntity>>

    @Query("SELECT * FROM social_posts WHERE isUserAuthor = 1 ORDER BY createdAt DESC")
    fun observeUserPosts(): Flow<List<SocialPostEntity>>

    @Query("SELECT id FROM social_posts")
    fun observeAllPostIds(): Flow<List<String>>

    @Query(
        "SELECT COALESCE(MAX(dayIndex), 1) FROM (" +
            "SELECT dayIndex FROM social_posts UNION ALL SELECT dayIndex FROM history_entries)"
    )
    fun observeCurrentDay(): Flow<Int>

    @Query(
        "SELECT COALESCE(MAX(dayIndex), 1) FROM (" +
            "SELECT dayIndex FROM social_posts UNION ALL SELECT dayIndex FROM history_entries)"
    )
    suspend fun getCurrentDayOnce(): Int

    @Query(
        "SELECT COALESCE(MIN(dayIndex), 1) FROM (" +
            "SELECT dayIndex FROM social_posts UNION ALL SELECT dayIndex FROM history_entries)"
    )
    fun observeFirstDay(): Flow<Int>

    @Query("SELECT COUNT(*) FROM social_posts WHERE dayIndex = :day")
    suspend fun countPostsForDay(day: Int): Int

    @Query("SELECT COUNT(*) FROM history_entries WHERE dayIndex = :day")
    suspend fun countHistoryForDay(day: Int): Int

    @Query("SELECT COUNT(*) FROM post_comments WHERE dayIndex = :day")
    suspend fun countCommentsForDay(day: Int): Int

    @Query("SELECT COUNT(*) FROM direct_messages WHERE dayIndex = :day")
    suspend fun countMessagesForDay(day: Int): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPost(post: SocialPostEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPosts(posts: List<SocialPostEntity>)

    @Update
    suspend fun updatePost(post: SocialPostEntity)

    @Query("DELETE FROM social_posts WHERE id = :postId")
    suspend fun deletePostById(postId: String)

    @Query("DELETE FROM social_posts WHERE authorId = :authorId AND isUserAuthor = 0")
    suspend fun deletePostsByCharacter(authorId: String)

    @Query("DELETE FROM social_posts")
    suspend fun clearAllPosts()

    // Comments
    @Query("SELECT * FROM post_comments ORDER BY createdAt ASC")
    fun observeAllComments(): Flow<List<PostCommentEntity>>

    @Query("SELECT * FROM post_comments ORDER BY createdAt ASC")
    suspend fun getAllCommentsOnce(): List<PostCommentEntity>

    @Query("SELECT * FROM post_comments WHERE postId = :postId ORDER BY createdAt ASC")
    fun observeCommentsForPost(postId: String): Flow<List<PostCommentEntity>>

    /** Comments for just the currently loaded feed window's posts. */
    @Query("SELECT * FROM post_comments WHERE postId IN (:postIds) ORDER BY createdAt ASC")
    fun observeCommentsForPosts(postIds: List<String>): Flow<List<PostCommentEntity>>

    @Query("SELECT * FROM post_comments WHERE postId = :postId ORDER BY createdAt ASC")
    suspend fun getCommentsForPostOnce(postId: String): List<PostCommentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComment(comment: PostCommentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComments(comments: List<PostCommentEntity>)

    @Query("DELETE FROM post_comments WHERE postId = :postId")
    suspend fun deleteCommentsForPost(postId: String)

    @Query("DELETE FROM post_comments")
    suspend fun clearAllComments()

    // Direct Messages
    @Query("SELECT * FROM direct_messages ORDER BY createdAt ASC")
    fun observeAllMessages(): Flow<List<DirectMessageEntity>>

    @Query("SELECT * FROM direct_messages ORDER BY createdAt ASC")
    suspend fun getAllMessagesOnce(): List<DirectMessageEntity>

    @Query("SELECT * FROM direct_messages WHERE characterId = :characterId ORDER BY createdAt ASC")
    fun observeMessagesForCharacter(characterId: String): Flow<List<DirectMessageEntity>>

    @Query("SELECT * FROM direct_messages WHERE characterId = :characterId ORDER BY createdAt ASC")
    suspend fun getMessagesForCharacterOnce(characterId: String): List<DirectMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: DirectMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessages(messages: List<DirectMessageEntity>)

    @Query("DELETE FROM direct_messages WHERE characterId = :characterId")
    suspend fun deleteMessagesForCharacter(characterId: String)

    @Query("DELETE FROM direct_messages")
    suspend fun clearAllMessages()

    // Save Slots
    @Query("SELECT * FROM save_slots ORDER BY slotNumber ASC")
    fun observeAllSaveSlots(): Flow<List<SaveSlotEntity>>

    @Query("SELECT * FROM save_slots ORDER BY slotNumber ASC")
    suspend fun getAllSaveSlotsOnce(): List<SaveSlotEntity>

    @Query("SELECT * FROM save_slots WHERE id = :id LIMIT 1")
    suspend fun getSaveSlotOnce(id: String): SaveSlotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSaveSlot(slot: SaveSlotEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSaveSlots(slots: List<SaveSlotEntity>)

    @Query("DELETE FROM save_slots WHERE id = :id")
    suspend fun deleteSaveSlotById(id: String)

    @Query("DELETE FROM save_slots")
    suspend fun clearAllSaveSlots()

    /** Swaps the whole slot table atomically (used by backup restore). */
    @Transaction
    suspend fun replaceAllSaveSlots(slots: List<SaveSlotEntity>) {
        clearAllSaveSlots()
        if (slots.isNotEmpty()) upsertSaveSlots(slots)
    }

    // History Entries (Events & User Post Impacts)
    @Query("SELECT * FROM history_entries ORDER BY createdAt DESC")
    fun observeAllHistoryEntries(): Flow<List<HistoryEntryEntity>>

    @Query("SELECT * FROM history_entries ORDER BY createdAt DESC")
    suspend fun getAllHistoryEntriesOnce(): List<HistoryEntryEntity>

    @Query("SELECT * FROM history_entries WHERE entryType = 'EVENT' ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentEventHistoryOnce(limit: Int): List<HistoryEntryEntity>

    @Query("SELECT * FROM history_entries WHERE id = :id LIMIT 1")
    suspend fun getHistoryEntryOnce(id: String): HistoryEntryEntity?

    @Query("SELECT * FROM history_entries WHERE linkedPostId = :postId LIMIT 1")
    suspend fun getHistoryEntryByPostId(postId: String): HistoryEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistoryEntry(entry: HistoryEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHistoryEntries(entries: List<HistoryEntryEntity>)

    @Query("DELETE FROM history_entries WHERE linkedPostId = :postId")
    suspend fun deleteHistoryEntryByPostId(postId: String)

    @Query("DELETE FROM history_entries")
    suspend fun clearAllHistoryEntries()

    @Transaction
    suspend fun replaceWorkspace(snapshot: WorkspaceSnapshot) {
        clearAllComments()
        clearAllMessages()
        clearAllPosts()
        clearAllCharacters()
        clearAllUserProfiles()
        clearAllHistoryEntries()

        snapshot.userProfile?.let { upsertUserProfile(it) }
        if (snapshot.characters.isNotEmpty()) upsertCharacters(snapshot.characters)
        if (snapshot.posts.isNotEmpty()) upsertPosts(snapshot.posts)
        if (snapshot.comments.isNotEmpty()) upsertComments(snapshot.comments)
        if (snapshot.messages.isNotEmpty()) upsertMessages(snapshot.messages)
        if (snapshot.historyEntries.isNotEmpty()) upsertHistoryEntries(snapshot.historyEntries)
    }
}
