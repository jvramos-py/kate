package dev.notnull.avatar.web

/** Acesso tipado ao console global do navegador/WebView. */
@JsName("console")
external object JsConsole {
    fun log(vararg values: dynamic)
    fun warn(vararg values: dynamic)
    fun error(vararg values: dynamic)
}
