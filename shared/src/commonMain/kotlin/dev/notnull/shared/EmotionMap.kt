package dev.notnull.shared

/**
 * Tradução das 11 emoções do LLM para presets VRM 1.0 + rotação da cabeça.
 *
 * Os valores vêm de main.gd (emotion_to_blend / _set_emotion). O VRM da Kate
 * não tem expressões LookLeft/LookUp/LookDown, então esses casos continuam
 * sendo approximados por rotação da cabeça.
 */
object EmotionMap {
    const val EXPRESSION_STRENGTH = 0.65f

    data class Target(
        val expressions: Map<String, Float> = emptyMap(),
        /** graus, eixo X */
        val headPitch: Float = 0f,
        /** graus, eixo Y */
        val headYaw: Float = 0f,
        /** graus, eixo Z */
        val headTilt: Float = 0f,
    )

    fun target(emotion: String): Target =
        when (emotion) {
            "happy" -> Target(mapOf("happy" to 1.0f))
            "relaxed" -> Target(mapOf("relaxed" to 0.8f))
            "sad" -> Target(mapOf("sad" to 1.0f))
            "angry" -> Target(mapOf("angry" to 1.0f))
            "surprised" -> Target(mapOf("surprised" to 1.0f))
            "wink_r" -> Target(mapOf("blinkRight" to 1.0f, "happy" to 0.5f))
            "wink_l" -> Target(mapOf("blinkLeft" to 1.0f, "happy" to 0.5f))
            "sarcastic" ->
                Target(
                    expressions = mapOf("angry" to 0.4f, "blinkLeft" to 0.45f),
                    headYaw = -6f,
                )

            "thinking" ->
                Target(
                    expressions = mapOf("sad" to 0.2f),
                    headPitch = 4f,
                    headTilt = 5f,
                )

            "shy" ->
                Target(
                    expressions = mapOf("sad" to 0.35f, "happy" to 0.45f),
                    headPitch = -4f,
                )

            else -> Target()
        }
}
