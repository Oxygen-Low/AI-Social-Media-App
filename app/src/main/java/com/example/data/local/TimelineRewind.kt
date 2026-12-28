package com.example.data.local

import org.json.JSONObject

// Only relationship fields belong to the checkpoint. Profiles and the cast
// remain editable independently of the timeline.
internal fun relationshipCheckpoint(
    characters: List<AiCharacterEntity>,
    before: Map<String, AiCharacterEntity>
): String = JSONObject().apply {
    characters.forEach { c ->
        val original = before[c.id] ?: c
        val row = JSONObject().put("score", c.relationshipScore).put("title", c.relationshipTitle)
        if (original.relationshipScore != c.relationshipScore) row.put("beforeScore", original.relationshipScore)
        if (original.relationshipTitle != c.relationshipTitle) row.put("beforeTitle", original.relationshipTitle)
        put(c.id, row)
    }
}.toString()

// Regeneration edits an event in place. Apply the new impacts to its original
// baseline, independent of subsequent comments, titles and score clamping.
internal fun HistoryEntryEntity.regeneratedRelationships(
    impacts: List<com.example.ai.RelationshipImpact>
): String? {
    val state = JSONObject(relationshipsJson ?: return null)
    val changes = impacts.associateBy { it.characterId }
    for (id in state.keys()) {
        val row = state.getJSONObject(id)
        val score = row.optInt("beforeScore", row.getInt("score"))
        val title = row.optString("beforeTitle", row.getString("title"))
        val change = changes[id]
        row.put("beforeScore", score).put("beforeTitle", title)
        row.put("score", (score + (change?.scoreDelta ?: 0)).coerceIn(-100, 100))
        row.put("title", change?.newTitle?.takeIf { it.isNotBlank() } ?: title)
    }
    return state.toString()
}

internal fun WorkspaceSnapshot.rewoundTo(entryId: String): WorkspaceSnapshot {
    val target = historyEntries.singleOrNull { it.id == entryId && it.entryType == HistoryEntryType.EVENT.name }
        ?: error("This event is no longer available.")
    val cutoff = target.checkpoint.takeIf { target.relationshipsJson != null }
    // Each row is stamped once, at the first event that includes it. Null
    // means it arrived after the last checkpoint. Old saves have only times.
    fun keep(checkpoint: Long?, time: Long): Boolean =
        if (cutoff == null) time <= target.createdAt
        else checkpoint != null && checkpoint <= cutoff

    val (history, removed) = historyEntries.partition { keep(it.checkpoint, it.createdAt) }
    val retainedPosts = posts.filter { keep(it.checkpoint, it.createdAt) }
    val postIds = retainedPosts.mapTo(hashSetOf()) { it.id }
    val state = cutoff?.let { JSONObject(checkNotNull(target.relationshipsJson)) }
    val restored = if (state != null) {
        characters.map { c ->
            val row = state.optJSONObject(c.id)
            c.copy(
                relationshipScore = row?.getInt("score") ?: 0,
                relationshipTitle = row?.getString("title") ?: "New Acquaintance"
            )
        }
    } else {
        // Legacy saves have applied score deltas and resulting titles but
        // no record of manual title edits or comment-driven relationship changes.
        val deltas = removed.flatMap { HistoryJsonCodec.decodeThoughts(it.accountThoughtsJson) }
            .groupBy { it.characterId }.mapValues { (_, changes) -> changes.sumOf { it.scoreDelta } }
        val titles = history.sortedBy { it.createdAt }
            .flatMap { HistoryJsonCodec.decodeThoughts(it.accountThoughtsJson) }
            .filter { it.newRelationshipTitle.isNotBlank() }.associateBy { it.characterId }
        characters.map { c ->
            if (!c.isUserCreated) c else c.copy(
                relationshipScore = (c.relationshipScore - (deltas[c.id] ?: 0)).coerceIn(-100, 100),
                relationshipTitle = titles[c.id]?.newRelationshipTitle
                    ?: if (c.id in deltas) "New Acquaintance" else c.relationshipTitle
            )
        }
    }
    return copy(
        characters = restored,
        posts = retainedPosts.map {
            if (it.imageStatus != ImageStatus.GENERATING.name) it else it.copy(
                imageStatus = ImageStatus.FAILED.name,
                imageError = "Image generation was interrupted. Tap retry to try again."
            )
        },
        comments = comments.filter { it.postId in postIds && keep(it.checkpoint, it.createdAt) },
        messages = messages.filter { keep(it.checkpoint, it.createdAt) },
        historyEntries = history
    )
}
