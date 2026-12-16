package com.example.ui

import com.example.data.local.HistoryEntryDisplay
import com.example.data.local.HistoryEntryEntity
import com.example.data.local.RandomEventDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The feed Pulse for a resolved event runs only when the outcome menu closes
 * (see [pendingEventPulseDay]). While the menu stays open the user may retry
 * the outcome as many times as they like; none of those retries may pulse.
 */
class EventPulseOnExitTest {

    private val draft = RandomEventDraft(title = "T", description = "D", options = emptyList())

    private val entry = HistoryEntryDisplay(
        entity = HistoryEntryEntity(
            id = "entry_1",
            entryType = "EVENT",
            title = "T",
            description = "D",
            resultDescription = "R",
            impactSummary = "I",
            dayIndex = 4
        ),
        options = emptyList(),
        accountThoughts = emptyList()
    )

    @Test
    fun `closing a resolved outcome pulses the day the event opened`() {
        assertEquals(
            4,
            EventModalState.Resolved(draft = draft, entry = entry, chosenD20 = 12)
                .pendingEventPulseDay()
        )
    }

    @Test
    fun `retrying the outcome does not pulse`() {
        assertNull(
            EventModalState.Resolved(
                draft = draft,
                entry = entry,
                chosenD20 = 12,
                isRegeneratingResponses = true
            ).pendingEventPulseDay()
        )
    }

    @Test
    fun `states before a resolution do not pulse`() {
        assertNull(EventModalState.Closed.pendingEventPulseDay())
        assertNull(EventModalState.ChoosingType().pendingEventPulseDay())
        assertNull(EventModalState.GeneratingEvent.pendingEventPulseDay())
        assertNull(EventModalState.GenerationFailed("boom").pendingEventPulseDay())
        assertNull(EventModalState.Ready(draft = draft).pendingEventPulseDay())
        assertNull(
            EventModalState.Resolving(
                draft = draft,
                selectedOptionIndex = 0,
                diceRollEnabled = true,
                chosenD20 = 12
            ).pendingEventPulseDay()
        )
    }
}
