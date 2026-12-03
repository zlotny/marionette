package dev.marionette.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonObjectCheckTest {
    @Test
    fun acceptsObjectsAndBlank() {
        assertTrue(isJsonObject("""{"to":"Ana"}"""))
        assertTrue(isJsonObject(""))
    }

    @Test
    fun rejectsCutOrNonObjectArguments() {
        assertFalse(isJsonObject("""{"to":"Ana","text":"llego tar"""))
        assertFalse(isJsonObject("[1,2]"))
        assertFalse(isJsonObject("null"))
    }
}
