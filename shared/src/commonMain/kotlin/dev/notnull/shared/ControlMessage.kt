package dev.notnull.shared

import kotlinx.serialization.Serializable

/**
 * Mensagem de controle enviada pelo frontend ao servidor WebSocket da Kate.
 * Exemplo: {"type":"reload_config"}.
 */
@Serializable
data class ControlMessage(
    val type: String,
) {
    companion object {
        const val RELOAD_CONFIG = "reload_config"
        const val LIST_AUDIO_INPUTS = "list_audio_inputs"

        fun reloadConfig(): ControlMessage = ControlMessage(type = RELOAD_CONFIG)

        fun listAudioInputs(): ControlMessage = ControlMessage(type = LIST_AUDIO_INPUTS)
    }
}
