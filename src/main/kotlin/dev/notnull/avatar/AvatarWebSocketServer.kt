package dev.notnull.avatar

import dev.notnull.KateLog
import dev.notnull.audio.LocalMicrophone
import dev.notnull.config.Config
import dev.notnull.shared.AvatarState
import dev.notnull.shared.ControlMessage
import dev.notnull.shared.EmotionTags
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

data class ReloadConfigResult(
    val provider: String,
    val fallbackEnabled: Boolean = false,
    val googleModel: String = Config.googleModel,
    val ollamaModel: String = Config.ollamaModel,
)

@Serializable
data class ConfigReloadedResponse(
    val type: String = AvatarWebSocketServer.TYPE_CONFIG_RELOADED,
    val provider: String,
    val fallbackEnabled: Boolean,
    val googleModel: String,
    val ollamaModel: String,
)

@Serializable
data class AudioInputsResponse(
    val type: String = AvatarWebSocketServer.TYPE_AUDIO_INPUTS,
    val devices: List<String>,
)

@Serializable
private data class ConfigReloadErrorResponse(
    val type: String = AvatarWebSocketServer.TYPE_CONFIG_RELOAD_ERROR,
    val message: String,
)

/**
 * Servidor WebSocket consumido pelo avatar 3D (Tauri / Godot).
 * Envia estados JSON (`{"emotion":"happy","mouth_open":0.75}`) e aceita comandos
 * de controle como `"ping"`, `{"type":"reload_config"}` e `{"type":"list_audio_inputs"}`.
 */
class AvatarWebSocketServer(
    private val host: String = Config.desktopWebSocketHost,
    private val port: Int = Config.desktopWebSocketPort,
    private val onReloadConfig: suspend () -> ReloadConfigResult = {
        val snapshot = Config.reload()
        ReloadConfigResult(
            provider = snapshot.llmProvider,
            fallbackEnabled = snapshot.llmProvider in setOf("google", "gemini") && !snapshot.googleApiKey.isNullOrBlank(),
            googleModel = snapshot.googleModel,
            ollamaModel = snapshot.ollamaModel,
        )
    },
    private val onListAudioInputs: () -> List<String> = { LocalMicrophone.listInputDevices() },
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val sessions = ConcurrentHashMap.newKeySet<WebSocketSession>()
    private val reloadMutex = Mutex()
    private var server: EmbeddedServer<*, *>? = null
    private var lastEmotion: String = EmotionTags.DEFAULT

    fun start() {
        server =
            embeddedServer(CIO, host = host, port = port) {
                install(WebSockets)
                routing {
                    webSocket("/") {
                        sessions.add(this)
                        KateLog.debug { "🟢 [WS] Avatar conectado: $host:$port (${sessions.size} conexão(ões))" }
                        try {
                            for (frame in incoming) {
                                if (frame is Frame.Text) {
                                    val text = frame.readText().trim()
                                    if (text.equals("ping", ignoreCase = true)) {
                                        sendState(lastEmotion, 0f)
                                    } else {
                                        when (parseControlType(text)) {
                                            ControlMessage.RELOAD_CONFIG -> handleReloadConfig(this)
                                            ControlMessage.LIST_AUDIO_INPUTS -> handleListAudioInputs(this)
                                        }
                                    }
                                }
                            }
                        } finally {
                            sessions.remove(this)
                            KateLog.debug { "[WS] Avatar desconectado (${sessions.size} conexão(ões))" }
                        }
                    }
                }
            }.start(wait = false)
        KateLog.debug { "🚀 [WS] Servidor WebSocket ouvindo em ws://$host:$port" }
    }

    fun stop() {
        server?.stop(gracePeriodMillis = 500, timeoutMillis = 1000)
        sessions.clear()
        server = null
        KateLog.debug { "🛑 [WS] Servidor WebSocket encerrado" }
    }

    suspend fun send(
        emotion: String,
        mouthOpen: Float,
    ) {
        lastEmotion = emotion
        sendState(emotion, mouthOpen)
    }

    suspend fun sendState(
        emotion: String,
        mouthOpen: Float,
    ) {
        val state = AvatarState(emotion = emotion, mouthOpen = mouthOpen.coerceIn(0f, 1f))
        val payload = json.encodeToString(state)
        sessions.forEach { session ->
            runCatching { session.send(payload) }.onFailure { sessions.remove(session) }
        }
    }

    private fun parseControlType(text: String): String? {
        if (!text.startsWith("{")) return null
        return runCatching { json.decodeFromString<ControlMessage>(text) }.getOrNull()?.type
    }

    private suspend fun handleListAudioInputs(session: WebSocketSession) {
        val devices = runCatching { onListAudioInputs() }.getOrDefault(emptyList())
        val payload = json.encodeToString(AudioInputsResponse(devices = devices))
        runCatching { session.send(payload) }
    }

    private suspend fun handleReloadConfig(session: WebSocketSession) {
        try {
            val result = reloadMutex.withLock { onReloadConfig() }
            KateLog.info {
                "🔄 [WS] Configuração recarregada | provider=${result.provider} | " +
                    "fallback=${result.fallbackEnabled} | googleModel=${result.googleModel} | " +
                    "ollamaModel=${result.ollamaModel}"
            }
            val payload =
                json.encodeToString(
                    ConfigReloadedResponse(
                        provider = result.provider,
                        fallbackEnabled = result.fallbackEnabled,
                        googleModel = result.googleModel,
                        ollamaModel = result.ollamaModel,
                    ),
                )
            runCatching { session.send(payload) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KateLog.error(e) { "❌ [WS] Falha ao recarregar configuração: ${e.message}" }
            val payload =
                json.encodeToString(
                    ConfigReloadErrorResponse(
                        message = e.message ?: "Erro ao recarregar configuração",
                    ),
                )
            runCatching { session.send(payload) }
        }
    }

    companion object {
        const val TYPE_CONFIG_RELOADED = "config_reloaded"
        const val TYPE_CONFIG_RELOAD_ERROR = "config_reload_error"
        const val TYPE_AUDIO_INPUTS = "audio_inputs"
    }
}
