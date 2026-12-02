package dev.notnull.avatar.web

import dev.notnull.avatar.web.three.ThreeBridge
import kotlinx.browser.document
import kotlinx.browser.window
import kotlin.js.Date

/**
 * Cena three-vrm equivalente à main.tscn: fundo transparente, luz ambiente +
 * direcional e câmera de busto. O VRM vem dos resources do Tauri, sem copiar
 * o arquivo de 17 MB para o bundle web.
 */
class AvatarRenderer(
    private val animator: EmotionAnimator,
) {
    private var vrm: dynamic = null
    private var modelRoot: dynamic = null
    private var scene: dynamic = null
    private var camera: dynamic = null
    private var renderer: dynamic = null
    private var lastFrame = Date.now()
    private var loadRequestId = 0

    fun start() {
        scene = ThreeBridge.scene()
        camera = ThreeBridge.perspectiveCamera(75.0, aspect(), 0.01, 100.0)
        // main.tscn: câmera ~0.87 à frente e ~1.116 acima da origem do modelo.
        camera.position.x = 0.0
        camera.position.y = 1.1158
        camera.position.z = 0.8702

        // Literal JS puro (nenhum nome Kotlin é referenciado dentro de js {}).
        renderer = ThreeBridge.webGLRenderer(js("({ alpha: true, antialias: true })"))
        renderer.setPixelRatio(window.devicePixelRatio.coerceAtMost(2.0))
        renderer.setSize(window.innerWidth, window.innerHeight)
        renderer.setClearColor(ThreeBridge.color("#000000"), 0.0)
        document.getElementById("app")?.appendChild(renderer.domElement)

        val ambient = ThreeBridge.ambientLight(ThreeBridge.color("#ffffff"), 1.2)
        val directional = ThreeBridge.directionalLight(ThreeBridge.color("#ffffff"), 1.0)
        directional.position.set(-1.8, 1.7, 0.8)
        scene.add(ambient)
        scene.add(directional)

        window.addEventListener("resize", { _ ->
            camera.aspect = aspect()
            camera.updateProjectionMatrix()
            renderer.setSize(window.innerWidth, window.innerHeight)
        })

        loadVrm()

        window.requestAnimationFrame { frame() }
    }

    fun reloadVrm() {
        loadVrm()
    }

    private fun loadVrm() {
        val requestId = ++loadRequestId
        val loader = ThreeBridge.gltfLoader()
        loader.register { parser -> ThreeBridge.vrmLoaderPlugin(parser) }

        TauriBridge.resolveVrmPath().then({ vrmPath ->
            if (requestId != loadRequestId) return@then

            val assetUrl = TauriBridge.convertFileSrc(vrmPath)
            val separator = if ('?' in assetUrl) '&' else '?'
            val cacheBustedUrl = "$assetUrl${separator}v=${Date.now().toLong()}"

            loader.load(
                cacheBustedUrl,
                { gltf ->
                    val loadedVrm = gltf.userData.vrm
                    val loadedRoot = loadedVrm.scene

                    if (requestId != loadRequestId) {
                        runCatching { ThreeBridge.deepDispose(loadedRoot) }
                        return@load
                    }

                    disposeCurrentModel()
                    animator.resetModelState()

                    vrm = loadedVrm
                    modelRoot = loadedRoot
                    scene.add(modelRoot)
                    animator.applyIdlePose(vrm)
                    Status.clear()
                },
                { _ -> },
                { error ->
                    if (requestId == loadRequestId) {
                        JsConsole.error("[Kate] falha ao carregar modelo VRM ($vrmPath)", error)
                        Status.show("Erro ao carregar o modelo VRM")
                    }
                },
            )
        }, { error ->
            if (requestId == loadRequestId) {
                JsConsole.error("[Kate] falha ao resolver caminho do modelo VRM", error)
                Status.show("Modelo VRM não encontrado")
            }
        })
    }

    private fun disposeCurrentModel() {
        val currentRoot = modelRoot
        if (currentRoot != null) {
            scene?.remove(currentRoot)
            runCatching { ThreeBridge.deepDispose(currentRoot) }
                .onFailure { JsConsole.warn("[Kate] erro ao descartar modelo VRM anterior", it) }
        }
        vrm = null
        modelRoot = null
    }

    private fun aspect(): Double = window.innerWidth.toDouble() / window.innerHeight

    private fun frame() {
        window.requestAnimationFrame { frame() }

        val now = Date.now()
        val delta = ((now - lastFrame) / 1000.0).coerceIn(0.001, 0.1)
        lastFrame = now

        if (vrm != null && modelRoot != null) {
            animator.update(delta, vrm, modelRoot, now / 1000.0)
        }

        if (renderer != null && scene != null && camera != null) {
            renderer.render(scene, camera)
        }
    }
}
