package dev.notnull.avatar.web

import dev.notnull.shared.ControlMessage
import dev.notnull.shared.KateConfig
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLDivElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLFormElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLLabelElement
import org.w3c.dom.HTMLOptionElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.HTMLSpanElement
import org.w3c.dom.HTMLStyleElement
import org.w3c.dom.WebSocket
import kotlin.math.roundToInt

private val controlJson =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

@Serializable
private data class AudioInputsPayload(
    val type: String = "",
    val devices: List<String> = emptyList(),
)

/**
 * Tela de configurações da Kate (`?view=settings`), em tema escuro,
 * persistindo alterações em `config.json` via Tauri e notificando o backend.
 */
fun renderSettingsView() {
    document.getElementById("drag")?.remove()
    document.getElementById("status")?.remove()
    document.title = "Kate — Configurações"

    injectSettingsStyles()

    val appRoot = document.getElementById("app") as? HTMLElement ?: return
    appRoot.innerHTML = ""

    val container = el<HTMLDivElement>("div") { className = "settings-container" }
    val header =
        el<HTMLElement>("header") {
            className = "settings-header"
            appendChild(el<HTMLElement>("h1") { textContent = "Configurações da Kate" })
            appendChild(
                el<HTMLElement>("p") {
                    textContent = "Ajuste o provedor de IA, o modelo 3D e a intensidade das expressões."
                },
            )
        }
    container.appendChild(header)

    val form = el<HTMLFormElement>("form") { className = "settings-form" }

    val providerSelect =
        el<HTMLSelectElement>("select") {
            id = "llm-provider"
            appendChild(
                el<HTMLOptionElement>("option") {
                    value = KateConfig.PROVIDER_GOOGLE
                    textContent = "Google AI Studio + Fallback Ollama"
                },
            )
            appendChild(
                el<HTMLOptionElement>("option") {
                    value = KateConfig.PROVIDER_OLLAMA
                    textContent = "Somente Ollama Local"
                },
            )
        }
    form.appendChild(formField("Provedor de IA", "llm-provider", providerSelect))

    val apiKeyInput =
        el<HTMLInputElement>("input") {
            id = "google-api-key"
            type = "password"
            placeholder = "AIza..."
            autocomplete = "off"
        }
    val toggleKeyButton =
        el<HTMLButtonElement>("button") {
            type = "button"
            className = "btn btn-secondary btn-compact"
            textContent = "Mostrar"
        }
    toggleKeyButton.onclick = {
        val show = apiKeyInput.type == "password"
        apiKeyInput.type = if (show) "text" else "password"
        toggleKeyButton.textContent = if (show) "Ocultar" else "Mostrar"
    }
    val apiKeyRow =
        el<HTMLDivElement>("div") {
            className = "input-row"
            appendChild(apiKeyInput)
            appendChild(toggleKeyButton)
        }
    form.appendChild(formField("Google API Key", "google-api-key", apiKeyRow))

    val googleModelInput =
        el<HTMLInputElement>("input") {
            id = "google-model"
            type = "text"
            placeholder = KateConfig.DEFAULT_GOOGLE_MODEL
        }
    form.appendChild(formField("Modelo Gemini", "google-model", googleModelInput))

    val ollamaModelInput =
        el<HTMLInputElement>("input") {
            id = "ollama-model"
            type = "text"
            placeholder = KateConfig.DEFAULT_OLLAMA_MODEL
        }
    form.appendChild(formField("Modelo Ollama", "ollama-model", ollamaModelInput))

    val audioInputSelect =
        el<HTMLSelectElement>("select") {
            id = "audio-input"
        }
    val refreshAudioButton =
        el<HTMLButtonElement>("button") {
            type = "button"
            className = "btn btn-secondary btn-compact"
            textContent = "Atualizar"
        }
    val audioInputRow =
        el<HTMLDivElement>("div") {
            className = "input-row"
            appendChild(audioInputSelect)
            appendChild(refreshAudioButton)
        }
    form.appendChild(formField("Entrada de Áudio (Microfone)", "audio-input", audioInputRow))

    val vrmPathInput =
        el<HTMLInputElement>("input") {
            id = "vrm-path"
            type = "text"
            readOnly = true
            value = "Padrão (default.vrm)"
        }
    val chooseVrmButton =
        el<HTMLButtonElement>("button") {
            type = "button"
            className = "btn btn-secondary"
            textContent = "Escolher .vrm..."
        }
    val resetVrmButton =
        el<HTMLButtonElement>("button") {
            type = "button"
            className = "btn btn-secondary"
            textContent = "Restaurar Padrão"
        }
    val vrmButtons =
        el<HTMLDivElement>("div") {
            className = "button-row"
            appendChild(chooseVrmButton)
            appendChild(resetVrmButton)
        }
    val vrmGroup =
        el<HTMLDivElement>("div") {
            className = "vrm-group"
            appendChild(vrmPathInput)
            appendChild(vrmButtons)
        }
    form.appendChild(formField("Avatar 3D (.vrm)", "vrm-path", vrmGroup))

    val strengthValueLabel =
        el<HTMLSpanElement>("span") {
            className = "range-value"
            textContent = formatStrength(KateConfig.DEFAULT_EXPRESSION_STRENGTH)
        }
    val strengthInput =
        el<HTMLInputElement>("input") {
            id = "expression-strength"
            type = "range"
            min = "0.1"
            max = "1.0"
            step = "0.05"
            value = KateConfig.DEFAULT_EXPRESSION_STRENGTH.toString()
        }
    strengthInput.addEventListener("input", { _ ->
        val parsed = strengthInput.value.toDoubleOrNull() ?: KateConfig.DEFAULT_EXPRESSION_STRENGTH
        strengthValueLabel.textContent = formatStrength(parsed)
    })
    val strengthHeader =
        el<HTMLDivElement>("div") {
            className = "label-row"
            appendChild(
                el<HTMLLabelElement>("label") {
                    htmlFor = "expression-strength"
                    textContent = "Intensidade das Expressões"
                },
            )
            appendChild(strengthValueLabel)
        }
    val strengthField =
        el<HTMLDivElement>("div") {
            className = "field"
            appendChild(strengthHeader)
            appendChild(strengthInput)
        }
    form.appendChild(strengthField)

    val feedbackBanner = el<HTMLDivElement>("div") { className = "feedback hidden" }
    form.appendChild(feedbackBanner)

    val saveButton =
        el<HTMLButtonElement>("button") {
            type = "submit"
            className = "btn btn-primary"
            textContent = "Salvar e Aplicar"
        }
    form.appendChild(
        el<HTMLDivElement>("div") {
            className = "actions"
            appendChild(saveButton)
        },
    )

    container.appendChild(form)
    appRoot.appendChild(container)

    var currentConfig = KateConfig()
    var selectedCustomVrmPath: String? = null

    fun setFeedback(
        message: String,
        isError: Boolean = false,
    ) {
        feedbackBanner.textContent = message
        feedbackBanner.className = if (isError) "feedback error" else "feedback success"
    }

    fun updateVrmDisplay(path: String?) {
        selectedCustomVrmPath = path?.takeIf { it.isNotBlank() }
        val active = selectedCustomVrmPath
        if (active == null) {
            vrmPathInput.value = "Padrão (default.vrm)"
            vrmPathInput.title = "resources/default.vrm"
        } else {
            vrmPathInput.value = active
            vrmPathInput.title = active
        }
    }

    fun renderAudioInputOptions(
        devices: List<String>,
        selectedDevice: String?,
    ) {
        val selected = selectedDevice?.trim()?.takeIf { it.isNotEmpty() }
        audioInputSelect.innerHTML = ""
        audioInputSelect.appendChild(
            el<HTMLOptionElement>("option") {
                value = ""
                textContent = "Padrão do sistema"
            },
        )
        for (device in devices) {
            audioInputSelect.appendChild(
                el<HTMLOptionElement>("option") {
                    value = device
                    textContent = device
                },
            )
        }
        if (selected != null && selected !in devices) {
            audioInputSelect.appendChild(
                el<HTMLOptionElement>("option") {
                    value = selected
                    textContent = "$selected (indisponível)"
                },
            )
        }
        audioInputSelect.value = selected ?: ""
    }

    fun loadAudioInputs(
        host: String,
        port: Int,
        selectedDevice: String?,
        showFeedbackOnError: Boolean = false,
    ) {
        refreshAudioButton.disabled = true
        fetchAudioInputs(
            host = host,
            port = port,
            onSuccess = { devices ->
                val activeChoice = audioInputSelect.value.trim().ifEmpty { selectedDevice }
                renderAudioInputOptions(devices, activeChoice)
                refreshAudioButton.disabled = false
                if (showFeedbackOnError) {
                    setFeedback("${devices.size} dispositivo(s) de entrada encontrado(s).")
                }
            },
            onError = {
                refreshAudioButton.disabled = false
                if (showFeedbackOnError) {
                    setFeedback("Não foi possível consultar os microfones (backend offline).", isError = true)
                }
            },
        )
    }

    fun populateForm(config: KateConfig) {
        currentConfig = config
        providerSelect.value =
            if (config.llmProvider == KateConfig.PROVIDER_OLLAMA) {
                KateConfig.PROVIDER_OLLAMA
            } else {
                KateConfig.PROVIDER_GOOGLE
            }
        apiKeyInput.value = config.googleApiKey
        googleModelInput.value = config.googleModel
        ollamaModelInput.value = config.ollamaModel
        renderAudioInputOptions(emptyList(), config.audioInputDevice)
        loadAudioInputs(config.wsHost, config.wsPort, config.audioInputDevice)
        updateVrmDisplay(config.customVrmPath)

        val clampedStrength = config.expressionStrength.coerceIn(0.1, 1.0)
        strengthInput.value = clampedStrength.toString()
        strengthValueLabel.textContent = formatStrength(clampedStrength)
    }

    refreshAudioButton.onclick = {
        val currentSelection = audioInputSelect.value.trim().ifEmpty { null }
        loadAudioInputs(
            host = currentConfig.wsHost,
            port = currentConfig.wsPort,
            selectedDevice = currentSelection,
            showFeedbackOnError = true,
        )
    }

    chooseVrmButton.onclick = {
        chooseVrmButton.disabled = true
        TauriBridge
            .openVrmDialog()
            .then { chosenPath ->
                if (chosenPath != null) {
                    TauriBridge.importVrmFile(chosenPath).then({ importedPath ->
                        updateVrmDisplay(importedPath)
                        setFeedback("Modelo VRM importado. Clique em \"Salvar e Aplicar\" para ativar.")
                        chooseVrmButton.disabled = false
                    }, { error ->
                        JsConsole.error("[Settings] falha ao importar VRM", error)
                        setFeedback("Falha ao importar arquivo .vrm: ${error.message ?: error}", isError = true)
                        chooseVrmButton.disabled = false
                    })
                } else {
                    chooseVrmButton.disabled = false
                }
            }.catch { error ->
                JsConsole.error("[Settings] falha ao abrir seletor VRM", error)
                setFeedback("Não foi possível abrir o seletor de arquivos.", isError = true)
                chooseVrmButton.disabled = false
            }
    }

    resetVrmButton.onclick = {
        updateVrmDisplay(null)
        setFeedback("Avatar padrão restaurado. Clique em \"Salvar e Aplicar\" para confirmar.")
    }

    form.addEventListener("submit", { event ->
        event.preventDefault()
        saveButton.disabled = true

        val updatedConfig =
            currentConfig.copy(
                llmProvider = providerSelect.value,
                googleApiKey = apiKeyInput.value.trim(),
                googleModel = googleModelInput.value.trim().ifEmpty { KateConfig.DEFAULT_GOOGLE_MODEL },
                ollamaModel = ollamaModelInput.value.trim().ifEmpty { KateConfig.DEFAULT_OLLAMA_MODEL },
                customVrmPath = selectedCustomVrmPath,
                expressionStrength =
                    (strengthInput.value.toDoubleOrNull() ?: KateConfig.DEFAULT_EXPRESSION_STRENGTH)
                        .coerceIn(0.1, 1.0),
                audioInputDevice = audioInputSelect.value.trim().ifEmpty { null },
            )

        TauriBridge.saveConfig(updatedConfig).then({
            currentConfig = updatedConfig
            notifyBackendReload(updatedConfig.wsHost, updatedConfig.wsPort)
            setFeedback("Configurações salvas e aplicadas!")
            saveButton.disabled = false
        }, { error ->
            JsConsole.error("[Settings] falha ao salvar config", error)
            setFeedback("Erro ao salvar configurações: ${error.message ?: error}", isError = true)
            saveButton.disabled = false
        })
    })

    TauriBridge.getConfig().then({ config ->
        populateForm(config)
    }, { error ->
        JsConsole.error("[Settings] falha ao carregar config", error)
        populateForm(KateConfig())
        setFeedback("Não foi possível ler config.json; exibindo valores padrão.", isError = true)
    })
}

