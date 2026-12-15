package com.example.data.local

import org.json.JSONArray
import org.json.JSONObject

data class EventOptionSpec(
    val title: String,
    val description: String,
    val toneHint: String = ""
)

data class AccountThought(
    val characterId: String? = null,
    val accountName: String,
    val accountHandle: String,
    val sentiment: String,
    val thought: String,
    val scoreDelta: Int = 0,
    val newRelationshipTitle: String = ""
)

enum class RelationshipTitleType(val label: String) {
    BEST_FRIEND("Best Friend"),
    FRIEND("Friend"),
    ALLY("Ally"),
    CRUSH("Crush"),
    RIVAL("Rival"),
    FRENEMY("Frenemy"),
    ENEMY("Enemy"),
    NEMESIS("Nemesis")
}

data class RandomEventDraft(
    val title: String,
    val description: String,
    val options: List<EventOptionSpec>,
    val involvedNote: String = ""
)

data class HistoryEntryDisplay(
    val entity: HistoryEntryEntity,
    val options: List<EventOptionSpec>,
    val accountThoughts: List<AccountThought>
)

object HistoryJsonCodec {
    fun encodeOptions(options: List<EventOptionSpec>): String {
        val arr = JSONArray()
        options.forEach { opt ->
            arr.put(
                JSONObject().apply {
                    put("title", opt.title)
                    put("description", opt.description)
                    put("toneHint", opt.toneHint)
                }
            )
        }
        return arr.toString()
    }

    fun decodeOptions(json: String): List<EventOptionSpec> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val title = obj.optString("title", "").trim()
                    if (title.isNotBlank()) {
                        add(
                            EventOptionSpec(
                                title = title,
                                description = obj.optString("description", "").trim(),
                                toneHint = obj.optString("toneHint", "").trim()
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeThoughts(thoughts: List<AccountThought>): String {
        val arr = JSONArray()
        thoughts.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("characterId", t.characterId ?: JSONObject.NULL)
                    put("accountName", t.accountName)
                    put("accountHandle", t.accountHandle)
                    put("sentiment", t.sentiment)
                    put("thought", t.thought)
                    put("scoreDelta", t.scoreDelta)
                    put("newRelationshipTitle", t.newRelationshipTitle)
                }
            )
        }
        return arr.toString()
    }

    fun decodeThoughts(json: String): List<AccountThought> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val thought = obj.optString("thought", "").trim()
                    if (thought.isNotBlank()) {
                        val rawCharId = obj.optString("characterId", "").trim()
                            .takeIf { it.isNotBlank() && it != "null" }
                        add(
                            AccountThought(
                                characterId = rawCharId,
                                accountName = obj.optString("accountName", "Member").trim(),
                                accountHandle = obj.optString("accountHandle", "member").trim().removePrefix("@"),
                                sentiment = obj.optString("sentiment", "Neutral").trim(),
                                thought = thought,
                                scoreDelta = obj.optInt("scoreDelta", 0),
                                newRelationshipTitle = obj.optString("newRelationshipTitle", "").trim()
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}

fun d20TierLabel(roll: Int): String = when {
    roll <= 1 -> "Critical Failure"
    roll <= 7 -> "Setback"
    roll <= 13 -> "Mixed Twist"
    roll <= 19 -> "Strong Success"
    else -> "Critical Triumph"
}
