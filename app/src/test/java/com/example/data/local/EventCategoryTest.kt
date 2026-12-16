package com.example.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventCategoryTest {

    @Test
    fun `random keeps the classic behavior with no prompt directive`() {
        assertNull(EventCategory.RANDOM.promptDirective)
    }

    @Test
    fun `every forced type has a label and a prompt directive`() {
        EventCategory.entries.filter { it != EventCategory.RANDOM }.forEach { category ->
            assertTrue(category.label.isNotBlank())
            assertTrue(category.promptDirective?.isNotBlank() == true)
        }
    }

    @Test
    fun `labels are unique`() {
        assertEquals(
            EventCategory.entries.size,
            EventCategory.entries.map { it.label }.distinct().size
        )
    }

    @Test
    fun `picker offers random plus the six forced types`() {
        assertEquals(7, EventCategory.entries.size)
        assertEquals(EventCategory.RANDOM, EventCategory.entries.first())
    }
}
