package com.example.data.local

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SlotSnapshotCodecTest {

    private fun legacySnapshotJson(personality: String, lore: String): String =
        JSONObject()
            .put("themeName", "MIDNIGHT")
            .put("userProfile", JSONObject.NULL)
            .put(
                "characters",
                org.json.JSONArray()
                    .put(
                        JSONObject()
                            .put("id", "char_legacy")
                            .put("name", "Legacy Lou")
                            .put("username", "legacy.lou")
                            .put("bio", "bio")
                            .put("personalityPrompt", personality)
                            .put("loreDescription", lore)
                    )
            )
            .put("posts", org.json.JSONArray())
            .put("comments", org.json.JSONArray())
            .put("messages", org.json.JSONArray())
            .put("historyEntries", org.json.JSONArray())
            .toString()

    @Test
    fun legacyPersonalityKeyMergesIntoDescriptionOnDecode() {
        val both = SlotSnapshotCodec.decode(
            legacySnapshotJson("Warm and witty.", "Started by the pier.")
        )
        assertEquals(
            "Warm and witty. Started by the pier.",
            both.characters.single().loreDescription
        )

        val personalityOnly = SlotSnapshotCodec.decode(legacySnapshotJson("Warm and witty.", ""))
        assertEquals("Warm and witty.", personalityOnly.characters.single().loreDescription)

        val loreOnly = SlotSnapshotCodec.decode(legacySnapshotJson("", "Started by the pier."))
        assertEquals("Started by the pier.", loreOnly.characters.single().loreDescription)
    }

    @Test
    fun encodeNoLongerWritesPersonalityKey() {
        val snapshot = WorkspaceSnapshot(
            userProfile = null,
            characters = listOf(
                AiCharacterEntity(
                    id = "char_new",
                    name = "New Nadia",
                    username = "new.nadia",
                    bio = "bio",
                    loreDescription = "Warm and witty. Started by the pier."
                )
            ),
            posts = emptyList(),
            comments = emptyList(),
            messages = emptyList(),
            themeName = "MIDNIGHT"
        )

        val encoded = SlotSnapshotCodec.encode(snapshot)
        val characterJson = JSONObject(encoded)
            .getJSONArray("characters")
            .getJSONObject(0)

        assertFalse(characterJson.has("personalityPrompt"))
        assertEquals(
            "Warm and witty. Started by the pier.",
            SlotSnapshotCodec.decode(encoded).characters.single().loreDescription
        )
    }

    @Test
    fun dayIndexSurvivesEncodeDecodeRoundTrip() {
        val snapshot = WorkspaceSnapshot(
            userProfile = null,
            characters = emptyList(),
            posts = listOf(
                SocialPostEntity(
                    id = "post_d4", authorId = "char_maya", isUserAuthor = false,
                    textContent = "day four", createdAt = 4000L, dayIndex = 4
                )
            ),
            comments = listOf(
                PostCommentEntity(
                    id = "cmt_d4", postId = "post_d4", authorId = "char_leo",
                    isUserAuthor = false, authorName = "Leo Park",
                    authorUsername = "leopark", textContent = "nice",
                    createdAt = 4100L, dayIndex = 4
                )
            ),
            messages = listOf(
                DirectMessageEntity(
                    id = "dm_d3", characterId = "char_maya", isFromUser = false,
                    textContent = "hi", createdAt = 3000L, dayIndex = 3
                )
            ),
            historyEntries = listOf(
                HistoryEntryEntity(
                    id = "hist_d2", entryType = HistoryEntryType.EVENT.name,
                    title = "Event", description = "d", resultDescription = "r",
                    impactSummary = "i", createdAt = 2000L, dayIndex = 2
                )
            ),
            themeName = "MIDNIGHT"
        )

        val decoded = SlotSnapshotCodec.decode(SlotSnapshotCodec.encode(snapshot))
        assertEquals(4, decoded.posts.single().dayIndex)
        assertEquals(4, decoded.comments.single().dayIndex)
        assertEquals(3, decoded.messages.single().dayIndex)
        assertEquals(2, decoded.historyEntries.single().dayIndex)
    }

    @Test
    fun legacySnapshotWithoutDayIndexDecodesAsDayOne() {
        val json = JSONObject()
            .put("themeName", "MIDNIGHT")
            .put("userProfile", JSONObject.NULL)
            .put("characters", org.json.JSONArray())
            .put(
                "posts",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("id", "post_legacy")
                        .put("authorId", "char_maya")
                        .put("textContent", "old")
                        .put("createdAt", 1000L)
                )
            )
            .put("comments", org.json.JSONArray())
            .put("messages", org.json.JSONArray())
            .put("historyEntries", org.json.JSONArray())
            .toString()

        val decoded = SlotSnapshotCodec.decode(json)
        assertEquals(1, decoded.posts.single().dayIndex)
    }
}
