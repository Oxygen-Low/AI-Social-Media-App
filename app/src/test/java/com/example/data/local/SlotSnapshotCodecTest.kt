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
}
