package com.appforge.generated.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class SpecTest {
    @Test
    fun entityDefaultsAreEmpty() {
        val item = Note(title = "عنوان")
        assertEquals(0L, item.id)
        assertEquals("عنوان", item.title)
    }
}
