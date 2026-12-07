package dev.notnull.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import dev.notnull.KateLog
import dev.notnull.config.Config
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Motor TTS 100% em Kotlin/JVM usando ONNX Runtime para o modelo `semfence/tiny-voca-ptbr`.
 *
 * Layout canônico dos arquivos: `models/tiny-voca-ptbr/model.onnx` e
 * `models/tiny-voca-ptbr/model.json`.
 */
object TinyVocaEngine {
    const val SAMPLE_RATE = 24_000
    private const val DEFAULT_MAX_TOKENS = 512
    private const val VOICE_F_S4 = 0L

    data class ProsodyParams(
        val speed: Float,
        val pitchShift: Float,
        val pitchRange: Float,
    )

    @Serializable
    private data class TinyVocaMetadata(
        @SerialName("sample_rate")
        val sampleRate: Int = SAMPLE_RATE,
        val symbols: List<String> = DizionePtBr.DEFAULT_SYMBOLS,
        @SerialName("max_tokens")
        val maxTokens: Int = DEFAULT_MAX_TOKENS,
    )

    private data class LoadedModel(
        val modelDir: String,
        val onnxPath: Path,
        val env: OrtEnvironment,
        val session: OrtSession,
        val metadata: TinyVocaMetadata,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val loadLock = Any()

    @Volatile
    private var loaded: LoadedModel? = null

    private val SENTENCE_SPLIT_REGEX = Regex("""(?<=[.!?…])\s+""")
    private const val BASE_PITCH_SHIFT = 0.095f
    private const val BASE_SPEED = 1.04f

    fun prosodyForEmotion(emotion: String): ProsodyParams {
        val (eSpeed, ePitch, range) =
            when (emotion.trim().lowercase()) {
                "neutral", "relaxed" -> ProsodyParams(1.00f, 0.00f, 1.00f)
                "happy", "wink_r", "wink_l" -> ProsodyParams(1.04f, +0.030f, 1.18f)
                "surprised" -> ProsodyParams(1.06f, +0.055f, 1.25f)
                "sad", "shy" -> ProsodyParams(0.93f, -0.025f, 0.85f)
                "angry" -> ProsodyParams(1.06f, -0.015f, 1.15f)
                "sarcastic" -> ProsodyParams(0.94f, -0.025f, 0.85f)
                "thinking" -> ProsodyParams(1.00f, 0.010f, 1.00f)
                else -> ProsodyParams(1.00f, 0.00f, 1.00f)
            }
        return ProsodyParams(eSpeed * BASE_SPEED, ePitch * BASE_PITCH_SHIFT, range)
    }

    fun resolveModelPaths(modelDir: String = Config.tinyVocaModelDir): Pair<Path, Path>? {
        val candidates =
            listOf(
                // Layout canônico: <modelDir>/model.onnx + model.json.
                Path.of(modelDir, "model.onnx") to Path.of(modelDir, "model.json"),
                // Compatibilidade com o layout antigo: <modelDir>/onnx/model.onnx + model.json.
                Path.of(modelDir, "onnx", "model.onnx") to Path.of(modelDir, "onnx", "model.json"),
            )
        return candidates.firstOrNull { (onnx, meta) ->
            Files.isRegularFile(onnx) && Files.isRegularFile(meta)
        }
    }

    fun isAvailable(modelDir: String = Config.tinyVocaModelDir): Boolean = resolveModelPaths(modelDir) != null

    fun synthesizePcm16(
        text: String,
        emotion: String = "neutral",
        modelDir: String = Config.tinyVocaModelDir,
    ): ByteArray {
        val model = getOrLoad(modelDir)
        val prosody = prosodyForEmotion(emotion)
        val sentences = splitIntoTokenChunks(text, model.metadata.maxTokens, model.metadata.symbols, modelDir)
        if (sentences.isEmpty()) return ByteArray(0)

        val chunks = mutableListOf<FloatArray>()
        var totalSamples = 0
        for (phonemes in sentences) {
            val audio = runInference(model, phonemes, prosody)
            if (audio.isNotEmpty()) {
                chunks += audio
                totalSamples += audio.size
            }
        }
        if (totalSamples == 0) return ByteArray(0)

        val combined = FloatArray(totalSamples)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(combined, destinationOffset = offset)
            offset += chunk.size
        }

        return floatToNormalizedPcm16(combined)
    }

