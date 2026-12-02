package dev.notnull.avatar.web

import dev.notnull.shared.KateConfig
import kotlinx.browser.window

/**
 * Inicializa a janela principal do avatar 3D com menu de contexto,
 * carregamento dinâmico de VRM e hot-reload via evento `config-updated`.
 */
fun startAvatarView() {
    JsConsole.log("[Kate] avatar Tauri iniciado")

    if (!Status.webglAvailable()) {
        Status.show("WebGL indisponível neste WebView — o avatar 3D não pode renderizar.")
        return
    }

    window.addEventListener("contextmenu", { event ->
        event.preventDefault()
        TauriBridge.showContextMenu().catch { error ->
            JsConsole.error("[Kate] falha ao abrir menu de contexto", error)
        }
    })

    val animator = EmotionAnimator()
    val renderer = AvatarRenderer(animator)
    renderer.start()

    var avatarClient: AvatarClient? = null

    fun wsUrl(
        host: String,
        port: Int,
    ): String = "ws://$host:$port"

    fun ensureClient(
        host: String,
        port: Int,
    ) {
        val url = wsUrl(host, port)
        val existing = avatarClient
        if (existing == null) {
            avatarClient =
                AvatarClient(url) { state ->
                    animator.setEmotion(state.emotion)
                    animator.setMouth(state.mouthOpen)
                }.also { it.connect() }
        } else {
            existing.updateUrl(url)
        }
    }

    TauriBridge.getConfig().then({ config ->
        animator.setExpressionStrength(config.expressionStrength.toFloat())
        ensureClient(config.wsHost, config.wsPort)
    }, { error ->
        JsConsole.warn("[Kate] falha ao carregar config inicial; usando padrão", error)
        ensureClient(KateConfig.DEFAULT_WS_HOST, KateConfig.DEFAULT_WS_PORT)
    })

    TauriBridge
        .listenConfigUpdated { updated ->
            JsConsole.log("[Kate] config-updated recebido; recarregando avatar")
            animator.setExpressionStrength(updated.expressionStrength.toFloat())
            renderer.reloadVrm()
            ensureClient(updated.wsHost, updated.wsPort)
        }.catch { error ->
            JsConsole.warn("[Kate] listener de config-updated indisponível", error)
        }
}
