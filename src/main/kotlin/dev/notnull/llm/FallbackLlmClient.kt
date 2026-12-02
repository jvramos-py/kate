package dev.notnull.llm

import dev.notnull.KateLog
import kotlinx.coroutines.CancellationException

/** Tenta o provedor principal e cai para o secundário em caso de falha. */
class FallbackLlmClient(
    private val primary: LlmClient,
    private val fallback: LlmClient,
) : LlmClient {
    override suspend fun generateResponse(
        prompt: String,
        context: String?,
        knowledgeContext: String?,
        mode: ResponseMode,
    ): String =
        try {
            primary.generateResponse(prompt, context, knowledgeContext, mode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KateLog.warn { "Provedor principal falhou (${e.message}); usando fallback." }
            fallback.generateResponse(prompt, context, knowledgeContext, mode)
        }
}
