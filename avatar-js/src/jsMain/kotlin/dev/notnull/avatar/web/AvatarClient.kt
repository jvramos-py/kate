package dev.notnull.avatar.web

import dev.notnull.shared.AvatarState
import kotlinx.serialization.json.Json
import org.w3c.dom.WebSocket

/**
 * Cliente do WebSocket da Kate. Reconecta automaticamente e pede o estado
 * atual com um `ping` (o backend responde sem alterar emoção nem boca).
 */
class AvatarClient(
    private val url: String,
    private val onState: (AvatarState) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun connect() {
        val ws = WebSocket(url)

        ws.onopen = {
            JsConsole.log("[WS] conectado em $url")
            ws.send("ping")
        }

        ws.onmessage = { event ->
            val raw = event.data as? String
            if (raw != null) {
                runCatching { json.decodeFromString<AvatarState>(raw) }
                    .onSuccess(onState)
                    .onFailure { JsConsole.error("[WS] JSON inválido: $raw", it) }
            }
        }

        ws.onclose = {
            JsConsole.warn("[WS] desconectado; reconectando em 1s")
            kotlinx.browser.window.setTimeout({ connect() }, 1000)
        }

        ws.onerror = {
            JsConsole.error("[WS] erro na conexão com $url")
        }
    }
}
