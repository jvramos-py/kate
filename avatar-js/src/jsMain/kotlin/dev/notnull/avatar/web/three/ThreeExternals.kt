@file:Suppress("unused")

package dev.notnull.avatar.web.three

import kotlin.js.Promise

/**
 * Ponte para three.js / three-vrm / Tauri API.
 *
 * O Kotlin/JS gera UMD e não consegue referenciar exports nomeados de um
 * módulo; o arquivo `three-bridge.js` transforma cada construtor em uma
 * função. O alias do webpack está em `webpack.config.d/three-bridge.js`.
 */
@JsModule("kate-three-bridge")
@JsNonModule
external object ThreeBridge {
    fun scene(): dynamic
    fun perspectiveCamera(
        fov: Double,
        aspect: Double,
        near: Double,
        far: Double,
    ): dynamic

    fun webGLRenderer(options: dynamic): dynamic
    fun color(value: String): dynamic
    fun ambientLight(
        color: dynamic,
        intensity: Double,
    ): dynamic

    fun directionalLight(
        color: dynamic,
        intensity: Double,
    ): dynamic

    fun gltfLoader(): dynamic
    fun vrmLoaderPlugin(parser: dynamic): dynamic
    fun deepDispose(object3D: dynamic)
    fun resolveResource(resourcePath: String): Promise<String>
    fun convertFileSrc(filePath: String): String
}
