package dev.notnull.shared

import kotlinx.serialization.Serializable

/**
 * Configuração persistida em `appDataDir()/config.json` e espelhada
 * com a struct `KateConfig` (`#[serde(rename_all = "camelCase")]`) do Tauri.
 */
@Serializable
data class KateConfig(
    val llmProvider: String = DEFAULT_LLM_PROVIDER,
    val googleApiKey: String = "",
    val googleModel: String = DEFAULT_GOOGLE_MODEL,
    val ollamaModel: String = DEFAULT_OLLAMA_MODEL,
    val wsHost: String = DEFAULT_WS_HOST,
    val wsPort: Int = DEFAULT_WS_PORT,
    val customVrmPath: String? = null,
    val expressionStrength: Double = DEFAULT_EXPRESSION_STRENGTH,
    val audioInputDevice: String? = null,
) {
    companion object {
        const val PROVIDER_GOOGLE = "google"
        const val PROVIDER_OLLAMA = "ollama"
        const val DEFAULT_LLM_PROVIDER = PROVIDER_GOOGLE
        const val DEFAULT_GOOGLE_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_OLLAMA_MODEL = "kate"
        const val DEFAULT_WS_HOST = "localhost"
        const val DEFAULT_WS_PORT = 8765
        const val DEFAULT_EXPRESSION_STRENGTH = 0.65
    }
}
