package dev.notnull.llm

import dev.notnull.rag.RagContext

/** Formata a resposta do LLM para o canal (texto) ou para o TTS (voz). */
object ResponseFormatter {
    fun format(
        response: String,
        ragContext: RagContext?,
        mode: ResponseMode,
    ): String {
        if (ragContext == null) return response

        var text = response.trim()
        if (ragContext.hasSpoiler && !text.startsWith("⚠️") && !text.lowercase().contains("spoiler")) {
            text =
                if (mode == ResponseMode.VOICE) {
                    "Aviso de spoiler. $text"
                } else {
                    "⚠️ **Aviso de spoiler:** o conteúdo abaixo pode revelar chefes, história ou finais.\n\n$text"
                }
        }

        if (mode == ResponseMode.TEXT && ragContext.sources.isNotEmpty()) {
            val header = if (ragContext.fromWeb) "🌐 **Fontes (web):**" else "📚 **Fontes:**"
            val block = "\n\n$header\n${ragContext.sourcesText()}"
            val budget = MAX_DISCORD_MESSAGE_LENGTH - block.length
            if (budget > 0) {
                if (text.length > budget) text = text.take(budget - 1) + "…"
                text += block
            } else {
                text = text.take(MAX_DISCORD_MESSAGE_LENGTH - 1) + "…"
            }
        }

        return text
    }

    private const val MAX_DISCORD_MESSAGE_LENGTH = 2000
}
