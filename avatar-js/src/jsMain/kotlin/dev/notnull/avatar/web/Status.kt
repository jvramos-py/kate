package dev.notnull.avatar.web

import kotlinx.browser.document
import org.w3c.dom.HTMLCanvasElement

/**
 * Componente de status em tela para mensagens de diagnóstico e verificação de capacidades.
 */
object Status {
    fun webglAvailable(): Boolean =
        runCatching {
            val canvas = document.createElement("canvas") as HTMLCanvasElement
            val gl = canvas.getContext("webgl") ?: canvas.getContext("experimental-webgl")
            gl != null
        }.getOrDefault(false)

    fun show(message: String) {
        val el = document.getElementById("status")
        if (el != null) {
            el.textContent = message
            el.asDynamic().style.display = "block"
        }
    }

    fun clear() {
        val el = document.getElementById("status")
        if (el != null) {
            el.textContent = ""
            el.asDynamic().style.display = "none"
        }
    }
}
