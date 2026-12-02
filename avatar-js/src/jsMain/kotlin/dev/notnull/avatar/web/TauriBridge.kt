package dev.notnull.avatar.web

import dev.notnull.shared.KateConfig
import kotlinx.browser.window
import kotlinx.serialization.json.Json
import kotlin.js.JSON
import kotlin.js.Promise

/**
 * Wrapper tipado para a API global do Tauri v2 (`window.__TAURI__`),
 * habilitada via `"withGlobalTauri": true` no `tauri.conf.json`.
 */
object TauriBridge {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
        }

    private fun tauri(): dynamic = window.asDynamic().__TAURI__

    private fun requireCore(): dynamic {
        val tauriApi = tauri()
        val core = if (tauriApi != null) tauriApi.core else null
        return core ?: throw IllegalStateException("API global do Tauri indisponível")
    }

    private fun <T> withCore(block: (dynamic) -> Promise<T>): Promise<T> =
        try {
            block(requireCore())
        } catch (error: Throwable) {
            Promise.reject(error)
        }

    fun showContextMenu(): Promise<Unit> =
        withCore { core ->
            val promise: Promise<dynamic> = core.invoke("show_context_menu").unsafeCast<Promise<dynamic>>()
            promise.then<Unit>({})
        }

    fun resolveVrmPath(): Promise<String> =
        withCore { core ->
            core.invoke("resolve_vrm_path").unsafeCast<Promise<String>>()
        }

    fun convertFileSrc(filePath: String): String {
        val core = requireCore()
        return core.convertFileSrc(filePath) as String
    }

    fun getConfig(): Promise<KateConfig> =
        withCore { core ->
            val promise: Promise<dynamic> = core.invoke("get_config").unsafeCast<Promise<dynamic>>()
            promise.then<KateConfig>({ raw -> decodeConfig(raw) })
        }

    fun saveConfig(config: KateConfig): Promise<Unit> =
        withCore { core ->
            val args = js("({})")
            args.config = JSON.parse(json.encodeToString(KateConfig.serializer(), config))
            val promise: Promise<dynamic> = core.invoke("save_config", args).unsafeCast<Promise<dynamic>>()
            promise.then<Unit>({})
        }

    fun importVrmFile(sourcePath: String): Promise<String> =
        withCore { core ->
            val args = js("({})")
            args.sourcePath = sourcePath
            core.invoke("import_vrm_file", args).unsafeCast<Promise<String>>()
        }

    fun openVrmDialog(): Promise<String?> {
        val tauriApi = tauri()
        val dialog = if (tauriApi != null) tauriApi.dialog else null
        if (dialog == null) {
            return Promise.reject(IllegalStateException("Plugin dialog do Tauri indisponível"))
        }

        val filter = js("({})")
        filter.name = "Modelo VRM"
        filter.extensions = arrayOf("vrm")

        val options = js("({})")
        options.multiple = false
        options.directory = false
        options.title = "Escolher modelo VRM"
        options.filters = arrayOf(filter)

        val promise: Promise<dynamic> = dialog.open(options).unsafeCast<Promise<dynamic>>()
        return promise.then<String?>({ selected ->
            when {
                selected == null || jsTypeOf(selected) == "undefined" -> null
                js("Array.isArray")(selected) == true -> {
                    val items = selected.unsafeCast<Array<dynamic>>()
                    items.firstOrNull() as? String
                }
                else -> selected as? String
            }
        })
    }

    fun listenConfigUpdated(onUpdate: (KateConfig) -> Unit): Promise<dynamic> {
        val tauriApi = tauri()
        val eventApi = if (tauriApi != null) tauriApi.event else null
        if (eventApi == null) {
            return Promise.reject(IllegalStateException("API de eventos do Tauri indisponível"))
        }

        return eventApi
            .listen("config-updated") { event: dynamic ->
                val payload = if (event != null) event.payload else null
                onUpdate(decodeConfig(payload))
            }.unsafeCast<Promise<dynamic>>()
    }

    private fun decodeConfig(raw: dynamic): KateConfig {
        if (raw == null || jsTypeOf(raw) == "undefined") {
            return KateConfig()
        }
        return runCatching {
            val serialized = JSON.stringify(raw)
            json.decodeFromString(KateConfig.serializer(), serialized)
        }.getOrElse { error ->
            JsConsole.warn("[Kate] falha ao decodificar KateConfig; usando padrão", error)
            KateConfig()
        }
    }
}
