package dev.notnull.audio

object SpeechText {
    private data class Rule(
        val regex: Regex,
        val replacement: String,
    )

    // Texto falado comum: letras, números e pontuação leve não precisam passar pelas regras.
    private val plainSpeech = Regex("""^[\p{L}\p{N} .,!?;:'"()-]+$""")

    private val rules =
        listOf(
            Rule(Regex("\\s*\\[(?:NEUTRAL|HAPPY|RELAXED|SAD|ANGRY|SURPRISED|WINK_R|WINK_L|SARCASTIC|THINKING|SHY)]\\s*"), " "),
            Rule(Regex("\\s*\\[\\d+]\\s*"), " "),
            Rule(Regex("(?s)(```|~~~)[^\\n]*\\n?(.*?)\\1"), "$2"),
            Rule(Regex("```"), ""),
            Rule(Regex("~~~"), ""),
            Rule(Regex("`([^`]*)`"), "$1"),
            Rule(Regex("`"), ""),
            Rule(Regex("!\\[([^]]*)]\\([^)]*\\)"), "$1"),
            Rule(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1"),
            Rule(Regex("<[^>]+>"), ""),
            Rule(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), ""),
            Rule(Regex("(?m)^\\s{0,3}>\\s?"), ""),
            Rule(Regex("(?m)^\\s*[-*+]\\s+"), ""),
            Rule(Regex("(?m)^\\s*[•·▪◦]\\s*"), ""),
            Rule(Regex("(?m)^\\s*\\d+[.)]\\s+"), ""),
            Rule(Regex("(?m)^\\s*([-*_=])\\s*(?:\\1\\s*){2,}$"), ""),
            Rule(Regex("(?m)^\\s*\\|?\\s*:?-{3,}:?\\s*(?:\\|\\s*:?-{3,}:?\\s*)+\\|?\\s*$"), ""),
            Rule(Regex("\\|"), ", "),
            Rule(Regex("https?://\\S+"), "link"),
            Rule(Regex("[*_~]"), ""),
            Rule(Regex("[\\p{So}\\p{Sk}\\x{1F000}-\\x{1FAFF}]"), ""),
            Rule(Regex("[\\u200B-\\u200D\\uFEFF\\uFE0E\\uFE0F\\u20E3]"), ""),
            Rule(Regex("\\s*(?:--+|[—–])\\s*"), ", "),
            Rule(Regex("\\s+-\\s+"), ", "),
            Rule(Regex("…"), "..."),
            Rule(Regex("\\s+"), " "),
            Rule(Regex("\\s+([,.!?;:])"), "$1"),
            Rule(Regex("([!?])[,;:]+"), "$1"),
            Rule(Regex("([,;:])\\s*[,;:]+"), "$1"),
            Rule(Regex("^[\\s,;:]+"), ""),
            Rule(Regex("[\\s,;:]+$"), ""),
        )

    fun sanitize(text: String): String {
        if (plainSpeech.matches(text)) return text

        var result = text
        for (rule in rules) {
            result = result.replace(rule.regex, rule.replacement)
        }
        return result.trim()
    }
}