    internal fun floatToNormalizedPcm16(audio: FloatArray): ByteArray {
        if (audio.isEmpty()) return ByteArray(0)
        var maxAbs = 0f
        for (sample in audio) {
            val a = abs(sample)
            if (a > maxAbs) maxAbs = a
        }
        val gain = if (maxAbs > 0f) min(1.0f, 0.99f / maxAbs) else 1.0f

        val buffer = ByteBuffer.allocate(audio.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in audio) {
            val scaled = (sample * gain).coerceIn(-1.0f, 1.0f)
            val pcm = (scaled * 32767.0f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            buffer.putShort(pcm)
        }
        return buffer.array()
    }

    private fun getOrLoad(modelDir: String): LoadedModel {
        val current = loaded
        if (current != null && current.modelDir == modelDir) return current

        synchronized(loadLock) {
            val existing = loaded
            if (existing != null && existing.modelDir == modelDir) return existing

            val (onnxPath, jsonPath) =
                resolveModelPaths(modelDir)
                    ?: error(
                        "Modelo tiny-voca-ptbr não encontrado. " +
                            "Coloque model.onnx e model.json em '$modelDir/' (layout canônico) " +
                            "ou em '$modelDir/onnx/'.",
                    )

            val metadata =
                runCatching {
                    json.decodeFromString<TinyVocaMetadata>(Files.readString(jsonPath))
                }.getOrElse { error ->
                    KateLog.warn { "⚠️ [TTS] Falha ao ler $jsonPath, usando metadados padrão: ${error.message}" }
                    TinyVocaMetadata()
                }

            val env = OrtEnvironment.getEnvironment()
            val options =
                OrtSession.SessionOptions().apply {
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
            val session = env.createSession(onnxPath.toAbsolutePath().toString(), options)
            KateLog.info { "🔊 [TTS] tiny-voca-ptbr carregado em CPU: ${onnxPath.toAbsolutePath()}" }

            existing?.session?.close()
            val next = LoadedModel(modelDir, onnxPath, env, session, metadata)
            loaded = next
            return next
        }
    }

    private fun splitIntoTokenChunks(
        text: String,
        maxTokens: Int,
        symbols: List<String>,
        modelDir: String,
    ): List<DizionePtBr.PhonemeResult> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()

        val rawSentences = SENTENCE_SPLIT_REGEX.split(trimmed).map { it.trim() }.filter { it.isNotEmpty() }
        val results = mutableListOf<DizionePtBr.PhonemeResult>()

        for (sentence in rawSentences) {
            val withPunct = DizionePtBr.ensureTerminalPunctuation(sentence)
            val phonemized = DizionePtBr.phonemize(withPunct, symbols, modelDir)
            if (phonemized.tokens.size <= maxTokens) {
                results += phonemized
                continue
            }
            // Se uma frase isolada exceder maxTokens, quebra por palavras mantendo o limite.
            val words = sentence.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val current = StringBuilder()
            for (word in words) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                val candidatePhon = DizionePtBr.phonemize(DizionePtBr.ensureTerminalPunctuation(candidate), symbols, modelDir)
                if (candidatePhon.tokens.size > maxTokens && current.isNotEmpty()) {
                    results += DizionePtBr.phonemize(DizionePtBr.ensureTerminalPunctuation(current.toString()), symbols, modelDir)
                    current.clear()
                    current.append(word)
                } else {
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(word)
                }
            }
            if (current.isNotEmpty()) {
                results += DizionePtBr.phonemize(DizionePtBr.ensureTerminalPunctuation(current.toString()), symbols, modelDir)
            }
        }

        return results
    }

    private fun runInference(
        model: LoadedModel,
        phonemes: DizionePtBr.PhonemeResult,
        prosody: ProsodyParams,
    ): FloatArray {
        val env = model.env
        val n = phonemes.tokens.size.toLong()

        val inputs =
            mapOf(
                "tokens" to OnnxTensor.createTensor(env, LongBuffer.wrap(phonemes.tokens), longArrayOf(1L, n)),
                "stress" to OnnxTensor.createTensor(env, LongBuffer.wrap(phonemes.stress), longArrayOf(1L, n)),
                "voice" to OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(VOICE_F_S4)), longArrayOf(1L)),
                "speed" to OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(prosody.speed)), longArrayOf(1L)),
                "pitch_shift" to OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(prosody.pitchShift)), longArrayOf(1L)),
                "pitch_range" to OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(prosody.pitchRange)), longArrayOf(1L)),
            )
        return try {
            model.session.run(inputs).use { result ->
                val audioTensor = result[0] as? OnnxTensor ?: return FloatArray(0)
                val fb = audioTensor.floatBuffer
                val out = FloatArray(fb.remaining())
                fb.get(out)
                out
            }
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }
}