private fun fetchAudioInputs(
    host: String,
    port: Int,
    onSuccess: (List<String>) -> Unit,
    onError: () -> Unit,
) {
    var settled = false
    runCatching {
        val socket = WebSocket("ws://$host:$port")
        var timeoutId: Int? = null

        fun clearTimer() {
            timeoutId?.let { window.clearTimeout(it) }
            timeoutId = null
        }

        fun failOnce() {
            clearTimer()
            if (!settled) {
                settled = true
                onError()
            }
        }

        timeoutId =
            window.setTimeout({
                runCatching { socket.close() }
                failOnce()
            }, 2500)

        socket.onopen = {
            runCatching {
                val payload = controlJson.encodeToString(ControlMessage.serializer(), ControlMessage.listAudioInputs())
                socket.send(payload)
            }.onFailure { failOnce() }
        }

        socket.onmessage = { event ->
            val raw = event.data as? String
            if (raw != null) {
                val parsed = runCatching { controlJson.decodeFromString<AudioInputsPayload>(raw) }.getOrNull()
                if (parsed != null && parsed.type == "audio_inputs") {
                    clearTimer()
                    if (!settled) {
                        settled = true
                        onSuccess(parsed.devices)
                    }
                    runCatching { socket.close() }
                }
            }
        }

        socket.onerror = { failOnce() }
        socket.onclose = { failOnce() }
    }.onFailure {
        if (!settled) {
            settled = true
            onError()
        }
    }
}

