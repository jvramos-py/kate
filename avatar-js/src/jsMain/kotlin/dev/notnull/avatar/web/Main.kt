package dev.notnull.avatar.web

fun main() {
    try {
        JsConsole.log("[Kate] avatar Tauri iniciado")

        if (!Status.webglAvailable()) {
            Status.show("WebGL indisponível neste WebView — o avatar 3D não pode renderizar.")
            return
        }

        val animator = EmotionAnimator()
        AvatarRenderer(animator).start()
        AvatarClient("ws://localhost:8765") { state ->
            animator.setEmotion(state.emotion)
            animator.setMouth(state.mouthOpen)
        }.connect()
    } catch (e: Throwable) {
        Status.show("Erro ao iniciar a Kate: ${e.message}")
        JsConsole.error("[Kate] falha na inicialização", e)
    }
}
