package dev.marionette.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class TextDirectionsTest {
    @Test
    fun picksTheMainScript() {
        assertEquals(true, TextDirections.mostlyRtl("VPN خاموشه، ولی اینترنت وصله"))
        assertEquals(true, TextDirections.mostlyRtl("{\"label\":\"רשמי\",\"body\":\"שלום, הפוליסה שלך מתחדשת ב-1 בינואר\"}"))
        assertEquals(false, TextDirections.mostlyRtl("Timer set for ten minutes."))
        assertEquals(false, TextDirections.mostlyRtl("Added: Dežurstvo, Saturday"))
    }
}
