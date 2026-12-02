package dev.notnull.audio

import dev.notnull.KateLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Reproduz o WAV gerado pelo Speaker na SourceDataLine local.
 * A cada bloco calcula o RMS e notifica o avatar com mouth_open (0.0 a 1.0).
 */
class LocalAudioPlayer {
    @Volatile
    private var playing = false

    fun isPlaying(): Boolean = playing

    suspend fun play(
        file: File,
        onMouthOpen: suspend (Float) -> Unit,
    ): Unit =
        withContext(Dispatchers.IO) {
            if (!file.exists()) {
                KateLog.error { "❌ Arquivo de áudio não encontrado: ${file.absolutePath}" }
                return@withContext
            }

            playing = true
            try {
                val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
                val rawStream = AudioSystem.getAudioInputStream(file)
                val stream =
                    if (rawStream.format.matches(format)) {
                        rawStream
                    } else {
                        AudioSystem.getAudioInputStream(format, rawStream)
                    }

                val line = AudioSystem.getLine(DataLine.Info(SourceDataLine::class.java, format)) as SourceDataLine
                line.open(format, BUFFER_BYTES)
                line.start()

                val buffer = ByteArray(BUFFER_BYTES)
                var smoothed = 0f
                var minMouth = 1f
                var maxMouth = 0f
                var sumMouth = 0.0
                var mouthSamples = 0
                while (true) {
                    val read = stream.read(buffer, 0, buffer.size)
                    if (read < 0) break
                    if (read == 0) continue

                    line.write(buffer, 0, read)
                    val target = mouthFromPcm(buffer, read)
                    minMouth = minOf(minMouth, target)
                    maxMouth = maxOf(maxMouth, target)
                    sumMouth += target.toDouble()
                    mouthSamples++
                    smoothed += (target - smoothed) * SMOOTHING
                    onMouthOpen(smoothed)
                }

                if (mouthSamples > 0) {
                    val avg = sumMouth / mouthSamples
                    KateLog.debug {
                        "🎚️ [MOUTH] min=${"%.3f".format(minMouth)} " +
                            "max=${"%.3f".format(maxMouth)} avg=${"%.3f".format(avg)}"
                    }
                }

                line.drain()
                line.close()
                if (stream != rawStream) stream.close()
                rawStream.close()
                onMouthOpen(0f)
            } catch (e: Exception) {
                KateLog.error { "❌ Erro na reprodução local: ${e.message}" }
                onMouthOpen(0f)
            } finally {
                playing = false
            }
        }

    private fun mouthFromPcm(
        buffer: ByteArray,
        length: Int,
    ): Float {
        val byteBuffer = ByteBuffer.wrap(buffer, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        var sumSquares = 0.0
        var peak = 0.0
        var count = 0
        while (byteBuffer.remaining() >= 2) {
            val sample = byteBuffer.short.toDouble()
            sumSquares += sample * sample
            peak = maxOf(peak, abs(sample))
            count++
        }
        if (count == 0) return 0f

        val rms = sqrt(sumSquares / count)
        val rmsNorm = rms / Short.MAX_VALUE
        val peakNorm = peak / Short.MAX_VALUE
        val level = maxOf(rmsNorm, peakNorm * 0.6).coerceIn(0.0, 1.0)
        return (sqrt(level) * MOUTH_GAIN).toFloat().coerceIn(0f, 1f)
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
        const val BUFFER_BYTES = 4_800 // 50 ms de áudio mono 16-bit
        const val SMOOTHING = 0.35f
        const val MOUTH_GAIN = 1.1f
    }
}
