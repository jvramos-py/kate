package dev.notnull.llm

import dev.notnull.KateLog
import dev.notnull.config.Config
import dev.notnull.config.ConfigSnapshot
import java.util.concurrent.atomic.AtomicReference

data class ActiveLlmConfig(
    val requestedProvider: String,
    val activeProvider: String,
    val fallbackEnabled: Boolean,
    val googleModel: String,
    val ollamaModel: String,
    val hasGoogleApiKey: Boolean,
)

/**
 * Cliente LLM com recarregamento dinâmico e seguro entre threads/coroutines.
 * Alterna provedor (`google` com fallback Ollama vs `ollama`), API Key e modelos sem reiniciar a JVM.
 */
class ReloadableLlmClient(
    private val ollamaClient: LlmClient,
    private val configProvider: () -> ConfigSnapshot = Config::current,
    private val googleClientFactory: ((apiKey: String, model: String) -> LlmClient)? = null,
) : LlmClient {
    private val sharedGoogleHttpClient = lazy { GoogleAiClient.createHttpClient() }
    private val reloadLock = Any()
    private val state = AtomicReference(buildState(configProvider()))

    private data class State(
        val delegate: LlmClient,
        val info: ActiveLlmConfig,
    )

    override suspend fun generateResponse(
        prompt: String,
        context: String?,
        knowledgeContext: String?,
        mode: ResponseMode,
    ): String =
        state.get().delegate.generateResponse(
            prompt = prompt,
            context = context,
            knowledgeContext = knowledgeContext,
            mode = mode,
        )

    fun currentConfig(): ActiveLlmConfig = state.get().info

    fun reload(snapshot: ConfigSnapshot = configProvider()): ActiveLlmConfig =
        synchronized(reloadLock) {
            val next = buildState(snapshot)
            state.set(next)
            next.info
        }

    fun close() {
        if (sharedGoogleHttpClient.isInitialized()) {
            sharedGoogleHttpClient.value.close()
        }
    }

    private fun buildState(snapshot: ConfigSnapshot): State {
        val requested = snapshot.llmProvider.trim().lowercase()
        val apiKey = snapshot.googleApiKey?.trim()?.takeIf { it.isNotEmpty() }

        return if (requested == "google" || requested == "gemini") {
            if (apiKey != null) {
                val googleClient =
                    googleClientFactory?.invoke(apiKey, snapshot.googleModel)
                        ?: GoogleAiClient(
                            apiKey = apiKey,
                            model = snapshot.googleModel,
                            client = sharedGoogleHttpClient.value,
                        )
                State(
                    delegate = FallbackLlmClient(googleClient, ollamaClient),
                    info =
                        ActiveLlmConfig(
                            requestedProvider = requested,
                            activeProvider = "google",
                            fallbackEnabled = true,
                            googleModel = snapshot.googleModel,
                            ollamaModel = snapshot.ollamaModel,
                            hasGoogleApiKey = true,
                        ),
                )
            } else {
                KateLog.warn {
                    "⚠️ [LLM] Provedor '$requested' selecionado, mas GOOGLE_API_KEY não está definida; " +
                        "usando 'ollama' (${snapshot.ollamaModel})."
                }
                State(
                    delegate = ollamaClient,
                    info =
                        ActiveLlmConfig(
                            requestedProvider = requested,
                            activeProvider = "ollama",
                            fallbackEnabled = false,
                            googleModel = snapshot.googleModel,
                            ollamaModel = snapshot.ollamaModel,
                            hasGoogleApiKey = false,
                        ),
                )
            }
        } else {
            State(
                delegate = ollamaClient,
                info =
                    ActiveLlmConfig(
                        requestedProvider = requested,
                        activeProvider = "ollama",
                        fallbackEnabled = false,
                        googleModel = snapshot.googleModel,
                        ollamaModel = snapshot.ollamaModel,
                        hasGoogleApiKey = apiKey != null,
                    ),
            )
        }
    }
}
