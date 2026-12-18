package dev.marionette.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class PhononVoiceTest {
    @Test
    fun supportedLanguageUsesItsOwnVoice() {
        assertEquals("en" to "Pippa", PhononVoice(mapOf("es" to "Nerea", "en" to "Pippa"), "es-ES").resolve("en-US"))
    }

    @Test
    fun supportedLanguageWithoutChoiceUsesDefaultVoice() {
        assertEquals("pt" to "", PhononVoice(mapOf("es" to "Nerea"), "es-ES").resolve("pt-PT"))
    }

    @Test
    fun unsupportedLanguageUsesMainVoice() {
        assertEquals("es" to "Nerea", PhononVoice(mapOf("es" to "Nerea"), "es-ES").resolve("gl-ES"))
    }

    @Test
    fun unsupportedMainLanguageFallsBack() {
        assertEquals("es" to "", PhononVoice(emptyMap(), "gl-ES").resolve("gl-ES"))
    }

    @Test
    fun sameAsMainUsesMainVoice() {
        assertEquals("es" to "Nerea", PhononVoice(mapOf("es" to "Nerea", "gl" to PhononVoice.SAME_AS_MAIN), "es-ES").resolve("gl-ES"))
    }
}