private fun notifyBackendReload(
    host: String,
    port: Int,
) {
    runCatching {
        val socket = WebSocket("ws://$host:$port")
        var timeoutId: Int? = null

        fun clearTimer() {
            timeoutId?.let { window.clearTimeout(it) }
            timeoutId = null
        }

        timeoutId =
            window.setTimeout({
                runCatching { socket.close() }
            }, 2000)

        socket.onopen = {
            runCatching {
                val payload = controlJson.encodeToString(ControlMessage.serializer(), ControlMessage.reloadConfig())
                socket.send(payload)
            }
            window.setTimeout({
                clearTimer()
                runCatching { socket.close() }
            }, 150)
        }
        socket.onerror = { clearTimer() }
        socket.onclose = { clearTimer() }
    }
}

private fun formatStrength(value: Double): String {
    val rounded = (value * 100.0).roundToInt() / 100.0
    return rounded.asDynamic().toFixed(2) as String
}

private fun formField(
    labelText: String,
    forId: String,
    content: HTMLElement,
): HTMLDivElement =
    el("div") {
        className = "field"
        appendChild(
            el<HTMLLabelElement>("label") {
                htmlFor = forId
                textContent = labelText
            },
        )
        appendChild(content)
    }

private inline fun <T : HTMLElement> el(
    tagName: String,
    block: T.() -> Unit = {},
): T {
    @Suppress("UNCHECKED_CAST")
    val element = document.createElement(tagName) as T
    element.block()
    return element
}

