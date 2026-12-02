package dev.notnull.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Contrato do WebSocket entre a Kate (JVM) e o avatar 3D.
 *
 * Compatível com o JSON atual enviado por AvatarWebSocketServer:
 * {"emotion": "happy", "mouth_open": 0.75}
 */
@Serializable
data class AvatarState(
    val emotion: String = EmotionTags.DEFAULT,
    @SerialName("mouth_open")
    val mouthOpen: Float = 0f,
)
