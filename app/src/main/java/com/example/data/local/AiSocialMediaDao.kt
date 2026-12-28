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
    suspend fun updatePostRow(post: SocialPostEntity)

    @Transaction
    suspend fun updatePost(post: SocialPostEntity) {
        val current = getPostOnce(post.id) ?: return
        updatePostRow(post.copy(checkpoint = current.checkpoint))
    }

    /**
     * Atomic like toggle: flip [SocialPostEntity.isLikedByUser] and adjust
     * [SocialPostEntity.likeCount] in one statement, so a double-tap (two
     * coroutines) can never read the same pre-toggle row twice and lose a tap.
     */
    @Query(
        "UPDATE social_posts SET " +
            "isLikedByUser = CASE WHEN isLikedByUser = 0 THEN 1 ELSE 0 END, " +
            "likeCount = CASE WHEN isLikedByUser = 0 THEN likeCount + 1 " +
            "ELSE MAX(likeCount - 1, 0) END " +
            "WHERE id = :postId"
    )
    suspend fun toggleLikePost(postId: String)

    /** Atomic repost toggle, same rationale as [toggleLikePost]. */
    @Query(
        "UPDATE social_posts SET " +
            "isRepostedByUser = CASE WHEN isRepostedByUser = 0 THEN 1 ELSE 0 END, " +
            "repostCount = CASE WHEN isRepostedByUser = 0 THEN repostCount + 1 " +
            "ELSE MAX(repostCount - 1, 0) END " +
            "WHERE id = :postId"
    )
    suspend fun toggleRepostPost(postId: String)

    /** Atomic like-count increment (AI reaction likes on a user post). */
    @Query("UPDATE social_posts SET likeCount = likeCount + :delta WHERE id = :postId")
    suspend fun addLikeCount(postId: String, delta: Int)

    /**
     * Marks every post left in GENERATING (process killed or generation
     * cancelled before it could record FAILED) as FAILED, so the UI offers
     * its retry instead of an endless shimmer. Called on startup paths and
     * after every workspace replace.
     */
    @Query(
        "UPDATE social_posts SET imageStatus = 'FAILED', " +
            "imageError = 'Image generation was interrupted. Tap retry to try again.' " +
            "WHERE imageStatus = 'GENERATING'"
    )
    suspend fun failStuckGeneratingPosts()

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

    @Query("""
        UPDATE post_comments SET textContent = :replacement
        WHERE id = :commentId AND postId = :postId AND isUserAuthor = 0
          AND authorId = :authorId AND textContent = :originalText
          AND EXISTS (SELECT 1 FROM social_posts WHERE id = :postId
                      AND authorId = :postAuthorId AND textContent = :postText)
    """)
    suspend fun replaceAiComment(
        postId: String, postAuthorId: String, postText: String,
        commentId: String, authorId: String, originalText: String, replacement: String
    ): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComment(comment: PostCommentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComments(comments: List<PostCommentEntity>)

    @Query("DELETE FROM post_comments WHERE postId = :postId")
    suspend fun deleteCommentsForPost(postId: String)

    @Query(
        "DELETE FROM post_comments WHERE postId IN " +
            "(SELECT id FROM social_posts WHERE authorId = :authorId)"
    )
    suspend fun deleteCommentsOnPostsByAuthor(authorId: String)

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

    /** Build the replacement inside the transaction so new commenter accounts roll back too. */
    @Transaction
    suspend fun replaceAiPost(
        original: SocialPostEntity,
        confirmedReplies: Boolean,
        build: suspend () -> Pair<SocialPostEntity, List<PostCommentEntity>>
    ) {
        val current = getPostOnce(original.id)
        check(current != null && !current.isUserAuthor && current.authorId == original.authorId &&
            current.textContent == original.textContent) { "The original post changed." }
        check(confirmedReplies || getCommentsForPostOnce(original.id).none { it.isUserAuthor }) {
            "A reply was added. Try regenerating again to confirm."
        }
        val (post, comments) = build()
        deleteCommentsForPost(original.id)
        updatePostRow(post.copy(checkpoint = current.checkpoint))
        upsertComments(comments.map { it.copy(checkpoint = current.checkpoint) })
    }

    /** Deletes a post with everything that only exists because of it. */
    @Transaction
    suspend fun deletePostCascade(postId: String) {
        deleteCommentsForPost(postId)
        deleteHistoryEntryByPostId(postId)
        deletePostById(postId)
    }

    /** Deletes a character with its authored posts, those posts' comments
     *  and its DM thread, atomically. */
    @Transaction
    suspend fun deleteCharacterCascade(characterId: String) {
        deleteCommentsOnPostsByAuthor(characterId)
        deletePostsByCharacter(characterId)
        deleteMessagesForCharacter(characterId)
        deleteCharacterById(characterId)
    }

    /** Applies the legacy day-index backfill to all four tables atomically,
     *  so a process death can never leave posts re-dated but history/
     *  comments/messages still on Day 1 (which the maxDay guard would then
     *  make permanent). */
    @Transaction
    suspend fun applyLegacyDayBackfill(
        posts: List<SocialPostEntity>,
        history: List<HistoryEntryEntity>,
        comments: List<PostCommentEntity>,
        messages: List<DirectMessageEntity>
    ) {
        if (posts.isNotEmpty()) upsertPosts(posts)
        if (history.isNotEmpty()) upsertHistoryEntries(history)
        if (comments.isNotEmpty()) upsertComments(comments)
        if (messages.isNotEmpty()) upsertMessages(messages)
    }

    /** Restores a workspace and the slot table in one transaction. */
    @Transaction
    suspend fun replaceWorkspaceAndSlots(snapshot: WorkspaceSnapshot, slots: List<SaveSlotEntity>) {
        replaceWorkspace(snapshot)
        replaceAllSaveSlots(slots)
    }

    /** Resolves an event: reverts old deltas, applies new impacts and writes
     *  the history entry atomically, so a crash can never leave reverted
     *  scores without the entry that records them. */
    @Transaction
    suspend fun applyEventResolution(
        revertedCharacters: List<AiCharacterEntity>,
        impactedCharacters: List<AiCharacterEntity>,
        entry: HistoryEntryEntity
    ): HistoryEntryEntity {
        val existing = getHistoryEntryOnce(entry.id)
        val before = if (existing == null) getAllCharactersOnce().associateBy { it.id } else emptyMap()
        if (revertedCharacters.isNotEmpty()) upsertCharacters(revertedCharacters)
        if (impactedCharacters.isNotEmpty()) upsertCharacters(impactedCharacters)
        val saved = if (existing != null) {
            entry.copy(checkpoint = existing.checkpoint, relationshipsJson = entry.relationshipsJson ?: existing.relationshipsJson)
        } else {
            val checkpoint = nextCheckpoint()
            checkpointPosts(checkpoint)
            checkpointComments(checkpoint)
            checkpointMessages(checkpoint)
            checkpointHistory(checkpoint)
            entry.copy(checkpoint = checkpoint, relationshipsJson = relationshipCheckpoint(getAllCharactersOnce(), before))
        }
        upsertHistoryEntry(saved)
        return saved
    }

    @Query("SELECT COALESCE(MAX(checkpoint), 0) + 1 FROM history_entries")
    suspend fun nextCheckpoint(): Long

    @Query("UPDATE social_posts SET checkpoint = :value WHERE checkpoint IS NULL")
    suspend fun checkpointPosts(value: Long)

    @Query("UPDATE post_comments SET checkpoint = :value WHERE checkpoint IS NULL")
    suspend fun checkpointComments(value: Long)

    @Query("UPDATE direct_messages SET checkpoint = :value WHERE checkpoint IS NULL")
    suspend fun checkpointMessages(value: Long)

    @Query("UPDATE history_entries SET checkpoint = :value WHERE checkpoint IS NULL")
    suspend fun checkpointHistory(value: Long)

    @Transaction
    suspend fun rewind(entryId: String, activeSlotId: String?, theme: String): List<String> {
        val before = captureBackupRows(theme)
        val after = before.workspace.rewoundTo(entryId)
        val slot = activeSlotId?.let { id ->
            checkNotNull(before.saveSlots.find { it.id == id }) { "Active save slot missing." }
        }
        replaceWorkspace(after)
        if (slot != null) {
            upsertSaveSlot(slot.copy(
                isEmpty = false,
                previewUserName = after.userProfile?.name ?: "User",
                previewUserUsername = after.userProfile?.username ?: "user",
                previewUserAvatarPath = after.userProfile?.avatarPath,
                universeDescription = after.userProfile?.universeDescription ?: DEFAULT_UNIVERSE_DESCRIPTION,
                characterCount = after.characters.count { !it.isAutoGenerated && !it.isNewsAccount },
                postCount = after.posts.size,
                messageCount = after.messages.size,
                themeName = theme,
                snapshotJson = SlotSnapshotCodec.encode(after),
                updatedAt = System.currentTimeMillis()
            ))
        }
        return (before.workspace.posts.mapNotNull { it.imagePath }.toSet() -
            after.posts.mapNotNull { it.imagePath }.toSet()).toList()
    }

    /** One consistent read of the live workspace + slots for a backup. */
    @Transaction
    suspend fun captureBackupRows(themeName: String): BackupRows = BackupRows(
        workspace = WorkspaceSnapshot(
            userProfile = getUserProfileOnce(),
            characters = getAllCharactersOnce(),
            posts = getAllPostsOnce(),
            comments = getAllCommentsOnce(),
            messages = getAllMessagesOnce(),
            historyEntries = getAllHistoryEntriesOnce(),
            themeName = themeName
        ),
        saveSlots = getAllSaveSlotsOnce()
    )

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
