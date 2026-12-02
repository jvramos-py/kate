package dev.notnull.avatar

import dev.notnull.config.Config
import dev.notnull.llm.LlmClient
import dev.notnull.llm.ReloadableLlmClient
import dev.notnull.llm.ResponseMode
import dev.notnull.shared.AvatarState
import dev.notnull.shared.ControlMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletionStage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AvatarWebSocketServerTest {
    @TempDir
    lateinit var tempDir: Path

    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    @AfterEach
    fun resetGlobalConfig() {
        Config.reload()
    }

    @Test
    fun `ping returns AvatarState and reload_config updates Config and ReloadableLlmClient`() =
        runBlocking {
            val dotenvPath = tempDir.resolve(".env")
            val configPath = tempDir.resolve("config.json")
            Files.writeString(
                configPath,
                """
                {
                  "llmProvider": "ollama",
                  "ollamaModel": "kate-initial"
                }
                """.trimIndent(),
            )
            Config.reload(env = { null }, dotenvPath = dotenvPath, configPath = configPath)

            val fakeOllama =
                object : LlmClient {
                    override suspend fun generateResponse(
                        prompt: String,
                        context: String?,
                        knowledgeContext: String?,
                        mode: ResponseMode,
                    ): String = "ollama:${Config.ollamaModel}"
                }
            val llm =
                ReloadableLlmClient(
                    ollamaClient = fakeOllama,
                    googleClientFactory = { apiKey, model ->
                        object : LlmClient {
                            override suspend fun generateResponse(
                                prompt: String,
                                context: String?,
                                knowledgeContext: String?,
                                mode: ResponseMode,
                            ): String = "google:$apiKey:$model"
                        }
                    },
                )
            assertEquals("ollama:kate-initial", llm.generateResponse("hi"))

            val port = findFreePort()
            val server =
                AvatarWebSocketServer(
                    host = "127.0.0.1",
                    port = port,
                    onReloadConfig = {
                        val snapshot = Config.reload(env = { null }, dotenvPath = dotenvPath, configPath = configPath)
                        val active = llm.reload(snapshot)
                        ReloadConfigResult(
                            provider = active.activeProvider,
                            fallbackEnabled = active.fallbackEnabled,
                            googleModel = active.googleModel,
                            ollamaModel = active.ollamaModel,
                        )
                    },
                    onListAudioInputs = { listOf("Default Mic", "USB Headset Mic") },
                )

            server.start()
            val httpClient = HttpClient.newHttpClient()
            val avatarMessages = Channel<String>(Channel.UNLIMITED)
            val settingsMessages = Channel<String>(Channel.UNLIMITED)
            var avatarSocket: WebSocket? = null
            var settingsSocket: WebSocket? = null

            try {
                avatarSocket = connectWithRetry(httpClient, URI.create("ws://127.0.0.1:$port/"), avatarMessages)
                avatarSocket.sendText("ping", true).join()
                val pingResponse = withTimeout(5_000) { avatarMessages.receive() }
                val avatarState = json.decodeFromString<AvatarState>(pingResponse)
                assertEquals("neutral", avatarState.emotion)
                assertEquals(0f, avatarState.mouthOpen)

                // Update config.json on disk to Google provider with new key and models
                Files.writeString(
                    configPath,
                    """
                    {
                      "llmProvider": "google",
                      "googleApiKey": "reloaded-key",
                      "googleModel": "gemini-reloaded",
                      "ollamaModel": "kate-reloaded"
                    }
                    """.trimIndent(),
                )

                settingsSocket = connectWithRetry(httpClient, URI.create("ws://127.0.0.1:$port/"), settingsMessages)
                val reloadPayload = json.encodeToString(ControlMessage.reloadConfig())
                settingsSocket.sendText(reloadPayload, true).join()

                val reloadReplyRaw = withTimeout(5_000) { settingsMessages.receive() }
                val reloadReply = json.decodeFromString<ConfigReloadedResponse>(reloadReplyRaw)
                assertEquals(AvatarWebSocketServer.TYPE_CONFIG_RELOADED, reloadReply.type)
                assertEquals("google", reloadReply.provider)
                assertTrue(reloadReply.fallbackEnabled)
                assertEquals("gemini-reloaded", reloadReply.googleModel)
                assertEquals("kate-reloaded", reloadReply.ollamaModel)

                // Verify active LLM client switched without restarting JVM
                assertEquals("google:reloaded-key:gemini-reloaded", llm.generateResponse("hi"))

                // Verify control response was NOT broadcast to the avatar session
                delay(100)
                assertNull(avatarMessages.tryReceive().getOrNull())

                // Switch back to Ollama via reload_config
                Files.writeString(
                    configPath,
                    """
                    {
                      "llmProvider": "ollama",
                      "ollamaModel": "kate-final"
                    }
                    """.trimIndent(),
                )
                settingsSocket.sendText(reloadPayload, true).join()
                val secondReply = json.decodeFromString<ConfigReloadedResponse>(withTimeout(5_000) { settingsMessages.receive() })
                assertEquals("ollama", secondReply.provider)
                assertFalse(secondReply.fallbackEnabled)
                assertEquals("kate-final", secondReply.ollamaModel)
                assertEquals("ollama:kate-final", llm.generateResponse("hi"))

                // Verify list_audio_inputs returns devices only to the requesting session
                val listInputsPayload = json.encodeToString(ControlMessage.listAudioInputs())
                settingsSocket.sendText(listInputsPayload, true).join()
                val audioInputsReply =
                    json.decodeFromString<AudioInputsResponse>(withTimeout(5_000) { settingsMessages.receive() })
                assertEquals(AvatarWebSocketServer.TYPE_AUDIO_INPUTS, audioInputsReply.type)
                assertEquals(listOf("Default Mic", "USB Headset Mic"), audioInputsReply.devices)

                delay(100)
                assertNull(avatarMessages.tryReceive().getOrNull())
            } finally {
                runCatching { avatarSocket?.sendClose(WebSocket.NORMAL_CLOSURE, "done")?.join() }
                runCatching { settingsSocket?.sendClose(WebSocket.NORMAL_CLOSURE, "done")?.join() }
                server.stop()
                llm.close()
            }
        }

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    private suspend fun connectWithRetry(
        httpClient: HttpClient,
        uri: URI,
        inbox: Channel<String>,
    ): WebSocket {
        val listener =
            object : WebSocket.Listener {
                private val buffer = StringBuilder()

                override fun onOpen(webSocket: WebSocket) {
                    webSocket.request(1)
                }

                override fun onText(
                    webSocket: WebSocket,
                    data: CharSequence,
                    last: Boolean,
                ): CompletionStage<*>? {
                    buffer.append(data)
                    if (last) {
                        inbox.trySend(buffer.toString())
                        buffer.setLength(0)
                    }
                    webSocket.request(1)
                    return null
                }
            }

        var lastError: Throwable? = null
        repeat(40) {
            val attempt =
                runCatching {
                    httpClient.newWebSocketBuilder().buildAsync(uri, listener).join()
                }
            if (attempt.isSuccess) return attempt.getOrThrow()
            lastError = attempt.exceptionOrNull()
            delay(50)
        }
        error("Não foi possível conectar ao WebSocket $uri: ${lastError?.message}")
    }
}
