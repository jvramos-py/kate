package dev.notnull.avatar

import dev.notnull.KateLog
import dev.notnull.config.Config
import dev.notnull.shared.AvatarState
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
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * Servidor WebSocket consumido pelo avatar 3D (Tauri / Godot).
 * Cada mensagem enviada é um JSON: {"emotion":"happy","mouth_open":0.75}.
 */
class AvatarWebSocketServer(
    private val host: String = Config.desktopWebSocketHost,
    private val port: Int = Config.desktopWebSocketPort,
) {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val sessions = ConcurrentHashMap.newKeySet<WebSocketSession>()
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
                                if (frame is Frame.Text && frame.readText().equals("ping", ignoreCase = true)) {
                                    sendState(lastEmotion, 0f)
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
}
