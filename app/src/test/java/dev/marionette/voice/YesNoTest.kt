package dev.marionette.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class YesNoTest {
    @Test
    fun parsesAffirmativeAnswers() {
        listOf("yes", "Yeah.", "go ahead", "Sí", "si, envíalo", "Vale!", "claro que sí", "por supuesto").forEach {
            assertEquals(it, true, YesNo.parse(it))
        }
    }

    @Test
    fun parsesNegativeAnswers() {
        listOf("no", "No, gracias", "cancel", "mejor no", "déjalo", "don't send it", "never mind").forEach {
            assertEquals(it, false, YesNo.parse(it))
        }
    }

    @Test
    fun parsesOtherLanguages() {
        listOf("Oui", "oui, envoie", "Ja", "ja, schick es", "Sim", "sì", "Да", "давай", "Evet", "tak", "はい", "네", "Vâng", "ndiyo", "नमस्ते हाँ".substringAfter(' '), "Tamam").forEach {
            assertEquals(it, true, YesNo.parse(it))
        }
        listOf("Non", "non merci", "Nein", "não", "Нет", "hayır", "nej", "いいえ", "아니요", "không", "hapana", "nahi").forEach {
            assertEquals(it, false, YesNo.parse(it))
        }
        listOf("oui", "ja", "да", "はい").forEach { assertEquals(it, true, YesNo.isBare(it)) }
        assertEquals(false, YesNo.parse("c'est bon, arrête"))
        assertEquals(true, YesNo.parse("sige"))
    }

    @Test
    fun parsesRegionalAndCentralEuropeanAnswers() {
        listOf("Va pues", "Sale", "órale pues", "Listo", "Aye", "grand", "go on", "Ano", "jasně", "Igen", "persze", "Da", "može", "važi", "כן", "סבבה", "بله", "آره", "باشه", "Ναι", "kyllä").forEach {
            assertEquals(it, true, YesNo.parse(it))
        }
        listOf("Ne", "nemoj", "Nem", "mégse", "לא", "نه", "نخیر", "όχι", "ei", "igen, nem").forEach {
            assertEquals(it, false, YesNo.parse(it))
        }
        listOf("igen", "aye", "כן", "بله").forEach { assertEquals(it, true, YesNo.isBare(it)) }
        listOf("جی ہاں، بھیج دو", "はい、お願いします", "Va pues, mandalo", "Yeah man, send it").forEach { assertEquals(it, true, YesNo.parse(it)) }
        listOf("はい、お願いします", "Va pues, mandalo").forEach { assertEquals(it, true, YesNo.isBare(it)) }
        assertEquals(false, YesNo.parse("نہیں"))
        listOf("Ie", "Jo, passt", "Ouin", "Εντάξει", "Dobra", "ਹਾਂ ਜੀ", "Ja hoor").forEach { assertEquals(it, true, YesNo.parse(it)) }
        assertEquals(true, YesNo.isBare("Ja hoor"))
        listOf("Jah", "Taip", "Seveda", "Já, sendu", "إيه", "好", "Ta", "Ok lah").forEach { assertEquals(it, true, YesNo.parse(it)) }
        assertEquals(false, YesNo.parse("不要"))
        listOf("Na", "Nah").forEach { assertEquals(it, false, YesNo.parse(it)) }
    }

    @Test
    fun negativeWinsOverPositive() {
        assertEquals(false, YesNo.parse("no, mejor no lo envíes"))
        listOf("vale, no", "sí, no", "sí, cancela", "ok no").forEach { assertEquals(it, false, YesNo.parse(it)) }
    }

    @Test
    fun returnsNullWhenUnclear() {
        listOf("", "   ", "what time is it", "quizás mañana").forEach {
            assertEquals(it, null, YesNo.parse(it))
        }
    }

    @Test
    fun tellsBareAnswersFromCorrections() {
        assertEquals(true, YesNo.isBare("sí"))
        assertEquals(true, YesNo.isBare("vale, envíalo"))
        assertEquals(false, YesNo.isBare("sí, y dile que traigo pan"))
        assertEquals(true, YesNo.changesRequest("no, a las 9"))
        assertEquals(true, YesNo.changesRequest("no, mejor dile que mañana"))
        assertEquals(false, YesNo.changesRequest("no, mejor no lo envíes"))
    }

    @Test
    fun namesAreNotBareAnswers() {
        assertEquals(false, YesNo.isBare("llama Pedro"))
        assertEquals(true, YesNo.isBare("sí, sí"))
    }

    @Test
    fun politeYesIsBare() {
        listOf("sí, por favor", "sí, gracias", "vale, mándaselo", "sí, llámale").forEach {
            assertEquals(it, true, YesNo.parse(it))
            assertEquals(it, true, YesNo.isBare(it))
        }
    }

    @Test
    fun shortRedirectsAreCorrections() {
        listOf("no, a su móvil", "no, por SMS").forEach { assertEquals(it, true, YesNo.changesRequest(it)) }
        assertEquals(true, YesNo.isCorrection("al móvil"))
        assertEquals(false, YesNo.isCorrection("sí, gracias"))
    }

    @Test
    fun noHayProblemaIsYes() {
        assertEquals(true, YesNo.parse("Sí, no hay problema"))
        assertEquals(true, YesNo.parse("«Sí»…"))
        assertEquals(false, YesNo.parse("Don't send it"))
    }

    @Test
    fun hedgedYesIsBare() {
        listOf("claro que sí", "pues sí", "que sí", "venga, va", "eh, sí", "bueno, vale", "no te preocupes, mándalo", "no hay problema", "sí, mándao").forEach {
            assertEquals(it, true, YesNo.parse(it))
            assertEquals(it, true, YesNo.isBare(it))
        }
    }

    @Test
    fun yesWithNewContentIsACorrection() {
        assertEquals(false, YesNo.parse("sí, que no puedo ir"))
        assertEquals(false, YesNo.isBare("sí, que no puedo ir"))
        assertEquals(true, YesNo.startsYes("sí, que no puedo ir"))
        assertEquals(false, YesNo.startsYes("no, mejor no lo envíes"))
    }
}
