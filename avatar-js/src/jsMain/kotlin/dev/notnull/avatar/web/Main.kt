package dev.notnull.avatar.web

import kotlinx.browser.window
import org.w3c.dom.url.URLSearchParams

fun main() {
    try {
        val params = URLSearchParams(window.location.search)
        if (params.get("view") == "settings") {
            renderSettingsView()
        } else {
            startAvatarView()
        }
    } catch (e: Throwable) {
        Status.show("Erro ao iniciar a Kate: ${e.message}")
        JsConsole.error("[Kate] falha na inicialização", e)
    }
}
