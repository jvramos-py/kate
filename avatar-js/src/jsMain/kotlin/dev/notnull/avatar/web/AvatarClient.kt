package dev.notnull.avatar.web

import dev.notnull.shared.AvatarState
import kotlinx.browser.window
import kotlinx.serialization.json.Json
import org.w3c.dom.WebSocket

/**
 * Cliente do WebSocket da Kate. Reconecta automaticamente e pede o estado
 * atual com um `ping` (o backend responde sem alterar emoção nem boca).
 */
class AvatarClient(
    private var url: String,
    private val onState: (AvatarState) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var ws: WebSocket? = null
    private var reconnectTimerId: Int? = null
    private var connectionEpoch = 0

    fun connect() {
        clearReconnectTimer()
        val epoch = ++connectionEpoch
        ws?.close()

        val socket = WebSocket(url)
        ws = socket

        socket.onopen = {
            if (epoch == connectionEpoch) {
                JsConsole.log("[WS] conectado em $url")
                socket.send("ping")
            }
        }

        socket.onmessage = { event ->
            if (epoch == connectionEpoch) {
                val raw = event.data as? String
                if (raw != null) {
                    runCatching { json.decodeFromString<AvatarState>(raw) }
                        .onSuccess(onState)
                        .onFailure { JsConsole.error("[WS] JSON inválido: $raw", it) }
                }
            }
        }

        socket.onclose = {
            if (epoch == connectionEpoch) {
                ws = null
                JsConsole.warn("[WS] desconectado; reconectando em 1s")
                reconnectTimerId =
                    window.setTimeout({
                        if (epoch == connectionEpoch) {
                            connect()
                        }
                    }, 1000)
            }
        }

        socket.onerror = {
            if (epoch == connectionEpoch) {
                JsConsole.error("[WS] erro na conexão com $url")
            }
        }
    }

    fun updateUrl(newUrl: String) {
        if (newUrl == url && ws != null) {
            return
        }
        JsConsole.log("[WS] atualizando endpoint para $newUrl")
        url = newUrl
        connect()
    }

    fun disconnect() {
        connectionEpoch++
        clearReconnectTimer()
        ws?.close()
        ws = null
    }

    private fun clearReconnectTimer() {
        reconnectTimerId?.let { window.clearTimeout(it) }
        reconnectTimerId = null
    }
}
