package dev.notnull.avatar

import dev.notnull.config.Config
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * Servidor WebSocket consumido pelo avatar 3D (Godot).
 * Cada mensagem enviada é um JSON: {"emotion":"happy","mouth_open":0.75}.
 */
class AvatarWebSocketServer(
    private val host: String = Config.desktopWebSocketHost,
    private val port: Int = Config.desktopWebSocketPort,
) {
    private val sessions = ConcurrentHashMap.newKeySet<WebSocketSession>()
    private var server: EmbeddedServer<*, *>? = null
    private var lastEmotion: String = "neutral"

    fun start() {
        server =
            embeddedServer(CIO, host = host, port = port) {
                install(WebSockets)
                routing {
                    webSocket("/") {
                        sessions.add(this)
                        println("🟢 [WS] Avatar conectado: $host:$port (${sessions.size} conexão(ões))")
                        try {
                            for (frame in incoming) {
                                if (frame is Frame.Text && frame.readText().equals("ping", ignoreCase = true)) {
                                    sendState(lastEmotion, 0f)
                                }
                            }
                        } finally {
                            sessions.remove(this)
                            println("[WS] Avatar desconectado (${sessions.size} conexão(ões))")
                        }
                    }
                }
            }.start(wait = false)
        println("🚀 [WS] Servidor WebSocket ouvindo em ws://$host:$port")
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
        val payload =
            buildJsonObject {
                put("emotion", emotion)
                put("mouth_open", mouthOpen.coerceIn(0f, 1f).toDouble())
            }.toString()
        sessions.forEach { session ->
            runCatching { session.send(payload) }.onFailure { sessions.remove(session) }
        }
    }

}
