package dev.notnull.llm

import dev.notnull.config.Config
import dev.notnull.config.ConfigSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReloadableLlmClientTest {
    private fun snapshot(
        llmProvider: String = "google",
        googleApiKey: String? = "key-1",
        googleModel: String = "gemini-1",
        ollamaModel: String = "kate-1",
    ): ConfigSnapshot =
        Config
            .load(
                env = { null },
                dotenvPath = Path.of("nonexistent.env"),
                configPath = Path.of("nonexistent.json"),
            ).copy(
                llmProvider = llmProvider,
                googleApiKey = googleApiKey,
                googleModel = googleModel,
                ollamaModel = ollamaModel,
            )

    @Test
    fun `google provider uses google primary with ollama fallback and switches cleanly on reload`() =
        runBlocking {
            var shouldFailGoogle = false
            val ollamaCalls = mutableListOf<String>()
            val googleConfigs = mutableListOf<Pair<String, String>>()

            val fakeOllama =
                object : LlmClient {
                    override suspend fun generateResponse(
                        prompt: String,
                        context: String?,
                        knowledgeContext: String?,
                        mode: ResponseMode,
                    ): String {
                        ollamaCalls.add(prompt)
                        return "ollama:$prompt"
                    }
                }

            val client =
                ReloadableLlmClient(
                    ollamaClient = fakeOllama,
                    configProvider = { snapshot(llmProvider = "google", googleApiKey = "key-1", googleModel = "gemini-1") },
                    googleClientFactory = { apiKey, model ->
                        googleConfigs.add(apiKey to model)
                        object : LlmClient {
                            override suspend fun generateResponse(
                                prompt: String,
                                context: String?,
                                knowledgeContext: String?,
                                mode: ResponseMode,
                            ): String {
                                if (shouldFailGoogle) throw LlmProviderException("quota")
                                return "google:$apiKey:$model:$prompt"
                            }
                        }
                    },
                )

            assertEquals("google:key-1:gemini-1:oi", client.generateResponse("oi"))
            assertTrue(client.currentConfig().fallbackEnabled)

            shouldFailGoogle = true
            assertEquals("ollama:fallback", client.generateResponse("fallback"))
            assertEquals(listOf("fallback"), ollamaCalls)

            // Switch to Ollama-only
            shouldFailGoogle = false
            val ollamaConfig = client.reload(snapshot(llmProvider = "ollama", googleApiKey = "key-1", ollamaModel = "kate-2"))
            assertEquals("ollama", ollamaConfig.activeProvider)
            assertFalse(ollamaConfig.fallbackEnabled)
            assertEquals("ollama:direto", client.generateResponse("direto"))

            // Switch back to Google with updated API key and model
            val googleConfig =
                client.reload(
                    snapshot(
                        llmProvider = "google",
                        googleApiKey = "key-2",
                        googleModel = "gemini-2",
                    ),
                )
            assertEquals("google", googleConfig.activeProvider)
            assertTrue(googleConfig.fallbackEnabled)
            assertEquals("google:key-2:gemini-2:oi2", client.generateResponse("oi2"))
            assertEquals(listOf("key-1" to "gemini-1", "key-2" to "gemini-2"), googleConfigs)
        }

    @Test
    fun `google provider without api key safely falls back to ollama`() =
        runBlocking {
            val fakeOllama =
                object : LlmClient {
                    override suspend fun generateResponse(
                        prompt: String,
                        context: String?,
                        knowledgeContext: String?,
                        mode: ResponseMode,
                    ): String = "ollama-only:$prompt"
                }

            val client =
                ReloadableLlmClient(
                    ollamaClient = fakeOllama,
                    configProvider = { snapshot(llmProvider = "google", googleApiKey = "   ") },
                )

            val info = client.currentConfig()
            assertEquals("ollama", info.activeProvider)
            assertFalse(info.fallbackEnabled)
            assertFalse(info.hasGoogleApiKey)
            assertEquals("ollama-only:teste", client.generateResponse("teste"))
        }

    @Test
    fun `concurrent generateResponse and reload calls remain thread-safe`() =
        runBlocking {
            val fakeOllama =
                object : LlmClient {
                    override suspend fun generateResponse(
                        prompt: String,
                        context: String?,
                        knowledgeContext: String?,
                        mode: ResponseMode,
                    ): String {
                        delay(5)
                        return "ollama"
                    }
                }

            val client =
                ReloadableLlmClient(
                    ollamaClient = fakeOllama,
                    configProvider = { snapshot(llmProvider = "google", googleApiKey = "k0") },
                    googleClientFactory = { apiKey, _ ->
                        object : LlmClient {
                            override suspend fun generateResponse(
                                prompt: String,
                                context: String?,
                                knowledgeContext: String?,
                                mode: ResponseMode,
                            ): String {
                                delay(5)
                                return "google:$apiKey"
                            }
                        }
                    },
                )

            val workers =
                (1..20).map { index ->
                    async(Dispatchers.Default) {
                        if (index % 2 == 0) {
                            client.reload(
                                snapshot(
                                    llmProvider = if (index % 4 == 0) "ollama" else "google",
                                    googleApiKey = "k$index",
                                    googleModel = "m$index",
                                ),
                            )
                            "reloaded"
                        } else {
                            client.generateResponse("msg-$index")
                        }
                    }
                }

            val results = workers.awaitAll()
            assertEquals(20, results.size)
            assertTrue(results.all { it == "reloaded" || it == "ollama" || it.startsWith("google:") })
        }
}
