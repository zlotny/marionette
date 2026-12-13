package dev.marionette.voice

import java.text.Normalizer

object YesNo {
    private val yes = setOf(
        "yes", "yeah", "yep", "sure", "ok", "okay", "confirm", "do it", "send it", "go ahead", "correct",
        "sí", "si", "claro", "vale", "dale", "venga", "correcto", "adelante", "envía", "envia", "envíalo", "envialo", "hazlo", "por supuesto",
        "mándalo", "mandalo", "manda", "perfecto", "exacto", "eso es", "llama", "llámala", "llamala", "llámalo", "llamalo", "bórralo", "borralo",
        "llámale", "llamale", "envíaselo", "enviaselo", "mándaselo", "mandaselo", "mándale", "mandale",
        "yes please", "send", "call", "perfect", "exactly", "of course",
        "mándao", "mandao", "envíao", "enviao", "chámao", "chamao", "chámaa", "chamaa",
        "oui", "ouais", "d'accord", "vas-y", "vas y", "envoie", "envoie-le", "appelle", "bien sûr", "c'est bon",
        "ja", "jawohl", "genau", "klar", "mach", "mach das", "schick", "schick es", "ruf an", "in ordnung", "passt",
        "sim", "pode", "pode mandar", "envia", "liga", "isso", "beleza", "certo", "va bene", "invia", "chiama",
        "jazeker", "prima", "doe maar", "stuur", "japp", "skicka", "tak", "jasne", "wyślij", "evet", "tamam", "gönder",
        "да", "давай", "конечно", "отправь", "звони", "ага", "так",
        "نعم", "أيوه", "ايوه", "أجل", "हाँ", "हां", "haan", "ठीक है", "theek hai",
        "はい", "うん", "お願い", "送って", "네", "예", "응", "보내", "có", "ừ", "vâng", "gửi", "ndiyo", "sawa", "tuma", "oo", "opo", "sige", "ஆமா", "ஆம்", "சரி",
        "sale", "órale", "orale", "ándale", "andale", "listo", "simón", "simon", "de una", "aye", "grand", "go on",
        "ano", "jasně", "pošli", "zavolej", "igen", "persze", "rendben", "küldd", "hívd", "da", "može", "važi", "pošalji", "zovi",
        "כן", "בטח", "סבבה", "שלח", "תתקשר", "بله", "آره", "باشه", "بفرست", "زنگ بزن", "ναι", "kyllä", "joo", "trimite", "sună",
        "جی", "جی ہاں", "ہاں", "بھیج دو", "بھیجو", "haan ji", "ji haan", "bhej do", "bhejo",
        "ie", "jo", "ouin", "jah", "taip", "seveda", "já", "sendu", "إيه", "اي", "好", "好的", "可以", "是", "對", "对", "ta", "dale ta", "εντάξει", "dobra", "ਹਾਂ", "ਹਾਂ ਜੀ", "ja hoor", "ja graag",
    )
    private val hedgeYes = setOf("va pues", "ya va", "va")
    private val fillers = setOf("por favor", "gracias", "please", "thanks", "thank you", "お願いします", "おねがいします", "ください", "man", "hoor", "lah", "la", "啦")
    private val hedges = setOf("pues", "que", "eh", "ah", "oh", "bueno", "hombre", "va", "ya", "um", "uh", "hmm", "well", "oye", "mira")
    private val reassurances = listOf("no te preocupes", "no hay problema", "no pasa nada", "sin problema", "no worries", "no problem")
    private val no = setOf(
        "no", "nope", "cancel", "stop", "don't", "do not", "never mind", "nevermind",
        "cancela", "cancelar", "para", "déjalo", "dejalo", "mejor no", "nada",
        "non", "annule", "laisse tomber", "nein", "nee", "abbrechen", "lass es", "stopp", "não", "annulla", "niet",
        "nej", "avbryt", "nie", "anuluj", "hayır", "iptal", "нет", "не надо", "отмена", "ні",
        "لا", "नहीं", "nahi", "いいえ", "いや", "やめて", "아니", "아니요", "취소", "không", "thôi", "hủy", "hapana",
        "arrête", "arrete", "hindi", "huwag", "இல்லை", "வேண்டாம்",
        "ne", "nemoj", "zruš", "nechci", "nem", "mégse", "ne treba", "לא", "בטל", "نه", "نخیر", "لغو", "όχι", "ei", "nei", "nu", "نہیں", "nahin", "na", "nah", "不要", "不用", "不", "nei takk", "ਨਹੀਂ",
    )

    private val noAnywhere = setOf("no", "nope", "cancel", "cancela", "cancelar", "dejalo", "dont", "stop", "non", "nein", "nao", "nej", "нет", "hayır", "لا", "nahi", "いいえ", "아니", "hapana", "arrete", "nem", "mégse", "nemoj", "לא", "نه", "نخیر", "όχι")
    private val notRefusal = setOf("hay", "pasa", "problema", "problem", "worries", "te")
    private val yesFolded by lazy { yes.map(::fold) }
    private val noFolded by lazy { no.map(::fold) }
    private val vocabulary by lazy { (yes + no + fillers + hedges).flatMap { fold(it).split(' ') }.toSet() }
    private val reassurancesFolded by lazy { reassurances.map(::fold) }
    private val markers by lazy { CHANGE_MARKERS.map { " ${fold(it)}" + if (it.endsWith(" ")) " " else "" } }

    fun isBare(text: String): Boolean {
        val words = words(text)
        if (words.isEmpty()) return true
        return words.all { it in vocabulary }
    }

    fun isCorrection(text: String): Boolean = words(text).size >= 2 && !isBare(text)

    fun changesRequest(text: String): Boolean {
        val t = " ${words(text).joinToString(" ")} "
        return text.any(Char::isDigit) || markers.any { it in t }
    }

    private val CHANGE_MARKERS = listOf(
        " a las ", " cambia", " pon ", " dile ", " di que ", " mejor a ", " mejor di", " en vez ", " en lugar ", " añade", " y que ",
        " a su ", " al ", " a la otra ", " al otro ", " por sms", " por whatsapp", " por telegram",
        " instead", " change", " to his ", " to her ", " by text", " make it ", " say ", " tell ", " add ",
    )

    private fun fold(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("['’]"), "")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    private fun words(text: String): List<String> {
        var folded = " ${fold(text)} "
        reassurancesFolded.forEach { folded = folded.replace(" $it ", " vale ") }
        return folded.split(' ').filter { it.isNotEmpty() }
    }

    fun startsYes(text: String): Boolean {
        val joined = words(text).dropWhile { it in hedges }.joinToString(" ")
        return yesFolded.any { joined == it || joined.startsWith("$it ") }
    }

    fun parse(text: String): Boolean? {
        if (words(text).joinToString(" ") in hedgeYes) return true
        val words = words(text).dropWhile { it in hedges }
        if (words.isEmpty()) return null
        val joined = words.joinToString(" ")
        val refusal = words.indices.any { i -> words[i] in noAnywhere && !(words[i] == "no" && words.getOrNull(i + 1) in notRefusal) }
        val negative = noFolded.any { joined == it || joined.startsWith("$it ") || (it.contains(' ') && joined.contains(it)) } || refusal
        if (negative) return false
        val positive = yesFolded.any { joined == it || joined.startsWith("$it ") || (it.contains(' ') && joined.contains(it)) }
        return if (positive) true else null
    }
}
