package dev.marionette.tools

object Syllabics {
    private val LATIN: Map<Char, String> = mapOf('ᐃ' to "i", 'ᐄ' to "ii", 'ᐅ' to "u", 'ᐆ' to "uu", 'ᐊ' to "a", 'ᐋ' to "aa", 'ᐱ' to "pi", 'ᐲ' to "pii", 'ᐳ' to "pu", 'ᐴ' to "puu", 'ᐸ' to "pa", 'ᐹ' to "paa", 'ᑉ' to "p", 'ᑎ' to "ti", 'ᑏ' to "tii", 'ᑐ' to "tu", 'ᑑ' to "tuu", 'ᑕ' to "ta", 'ᑖ' to "taa", 'ᑦ' to "t", 'ᑭ' to "ki", 'ᑮ' to "kii", 'ᑯ' to "ku", 'ᑰ' to "kuu", 'ᑲ' to "ka", 'ᑳ' to "kaa", 'ᒃ' to "k", 'ᒋ' to "gi", 'ᒌ' to "gii", 'ᒍ' to "gu", 'ᒎ' to "guu", 'ᒐ' to "ga", 'ᒑ' to "gaa", 'ᒡ' to "g", 'ᒥ' to "mi", 'ᒦ' to "mii", 'ᒧ' to "mu", 'ᒨ' to "muu", 'ᒪ' to "ma", 'ᒫ' to "maa", 'ᒻ' to "m", 'ᓂ' to "ni", 'ᓃ' to "nii", 'ᓄ' to "nu", 'ᓅ' to "nuu", 'ᓇ' to "na", 'ᓈ' to "naa", 'ᓐ' to "n", 'ᓯ' to "si", 'ᓰ' to "sii", 'ᓱ' to "su", 'ᓲ' to "suu", 'ᓴ' to "sa", 'ᓵ' to "saa", 'ᔅ' to "s", 'ᓕ' to "li", 'ᓖ' to "lii", 'ᓗ' to "lu", 'ᓘ' to "luu", 'ᓚ' to "la", 'ᓛ' to "laa", 'ᓪ' to "l", 'ᔨ' to "ji", 'ᔩ' to "jii", 'ᔪ' to "ju", 'ᔫ' to "juu", 'ᔭ' to "ja", 'ᔮ' to "jaa", 'ᔾ' to "j", 'ᕕ' to "vi", 'ᕖ' to "vii", 'ᕗ' to "vu", 'ᕘ' to "vuu", 'ᕙ' to "va", 'ᕚ' to "vaa", 'ᕝ' to "v", 'ᕆ' to "ri", 'ᕇ' to "rii", 'ᕈ' to "ru", 'ᕉ' to "ruu", 'ᕋ' to "ra", 'ᕌ' to "raa", 'ᕐ' to "r", 'ᕿ' to "qi", 'ᖀ' to "qii", 'ᖁ' to "qu", 'ᖂ' to "quu", 'ᖃ' to "qa", 'ᖄ' to "qaa", 'ᖅ' to "q", 'ᖏ' to "ngi", 'ᖐ' to "ngii", 'ᖑ' to "ngu", 'ᖒ' to "nguu", 'ᖓ' to "nga", 'ᖔ' to "ngaa", 'ᖕ' to "ng")

    fun hasAny(text: String): Boolean = text.any { it in LATIN }

    fun toLatin(text: String): String = buildString { text.forEach { append(LATIN[it] ?: it) } }
}
