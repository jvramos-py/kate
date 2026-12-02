package dev.notnull.audio

import dev.notnull.KateLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.milliseconds

/**
 * Captura o microfone local e entrega frases transcritas pelo Whisper.
 * Enquanto a Kate fala, o áudio capturado é descartado para evitar eco.
 */
class LocalMicrophone(
    private val whisperClient: WhisperClient,
    private val isSpeakingProvider: () -> Boolean,
    private val onSpeechRecognized: suspend (String) -> Unit,
    initialDeviceName: String? = null,
) {
    private val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val pcm = ByteArrayOutputStream()

    @Volatile
    private var currentDeviceName: String? = initialDeviceName?.trim()?.takeIf { it.isNotEmpty() }

    @Volatile
    private var running = false

    @Volatile
    private var hasSpeech = false

    @Volatile
    private var lastVoiceTime = 0L

    @Volatile
    private var phraseStartedAt = 0L

    private var line: TargetDataLine? = null

    fun start(): Boolean {
        if (running) return true
        val line =
            try {
                openTargetDataLine(currentDeviceName)
            } catch (e: Exception) {
                KateLog.error { "❌ [MIC] Nenhum microfone disponível: ${e.message}" }
                return false
            }
        try {
            line.open(format, BUFFER_BYTES)
            line.start()
        } catch (e: Exception) {
            KateLog.error { "❌ [MIC] Falha ao abrir o microfone: ${e.message}" }
            return false
        }
        this.line = line
        running = true
        scope.launch { captureLoop(line) }
        scope.launch { silenceLoop() }
        KateLog.debug {
            "🎤 [MIC] Microfone local ativo (${SAMPLE_RATE} Hz, mono, dispositivo=${currentDeviceName ?: "padrão"})"
        }
        return true
    }

    fun stop() {
        if (!running) return
        running = false
        hasSpeech = false
        synchronized(pcm) { pcm.reset() }
        runCatching { line?.stop() }
        runCatching { line?.close() }
        line = null
        KateLog.debug { "🎤 [MIC] Microfone local desativado" }
    }

    fun restart(deviceName: String? = currentDeviceName): Boolean {
        stop()
        currentDeviceName = deviceName?.trim()?.takeIf { it.isNotEmpty() }
        return start()
    }

    private fun openTargetDataLine(deviceName: String?): TargetDataLine {
        val info = DataLine.Info(TargetDataLine::class.java, format)
        val requested = deviceName?.trim()?.takeIf { it.isNotEmpty() }
        if (requested != null) {
            val mixerInfo =
                AudioSystem
                    .getMixerInfo()
                    .firstOrNull { candidate ->
                        candidate.name == requested &&
                            runCatching { AudioSystem.getMixer(candidate).isLineSupported(info) }
                                .getOrDefault(false)
                    }
            if (mixerInfo != null) {
                KateLog.info { "🎤 [MIC] Usando dispositivo de entrada: ${mixerInfo.name}" }
                return AudioSystem.getMixer(mixerInfo).getLine(info) as TargetDataLine
            }
            KateLog.warn { "⚠️ [MIC] Dispositivo \"$requested\" não encontrado; usando entrada padrão." }
        }
        return AudioSystem.getLine(info) as TargetDataLine
    }

    private suspend fun captureLoop(line: TargetDataLine) {
        val buffer = ByteArray(BUFFER_BYTES)
        while (running && currentCoroutineContext().isActive) {
            val read = line.read(buffer, 0, buffer.size)
            if (read <= 0) {
                delay(10.milliseconds)
                continue
            }
            if (isSpeakingProvider()) {
                hasSpeech = false
                synchronized(pcm) {
                    if (pcm.size() > 0) pcm.reset()
                }
                continue
            }

            val rms = rms16(buffer, read)
            synchronized(pcm) { pcm.write(buffer, 0, read) }

            if (rms > VOICE_RMS_THRESHOLD) {
                val now = System.currentTimeMillis()
                if (!hasSpeech) phraseStartedAt = now
                hasSpeech = true
                lastVoiceTime = now
            }
        }
    }

    private suspend fun silenceLoop() {
        while (running && currentCoroutineContext().isActive) {
            delay(SILENCE_CHECK_INTERVAL_MS.milliseconds)
            if (!hasSpeech) continue

            val now = System.currentTimeMillis()
            val quietFor = now - lastVoiceTime
            val tooLong = now - phraseStartedAt >= MAX_PHRASE_MS
            if (quietFor < SILENCE_TIMEOUT_MS && !tooLong) continue

            hasSpeech = false
            val bytes =
                synchronized(pcm) {
                    val copy = pcm.toByteArray()
                    pcm.reset()
                    copy
                }
            if (bytes.size >= MIN_SPEECH_BYTES) {
                processPhrase(bytes)
            } else {
                KateLog.debug { "🎤 [MIC] Fala curta ignorada (${bytes.size} bytes)" }
            }
        }
    }

    private fun processPhrase(bytes: ByteArray) {
        scope.launch {
            val wav = Files.createTempFile("kate_desktop_mic_", ".wav").toFile()
            try {
                AudioPcm.writeWavFile(wav, bytes, SAMPLE_RATE, 1)
                val text = whisperClient.transcribe(wav)
                KateLog.debug { "📝 [WHISPER] ${text ?: "<vazio>"}" }
                if (!text.isNullOrBlank()) onSpeechRecognized(text)
            } catch (e: Exception) {
                KateLog.error { "❌ Erro ao transcrever microfone: ${e.message}" }
            } finally {
                wav.delete()
            }
        }
    }

    private fun rms16(
        buffer: ByteArray,
        length: Int,
    ): Double {
        var sumSquares = 0.0
        var count = 0
        var index = 0
        while (index + 1 < length) {
            val low = buffer[index].toInt() and 0xFF
            val high = buffer[index + 1].toInt() and 0xFF
            val sample = (low or (high shl 8)).toShort().toDouble()
            sumSquares += sample * sample
            count++
            index += 2
        }
        return if (count == 0) 0.0 else sqrt(sumSquares / count)
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val BUFFER_BYTES = 3_200 // 100 ms de áudio mono 16-bit
        private const val VOICE_RMS_THRESHOLD = 150.0
        private const val SILENCE_TIMEOUT_MS = 1_100L
        private const val SILENCE_CHECK_INTERVAL_MS = 100L
        private const val MAX_PHRASE_MS = 15_000L
        private const val MIN_SPEECH_BYTES = 12_800 // 400 ms

        fun listInputDevices(): List<String> {
            val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
            val info = DataLine.Info(TargetDataLine::class.java, format)
            return runCatching {
                AudioSystem
                    .getMixerInfo()
                    .filter { mixerInfo ->
                        runCatching { AudioSystem.getMixer(mixerInfo).isLineSupported(info) }
                            .getOrDefault(false)
                    }.map { it.name }
                    .distinct()
            }.getOrDefault(emptyList())
        }
    }
}
