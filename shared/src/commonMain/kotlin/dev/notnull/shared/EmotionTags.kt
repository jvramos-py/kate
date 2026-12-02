package dev.notnull.shared

/**
 * Tags de emoção que o modelo pode colocar no início da resposta em voz.
 * A tag é removida antes do TTS e enviada separadamente para o avatar.
 *
 * Fonte única para o backend JVM e o frontend Kotlin/JS.
 */
object EmotionTags {
    const val DEFAULT = "neutral"

    val all: Set<String> =
        setOf(
            "neutral",
            "happy",
            "relaxed",
            "sad",
            "angry",
            "surprised",
            "wink_r",
            "wink_l",
            "sarcastic",
            "thinking",
            "shy",
        )

    private val tagRegex = Regex("^\\s*\\[([A-Z_]+)]\\s*")

    fun parse(response: String): Pair<String, String> {
        val match = tagRegex.find(response) ?: return DEFAULT to response.trim()

        val raw = match.groupValues[1].lowercase()
        val emotion = if (raw in all) raw else DEFAULT
        val text = response.removeRange(match.range).trim()
        return emotion to text
    }
}
