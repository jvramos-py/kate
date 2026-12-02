package dev.notnull.avatar.web

import dev.notnull.shared.EmotionMap
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * Port do main.gd: expressões VRM, lip sync, piscar, respiração, sway e
 * rotação da cabeça. Toda a interop com three-vrm é `dynamic` de propósito —
 * a API é estável e isso evita declarar dezenas de tipos externos.
 */
class EmotionAnimator {
    private val currentWeights = mutableMapOf<String, Float>()
    private val activeKeys = mutableListOf<String>()
    private val breathingNodes = mutableListOf<dynamic>()

    private var target = EmotionMap.Target()
    private var expressionStrength: Float = EmotionMap.EXPRESSION_STRENGTH
    private var targetMouth = 0f
    private var currentMouth = 0f
    private var currentPitch = 0f
    private var currentYaw = 0f
    private var currentTilt = 0f

    private var blinkValue = 0f
    private var blinkTimer = 0.0
    private var nextBlink = Random.nextDouble(2.5, 5.5)
    private var blinkRemaining = 0.0

    fun setEmotion(emotion: String) {
        target = EmotionMap.target(emotion)
    }

    fun setExpressionStrength(value: Float) {
        expressionStrength = value.coerceIn(0.1f, 1.0f)
    }

    fun resetModelState() {
        currentWeights.clear()
        breathingNodes.clear()
    }

    fun setMouth(value: Float) {
        targetMouth = value.coerceIn(0f, 1f)
    }

    fun applyIdlePose(vrm: dynamic) {
        val humanoid = vrm.humanoid ?: return

        // Cache dos nós de respiração para evitar lookups por string a cada frame
        breathingNodes.clear()
        for (bone in BREATHING_BONES) {
            val node = humanoid.getNormalizedBoneNode(bone)
            if (node != null) breathingNodes.add(node)
        }

        // Braços para baixo ao lado do corpo (eixo Z nos ossos normalizados do VRM 1.0)
        setBoneRotation(humanoid, "leftUpperArm", z = -68f)
        setBoneRotation(humanoid, "rightUpperArm", z = 68f)

        // Antebraços levemente flexionados para frente (Y) e próximos ao corpo (Z)
        setBoneRotation(humanoid, "leftLowerArm", y = -20f, z = -10f)
        setBoneRotation(humanoid, "rightLowerArm", y = 20f, z = 10f)

        // Mãos relaxadas
        setBoneRotation(humanoid, "leftHand", y = -8f, z = -5f)
        setBoneRotation(humanoid, "rightHand", y = 8f, z = 5f)
    }

    fun setBoneRotation(
        humanoid: dynamic,
        bone: String,
        x: Float = 0f,
        y: Float = 0f,
        z: Float = 0f,
    ) {
        val node = humanoid.getNormalizedBoneNode(bone)
        if (node != null) {
            node.rotation.x = deg(x)
            node.rotation.y = deg(y)
            node.rotation.z = deg(z)
        }
    }

    fun update(
        delta: Double,
        vrm: dynamic,
        modelRoot: dynamic,
        t: Double,
    ) {
        val blendAlpha = (1.0 - exp(-BLEND_SPEED * delta)).toFloat()
        val mouthSpeed = if (targetMouth > currentMouth) MOUTH_ATTACK else MOUTH_RELEASE
        currentMouth += ((targetMouth - currentMouth) * (1.0 - exp(-mouthSpeed * delta))).toFloat()

        val headAlpha = (1.0 - exp(-HEAD_SPEED * delta)).toFloat()
        currentPitch += (target.headPitch - currentPitch) * headAlpha
        currentYaw += (target.headYaw - currentYaw) * headAlpha
        currentTilt += (target.headTilt - currentTilt) * headAlpha

        updateBlink(delta)

        var mouth = currentMouth
        if (mouth > 0.02f) {
            mouth += (sin(t * 18.0) * 0.05 * mouth.toDouble()).toFloat()
        }
        mouth = mouth.coerceIn(0f, 1f)

        val expressions = target.expressions
        activeKeys.clear()
        // Add expression keys first (deterministic order)
        expressions.keys.forEach { activeKeys.add(it) }
        // Add currentWeights keys that aren't already expressions
        currentWeights.keys.filter { !activeKeys.contains(it) }.forEach { activeKeys.add(it) }
        // Add mouth and blink keys last
        if (!activeKeys.contains("aa")) activeKeys.add("aa")
        if (!activeKeys.contains("blink")) activeKeys.add("blink")

        for (key in activeKeys) {
            var desired = (expressions[key] ?: 0f) * expressionStrength
            if (key == "aa") desired = max(desired, mouth)
            if (key == "blink") desired = max(desired, blinkValue)

            val current = currentWeights[key] ?: 0f
            val next = current + (desired - current) * blendAlpha
            currentWeights[key] = next
            vrm.expressionManager?.setValue(key, next)
        }

        val breath = deg((sin(t * BREATHING_SPEED) * BREATHING_DEG).toFloat())
        for (node in breathingNodes) {
            node.rotation.x = breath
        }

        // three-vrm sincroniza ossos normalizados -> raw bones, expressões, lookAt e spring bones (cabelo/saia).
        vrm.update(delta)

        modelRoot.position.y = sin(t * 1.8) * 0.008
        modelRoot.rotation.x = deg(currentPitch)
        modelRoot.rotation.y = deg(currentYaw)
        modelRoot.rotation.z = deg(currentTilt + (sin(t * 1.1) * SWAY_DEG).toFloat())
    }

    private fun updateBlink(delta: Double) {
        // Piscar automático pausado durante piscadelas/sarcasmo
        if ((currentWeights["blinkLeft"] ?: 0f) > 0.05f || (currentWeights["blinkRight"] ?: 0f) > 0.05f) {
            blinkValue = 0f
            blinkRemaining = 0.0
            return
        }

        if (blinkRemaining > 0.0) {
            blinkRemaining -= delta
            if (blinkRemaining <= 0.0) {
                blinkRemaining = 0.0
                blinkValue = 0f
            } else {
                blinkValue = 1f
            }
        } else {
            blinkValue = 0f
            blinkTimer += delta
            if (blinkTimer >= nextBlink) {
                blinkTimer = 0.0
                nextBlink = Random.nextDouble(2.5, 5.5)
                blinkRemaining = 0.14
                blinkValue = 1f
            }
        }
    }

    private companion object {
        val BREATHING_BONES = arrayOf("spine", "chest", "upperChest")

        const val BLEND_SPEED = 12.0
        const val MOUTH_ATTACK = 22.0
        const val MOUTH_RELEASE = 9.0
        const val HEAD_SPEED = 6.0
        const val BREATHING_SPEED = 1.1
        const val BREATHING_DEG = 1.5
        const val SWAY_DEG = 1.2f

        fun deg(value: Float): Double = value.toDouble() * PI / 180.0
    }
}
