package com.example.ui

import com.example.data.local.HistoryEntryDisplay
import com.example.data.local.HistoryEntryEntity
import com.example.data.local.RandomEventDraft
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [EventModalState.isActivelyGenerating] drives `isGenerating` (screen-on
 * flag + wake lock) for event work: it must be true only while event text is
 * actually being generated/resolved/regenerated, not while the modal is
 * parked waiting for the user to tap an option.
 */
class EventGenerationActiveTest {

    private val draft = RandomEventDraft(title = "T", description = "D", options = emptyList())

    private val entry = HistoryEntryDisplay(
        entity = HistoryEntryEntity(
            id = "entry_1",
            entryType = "EVENT",
            title = "T",
            description = "D",
            resultDescription = "R",
            impactSummary = "I"
        ),
        options = emptyList(),
        accountThoughts = emptyList()
    )

    @Test
    fun `closed failed and ready states are not generating`() {
        assertFalse(EventModalState.Closed.isActivelyGenerating())
        assertFalse(EventModalState.ChoosingType().isActivelyGenerating())
        assertFalse(EventModalState.GenerationFailed("boom").isActivelyGenerating())
        assertFalse(EventModalState.Ready(draft = draft).isActivelyGenerating())
    }

    @Test
    fun `generating and resolving states are generating`() {
        assertTrue(EventModalState.GeneratingEvent.isActivelyGenerating())
        assertTrue(
            EventModalState.Resolving(
                draft = draft,
                selectedOptionIndex = 0,
                diceRollEnabled = true,
                chosenD20 = 12
            ).isActivelyGenerating()
        )
    }

    @Test
    fun `resolved is generating only while responses regenerate`() {
        assertFalse(
            EventModalState.Resolved(draft = draft, entry = entry, chosenD20 = 12)
                .isActivelyGenerating()
        )
        assertTrue(
            EventModalState.Resolved(
                draft = draft,
                entry = entry,
                chosenD20 = 12,
                isRegeneratingResponses = true
            ).isActivelyGenerating()
        )
    }
}
