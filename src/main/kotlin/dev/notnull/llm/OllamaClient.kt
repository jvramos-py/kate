package dev.notnull.llm

import dev.notnull.KateLog
import dev.notnull.config.Config
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.timeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

class OllamaClient : LlmClient {
    private val json =
        Json {
            ignoreUnknownKeys = true
        }

    private val client =
        HttpClient(CIO) {
            install(ContentNegotiation) {
                json(json)
            }
        }

    private val generateUrl: String
        get() = "${Config.ollamaUrl}/api/generate"
    private val embedUrl: String
        get() = "${Config.ollamaUrl}/api/embed"

    suspend fun getEmbeddings(
        text: String,
        model: String = Config.ollamaEmbeddingModel,
    ): List<Float>? =
        try {
            val response =
                client.post(embedUrl) {
                    contentType(ContentType.Application.Json)
                    setBody(OllamaEmbedRequest(model = model, input = text))
                    timeout {
                        requestTimeoutMillis = 30_000
                        connectTimeoutMillis = 5_000
                    }
                }
            if (response.status.isSuccess()) {
                response.body<OllamaEmbedResponse>().embeddings.firstOrNull()
            } else {
                null
            }
        } catch (e: Exception) {
            throw IllegalStateException("Erro na requisição de embeddings: ${e.message}", e)
        }

    suspend fun getEmbeddingsBatch(
        texts: List<String>,
        model: String = Config.ollamaEmbeddingModel,
    ): List<List<Float>>? {
        if (texts.isEmpty()) return emptyList()
        return try {
            val response =
                client.post(embedUrl) {
                    contentType(ContentType.Application.Json)
                    setBody(OllamaEmbedBatchRequest(model = model, input = texts))
                    timeout {
                        requestTimeoutMillis = 120_000
                        connectTimeoutMillis = 10_000
                    }
                }
            if (response.status.isSuccess()) {
                response.body<OllamaEmbedResponse>().embeddings
            } else {
                KateLog.debug { "Erro no batch de embeddings: ${response.bodyAsText().take(300)}" }
                null
            }
        } catch (e: Exception) {
            KateLog.debug { "Erro no batch de embeddings: ${e.message}" }
            null
        }
    }

    override suspend fun generateResponse(
        prompt: String,
        context: String?,
        knowledgeContext: String?,
        mode: ResponseMode,
    ): String {
        val hasKnowledge = LlmPrompts.hasKnowledge(knowledgeContext)
        val system = LlmPrompts.build(mode, context, knowledgeContext)
        return try {
            val response =
                client.post(generateUrl) {
                    contentType(ContentType.Application.Json)
                    setBody(
                        OllamaRequest(
                            prompt = prompt,
                            model = Config.ollamaModel,
                            system = system,
                            stream = false,
                            think = false,
                            keep_alive = "30m",
                            options =
                                OllamaOptions(
                                    num_ctx = if (mode == ResponseMode.VOICE) 4_096 else 8_192,
                                    temperature = if (hasKnowledge) 0.4 else 0.7,
                                    top_p = 0.9,
                                    num_predict = if (mode == ResponseMode.VOICE) 120 else 700,
                                ),
                        ),
                    )
                    timeout {
                        requestTimeoutMillis = 90_000
                        connectTimeoutMillis = 10_000
                    }
                }
            KateLog.debug { "HTTP Status: ${response.status}" }

            if (response.status.isSuccess()) {
                val result = response.body<OllamaResponse>()
                KateLog.debug { "Response: $result" }
                result.response
            } else {
                val errorBody = response.bodyAsText()
                KateLog.debug { "Erro na resposta do Ollama: $errorBody" }
                "Bah piá, o Ollama me deu um fora (erro ${response.status.value}): $errorBody"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KateLog.debug { "Erro detalhado: $e" }
            e.printStackTrace()
            "Bah piá, deu um erro aqui no meu cérebro: ${e.message}"
        }
    }

    suspend fun updateSummary(
        oldSummary: String?,
        newMessage: String,
    ): String {
        val prompt =
            if (oldSummary != null) {
                "Atualize o seguinte resumo da conversa com a nova mensagem abaixo. " +
                    "Mantenha o resumo conciso e em português.\n\n" +
                    "Resumo atual: $oldSummary\n\nNova mensagem: $newMessage\n\nNovo resumo:"
            } else {
                "Crie um resumo conciso em português para a seguinte mensagem inicial de uma conversa:\n\n" +
                    "$newMessage\n\nResumo:"
            }

        return try {
            val response =
                client.post(generateUrl) {
                    contentType(ContentType.Application.Json)
                    setBody(OllamaRequest(prompt = prompt, model = Config.ollamaSummaryModel, stream = false))
                    timeout {
                        requestTimeoutMillis = 30_000
                        connectTimeoutMillis = 10_000
                    }
                }
            if (response.status.isSuccess()) {
                response.body<OllamaResponse>().response.trim()
            } else {
                "Resumo da conversa em andamento."
            }
        } catch (_: Exception) {
            oldSummary ?: "Resumo da conversa em andamento."
        }
    }
}
