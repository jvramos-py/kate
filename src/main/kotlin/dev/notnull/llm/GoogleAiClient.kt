package dev.notnull.llm

import dev.notnull.config.Config
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Cliente para a API do Google AI Studio (Gemini generateContent). */
class GoogleAiClient(
    private val apiKey: String =
        Config.googleApiKey
            ?: error("Defina GOOGLE_API_KEY para usar o provedor 'google'."),
    private val model: String = Config.googleModel,
    private val client: HttpClient = createHttpClient(),
) : LlmClient {
    override suspend fun generateResponse(
        prompt: String,
        context: String?,
        knowledgeContext: String?,
        mode: ResponseMode,
    ): String {
        val system = LlmPrompts.build(mode, context, knowledgeContext)
        val url =
            "https://generativelanguage.googleapis.com/v1beta/models/" +
                "$model:generateContent"

        return try {
            val response =
                client.post(url) {
                    header("x-goog-api-key", apiKey)
                    contentType(ContentType.Application.Json)
                    setBody(
                        GoogleGenerateRequest(
                            systemInstruction = GoogleContent(parts = listOf(GooglePart(system))),
                            contents =
                                listOf(
                                    GoogleContent(
                                        role = "user",
                                        parts = listOf(GooglePart(prompt)),
                                    ),
                                ),
                            generationConfig =
                                GoogleGenerationConfig(
                                    maxOutputTokens = if (mode == ResponseMode.VOICE) 220 else 700,
                                ),
                        ),
                    )
                    timeout {
                        requestTimeoutMillis = 60_000
                        connectTimeoutMillis = 10_000
                    }
                }

            if (response.status.isSuccess()) {
                val result = response.body<GoogleGenerateResponse>()
                val text =
                    result.candidates
                        .firstOrNull()
                        ?.content
                        ?.parts
                        .orEmpty()
                        .joinToString("") { it.text.orEmpty() }
                        .trim()
                if (text.isBlank()) {
                    throw LlmProviderException(
                        "Google não devolveu texto (${result.candidates.firstOrNull()?.finishReason ?: "vazio"})",
                    )
                }
                text
            } else {
                val errorBody = response.bodyAsText()
                throw LlmProviderException(
                    "Google AI HTTP ${response.status.value}: " +
                        errorBody.replace(Regex("\\s+"), " ").take(200),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmProviderException) {
            throw e
        } catch (e: Exception) {
            throw LlmProviderException("Falha no Google AI: ${e.message}", e)
        }
    }

    companion object {
        private val json =
            Json {
                ignoreUnknownKeys = true
            }

        fun createHttpClient(): HttpClient =
            HttpClient(CIO) {
                install(ContentNegotiation) {
                    json(json)
                }
            }
    }
}

@Serializable
private data class GooglePart(
    val text: String? = null,
)

@Serializable
private data class GoogleContent(
    val role: String? = null,
    val parts: List<GooglePart> = emptyList(),
)

@Serializable
private data class GoogleGenerationConfig(
    val maxOutputTokens: Int? = null,
)

@Serializable
private data class GoogleGenerateRequest(
    val systemInstruction: GoogleContent? = null,
    val contents: List<GoogleContent>,
    val generationConfig: GoogleGenerationConfig? = null,
)

@Serializable
private data class GoogleCandidate(
    val content: GoogleContent? = null,
    val finishReason: String? = null,
)

@Serializable
private data class GoogleGenerateResponse(
    val candidates: List<GoogleCandidate> = emptyList(),
)
