package dev.notnull.llm

enum class ResponseMode { TEXT, VOICE }

class LlmProviderException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Provedor de geração de texto. Embeddings continuam no Ollama. */
interface LlmClient {
    suspend fun generateResponse(
        prompt: String,
        context: String? = null,
        knowledgeContext: String? = null,
        mode: ResponseMode = ResponseMode.TEXT,
    ): String
}
