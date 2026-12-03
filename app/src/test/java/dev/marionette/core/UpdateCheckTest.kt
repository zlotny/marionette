package dev.marionette.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test
    fun comparesVersions() {
        assertTrue(UpdateCheck.newer("1.5.0", "1.4.0"))
        assertTrue(UpdateCheck.newer("1.10.0", "1.9.3"))
        assertFalse(UpdateCheck.newer("1.4.0", "1.4.0"))
        assertFalse(UpdateCheck.newer("1.3.9", "1.4.0"))
        assertFalse(UpdateCheck.newer("", "1.4.0"))
    }
}
