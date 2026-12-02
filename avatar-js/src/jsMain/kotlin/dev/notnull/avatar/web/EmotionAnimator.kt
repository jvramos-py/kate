package dev.notnull.avatar.web

import dev.notnull.shared.EmotionMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Port do main.gd com interpolação exponencial (*damping*), lip-sync multi-vogal,
 * piscar automático, respiração idle e micro-movimentos procedurais de cabeça/pescoço.
 * A interop com three-vrm é `dynamic` de propósito — a API é estável e isso evita
 * declarar dezenas de tipos externos.
 */
class EmotionAnimator {
    private val currentWeights = mutableMapOf<String, Float>()
    private val activeKeys = mutableListOf<String>()

    private var spineNode: dynamic = null
    private var chestNode: dynamic = null
    private var neckNode: dynamic = null
    private var headNode: dynamic = null

    private var target = EmotionMap.Target()
    private var expressionStrength: Float = EmotionMap.EXPRESSION_STRENGTH
    private var targetMouth = 0f
    private var currentMouth = 0f
    private var currentPitch = 0f
    private var currentYaw = 0f
    private var currentTilt = 0f
    private var speechHeadX = 0.0
    private var speechHeadY = 0.0
    private var speechHeadZ = 0.0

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
        spineNode = null
        chestNode = null
        neckNode = null
        headNode = null
        currentMouth = 0f
        currentPitch = 0f
        currentYaw = 0f
        currentTilt = 0f
        speechHeadX = 0.0
        speechHeadY = 0.0
        speechHeadZ = 0.0
    }

    fun setMouth(value: Float) {
        targetMouth = value.coerceIn(0f, 1f)
    }

    fun applyIdlePose(vrm: dynamic) {
        val humanoid = vrm.humanoid ?: return

        // Cache dos ossos normalizados para evitar lookups por string a cada frame
        spineNode = humanoid.getNormalizedBoneNode("spine")
        chestNode = humanoid.getNormalizedBoneNode("chest")
        neckNode = humanoid.getNormalizedBoneNode("neck")
        headNode = humanoid.getNormalizedBoneNode("head")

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
        val expressionAlpha = min(1.0, delta * EXPRESSION_DAMPING).toFloat()
        val mouthAlpha = min(1.0, delta * MOUTH_DAMPING).toFloat()
        val headAlpha = min(1.0, delta * HEAD_DAMPING).toFloat()
        val speechHeadAlpha = min(1.0, delta * SPEECH_HEAD_DAMPING)

        currentMouth += (targetMouth - currentMouth) * mouthAlpha

        currentPitch += (target.headPitch - currentPitch) * headAlpha
        currentYaw += (target.headYaw - currentYaw) * headAlpha
        currentTilt += (target.headTilt - currentTilt) * headAlpha

        updateBlink(delta)

        val desiredAa: Float
        val desiredIh: Float
        val desiredOu: Float
        if (targetMouth > 0.05f) {
            desiredAa = targetMouth
            desiredIh = ((sin(t * 14.0) * 0.5 + 0.5) * targetMouth * 0.35).toFloat().coerceIn(0f, 1f)
            desiredOu = ((cos(t * 9.0) * 0.5 + 0.5) * targetMouth * 0.35).toFloat().coerceIn(0f, 1f)
        } else {
            desiredAa = 0f
            desiredIh = 0f
            desiredOu = 0f
        }

        val expressions = target.expressions
        activeKeys.clear()
        expressions.keys.forEach { activeKeys.add(it) }
        currentWeights.keys.filter { !activeKeys.contains(it) }.forEach { activeKeys.add(it) }
        if (!activeKeys.contains("aa")) activeKeys.add("aa")
        if (!activeKeys.contains("ih")) activeKeys.add("ih")
        if (!activeKeys.contains("ou")) activeKeys.add("ou")
        if (!activeKeys.contains("blink")) activeKeys.add("blink")

        for (key in activeKeys) {
            var desired = (expressions[key] ?: 0f) * expressionStrength
            val alpha =
                when (key) {
                    "aa" -> {
                        desired = max(desired, desiredAa)
                        mouthAlpha
                    }

                    "ih" -> {
                        desired = max(desired, desiredIh)
                        mouthAlpha
                    }

                    "ou" -> {
                        desired = max(desired, desiredOu)
                        mouthAlpha
                    }

                    "blink" -> {
                        desired = max(desired, blinkValue)
                        expressionAlpha
                    }

                    else -> expressionAlpha
                }

            val current = currentWeights[key] ?: 0f
            val next = current + (desired - current) * alpha
            currentWeights[key] = next
            vrm.expressionManager?.setValue(key, next)
        }

        // Respiração idle contínua e micro-balanço orgânico antes de vrm.update() para alimentar o SpringBone
        val breath = sin(t * 1.6) * 0.018
        if (spineNode != null) {
            spineNode.rotation.x = breath
        }
        if (chestNode != null) {
            chestNode.rotation.x = breath
        }
        if (neckNode != null) {
            neckNode.rotation.z = sin(t * 0.9) * 0.025
        }

        val targetSpeechX: Double
        val targetSpeechY: Double
        val targetSpeechZ: Double
        if (currentMouth > 0.1f) {
            val energy = currentMouth.toDouble()
            targetSpeechX = energy * 0.06 + sin(t * 6.5) * energy * 0.03
            targetSpeechY = sin(t * 3.1) * energy * 0.035
            targetSpeechZ = cos(t * 2.7) * energy * 0.025
        } else {
            targetSpeechX = 0.0
            targetSpeechY = 0.0
            targetSpeechZ = 0.0
        }
        speechHeadX += (targetSpeechX - speechHeadX) * speechHeadAlpha
        speechHeadY += (targetSpeechY - speechHeadY) * speechHeadAlpha
        speechHeadZ += (targetSpeechZ - speechHeadZ) * speechHeadAlpha

        val headX = deg(currentPitch) + speechHeadX
        val headY = deg(currentYaw) + speechHeadY
        val headZ = deg(currentTilt) + speechHeadZ
        if (headNode != null) {
            headNode.rotation.x = headX
            headNode.rotation.y = headY
            headNode.rotation.z = headZ
        } else {
            modelRoot.rotation.x = headX
            modelRoot.rotation.y = headY
            modelRoot.rotation.z = headZ
        }

        modelRoot.position.y = sin(t * 1.6) * 0.004

        // three-vrm sincroniza ossos normalizados -> raw bones, expressões, lookAt e spring bones (cabelo/roupas).
        vrm.update(min(delta, 0.05))
    }

    private fun updateBlink(delta: Double) {
        // Piscar automático pausado durante piscadelas/sarcasmo
        val hasBlinkOverride =
            (target.expressions["blinkLeft"] ?: 0f) > 0f ||
                (target.expressions["blinkRight"] ?: 0f) > 0f ||
                (currentWeights["blinkLeft"] ?: 0f) > 0.05f ||
                (currentWeights["blinkRight"] ?: 0f) > 0.05f
        if (hasBlinkOverride) {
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
        const val EXPRESSION_DAMPING = 10.0
        const val MOUTH_DAMPING = 18.0
        const val HEAD_DAMPING = 6.0
        const val SPEECH_HEAD_DAMPING = 12.0

        fun deg(value: Float): Double = value.toDouble() * PI / 180.0
    }
}