private fun injectSettingsStyles() {
    if (document.getElementById("kate-settings-styles") != null) return

    val style =
        el<HTMLStyleElement>("style") {
            id = "kate-settings-styles"
            textContent =
                """
                * { box-sizing: border-box; }
                html, body {
                  background: #18181b;
                  color: #f4f4f5;
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                  font-size: 13px;
                  overflow-y: auto;
                }
                #app {
                  min-height: 100%;
                  padding: 16px 18px 20px;
                }
                .settings-container {
                  max-width: 440px;
                  margin: 0 auto;
                }
                .settings-header {
                  margin-bottom: 14px;
                }
                .settings-header h1 {
                  margin: 0 0 4px;
                  font-size: 17px;
                  font-weight: 600;
                  color: #fafafa;
                }
                .settings-header p {
                  margin: 0;
                  font-size: 12px;
                  color: #a1a1aa;
                }
                .settings-form {
                  display: flex;
                  flex-direction: column;
                  gap: 11px;
                }
                .field {
                  display: flex;
                  flex-direction: column;
                  gap: 5px;
                }
                .field label {
                  font-size: 12px;
                  font-weight: 500;
                  color: #d4d4d8;
                }
                .label-row {
                  display: flex;
                  justify-content: space-between;
                  align-items: center;
                }
                .range-value {
                  font-variant-numeric: tabular-nums;
                  font-size: 12px;
                  font-weight: 600;
                  color: #818cf8;
                }
                input[type="text"],
                input[type="password"],
                select {
                  width: 100%;
                  padding: 8px 10px;
                  border-radius: 6px;
                  border: 1px solid #3f3f46;
                  background: #27272a;
                  color: #f4f4f5;
                  font-size: 13px;
                  outline: none;
                }
                input[type="text"]:focus,
                input[type="password"]:focus,
                select:focus {
                  border-color: #6366f1;
                }
                input[readonly] {
                  color: #a1a1aa;
                  cursor: default;
                }
                input[type="range"] {
                  width: 100%;
                  accent-color: #6366f1;
                  cursor: pointer;
                }
                .input-row,
                .button-row {
                  display: flex;
                  gap: 8px;
                }
                .input-row input,
                .input-row select {
                  flex: 1;
                  min-width: 0;
                }
                .vrm-group {
                  display: flex;
                  flex-direction: column;
                  gap: 6px;
                }
                .button-row .btn {
                  flex: 1;
                }
                .btn {
                  padding: 8px 12px;
                  border-radius: 6px;
                  border: 1px solid transparent;
                  font-size: 12px;
                  font-weight: 600;
                  cursor: pointer;
                  transition: opacity 0.15s ease, background 0.15s ease;
                }
                .btn:disabled {
                  opacity: 0.6;
                  cursor: not-allowed;
                }
                .btn-compact {
                  white-space: nowrap;
                  padding: 8px 10px;
                }
                .btn-primary {
                  width: 100%;
                  padding: 10px 14px;
                  font-size: 13px;
                  background: #6366f1;
                  color: #ffffff;
                }
                .btn-primary:hover:not(:disabled) {
                  background: #4f46e5;
                }
                .btn-secondary {
                  background: #27272a;
                  border-color: #3f3f46;
                  color: #e4e4e7;
                }
                .btn-secondary:hover:not(:disabled) {
                  background: #3f3f46;
                }
                .actions {
                  margin-top: 4px;
                }
                .feedback {
                  padding: 8px 10px;
                  border-radius: 6px;
                  font-size: 12px;
                }
                .feedback.hidden {
                  display: none;
                }
                .feedback.success {
                  background: rgba(34, 197, 94, 0.14);
                  border: 1px solid rgba(34, 197, 94, 0.4);
                  color: #86efac;
                }
                .feedback.error {
                  background: rgba(239, 68, 68, 0.14);
                  border: 1px solid rgba(239, 68, 68, 0.4);
                  color: #fca5a5;
                }
                """.trimIndent()
        }

    document.head?.appendChild(style)
}
