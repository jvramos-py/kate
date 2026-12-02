package dev.notnull.avatar

import dev.notnull.audio.WakeWordMatcher
import java.text.Normalizer

/**
 * Política de sessão ativa e filtragem de transcrições para o modo desktop.
 * Dispensa a wake word dentro de 18 segundos após a última fala da Kate
 * e encerra a janela imediatamente diante de despedidas curtas.
 */
object DesktopConversationPolicy {
    const val ACTIVE_WINDOW_MS = 18_000L

    private val closingPhrases =
        setOf(
            "obrigado",
            "obrigada",
            "valeu",
            "tchau",
            "ate mais",
            "pode parar",
            "encerrar",
        )

    private val hallucinationPhrases =
        setOf(
            "blank audio",
            "silencio",
            "musica",
            "aplausos",
            "riso",
            "risos",
            "obrigado por assistir",
            "obrigada por assistir",
            "legendas pela comunidade amara org",
            "legendas por",
            "amara org",
            "inscreva se",
            "inscreva se no canal",
            "se inscreva no canal",
            "curta e compartilhe",
            "nao esqueca de se inscrever",
            "ate o proximo video",
            "nomes kate ana joao",
        )

    private val bracketedTagRegex = Regex("\\[[^\\]]*]|\\([^)]*\\)|♪[^♪]*♪")
    private val whitespaceRegex = Regex("\\s+")
    private val nonAlphanumericRegex = Regex("[^a-z0-9]+")
    private val combiningMarksRegex = Regex("\\p{M}+")

    sealed interface SpeechDecision {
        data object Ignore : SpeechDecision

        data object CloseSession : SpeechDecision

        data class Process(
            val text: String,
            val triggeredByActiveWindow: Boolean,
        ) : SpeechDecision
    }

    fun cleanTranscription(raw: String): String? {
        val cleaned =
            raw
                .replace(bracketedTagRegex, " ")
                .replace(whitespaceRegex, " ")
                .trim()
        if (cleaned.isEmpty()) return null

        val normalized = normalize(cleaned)
        if (normalized.isEmpty() || normalized in hallucinationPhrases) return null
        return cleaned
    }

    fun isClosingPhrase(cleanText: String): Boolean = normalize(cleanText) in closingPhrases

    fun isInActiveWindow(
        nowMs: Long,
        lastResponseFinishedAt: Long,
    ): Boolean = lastResponseFinishedAt > 0L && (nowMs - lastResponseFinishedAt) in 0L until ACTIVE_WINDOW_MS

    fun evaluate(
        rawText: String,
        nowMs: Long,
        lastResponseFinishedAt: Long,
    ): SpeechDecision {
        val clean = cleanTranscription(rawText) ?: return SpeechDecision.Ignore
        val inActiveWindow = isInActiveWindow(nowMs, lastResponseFinishedAt)
        if (inActiveWindow && isClosingPhrase(clean)) {
            return SpeechDecision.CloseSession
        }
        if (WakeWordMatcher.isCalled(clean)) {
            return SpeechDecision.Process(text = clean, triggeredByActiveWindow = false)
        }
        if (inActiveWindow) {
            return SpeechDecision.Process(text = clean, triggeredByActiveWindow = true)
        }
        return SpeechDecision.Ignore
    }

    private fun normalize(text: String): String {
        val lower = text.lowercase()
        val withoutAccents =
            Normalizer
                .normalize(lower, Normalizer.Form.NFD)
                .replace(combiningMarksRegex, "")
        return withoutAccents.replace(nonAlphanumericRegex, " ").trim()
    }
}
