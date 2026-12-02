package dev.notnull.audio

import dev.notnull.KateLog
import dev.notnull.config.Config
import java.io.File
import java.util.concurrent.TimeUnit

class Speaker(
    private val voiceModelPath: String = Config.piperVoicePath,
    private val outputDir: String = Config.soundsDir,
    pitchFactor: Double = 1.10,
    private val lengthScale: Double = 0.88,
) {
    private val tinyVocaFfmpegFilter =
        listOf(
            "highpass=f=100",
            "equalizer=f=240:t=q:w=1.2:g=-2.5",
            "equalizer=f=3500:t=q:w=1.4:g=1.8",
            "loudnorm=I=-16:TP=-1.5:LRA=11:linear=true",
            "aresample=48000",
        ).joinToString(",")

    private val piperFfmpegFilter =
        listOf(
            "highpass=f=90",
            "rubberband=pitch=$pitchFactor:formant=preserved:pitchq=quality",
            "equalizer=f=350:t=q:w=1:g=-2",
            "equalizer=f=4000:t=q:w=1.2:g=2.5",
            "acompressor=threshold=-18dB:ratio=3:attack=5:release=80:makeup=3",
            "loudnorm=I=-16:TP=-1.5:LRA=11:linear=false",
            "aresample=48000",
        ).joinToString(",")

    fun generateSpeech(
        text: String,
        fileName: String,
        emotion: String = "neutral",
    ): File? {
        val directory = File(outputDir).apply { if (!exists()) mkdirs() }
        val outputFile = File(directory, fileName)
        val cleanText = SpeechText.sanitize(text)
        if (cleanText.isEmpty()) return null
        val stderr =
            if (KateLog.verbose) ProcessBuilder.Redirect.INHERIT else ProcessBuilder.Redirect.DISCARD

        val useTinyVoca = Config.ttsProvider != "piper" && TinyVocaEngine.isAvailable()
        if (useTinyVoca) {
            val tinyVocaResult = generateWithTinyVoca(cleanText, emotion, outputFile, stderr)
            if (tinyVocaResult != null) return tinyVocaResult
            KateLog.warn { "⚠️ [TTS] Falha no tiny-voca-ptbr; usando fallback piper-tts" }
        }

        return generateWithPiper(cleanText, outputFile, stderr)
    }

    private fun generateWithTinyVoca(
        cleanText: String,
        emotion: String,
        outputFile: File,
        stderr: ProcessBuilder.Redirect,
    ): File? =
        try {
            val pcm = TinyVocaEngine.synthesizePcm16(cleanText, emotion)
            if (pcm.isEmpty()) return null

            val ffmpeg =
                ProcessBuilder(
                    "ffmpeg",
                    "-y",
                    "-f",
                    "s16le",
                    "-ar",
                    TinyVocaEngine.SAMPLE_RATE.toString(),
                    "-ac",
                    "1",
                    "-i",
                    "pipe:0",
                    "-af",
                    tinyVocaFfmpegFilter,
                    outputFile.absolutePath,
                ).redirectError(stderr).start()

            ffmpeg.outputStream.use { it.write(pcm) }

            val finished = ffmpeg.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) ffmpeg.destroyForcibly()

            if (finished && ffmpeg.exitValue() == 0 && outputFile.exists()) {
                outputFile
            } else {
                null
            }
        } catch (e: Exception) {
            KateLog.warn { "⚠️ [TTS] Erro no tiny-voca-ptbr: ${e.message}" }
            null
        }

    private fun generateWithPiper(
        cleanText: String,
        outputFile: File,
        stderr: ProcessBuilder.Redirect,
    ): File? =
        try {
            val piper =
                ProcessBuilder(
                    "piper-tts",
                    "-m",
                    voiceModelPath,
                    "--length-scale",
                    lengthScale.toString(),
                    "--output_raw",
                ).redirectError(stderr).start()

            val ffmpeg =
                ProcessBuilder(
                    "ffmpeg",
                    "-y",
                    "-f",
                    "s16le",
                    "-ar",
                    PIPER_SAMPLE_RATE.toString(),
                    "-ac",
                    "1",
                    "-i",
                    "pipe:0",
                    "-af",
                    piperFfmpegFilter,
                    outputFile.absolutePath,
                ).redirectError(stderr).start()

            val writer =
                Thread {
                    piper.outputStream.use { it.write(cleanText.toByteArray(Charsets.UTF_8)) }
                }
            writer.start()

            piper.inputStream.use { input ->
                ffmpeg.outputStream.use { output ->
                    input.copyTo(output)
                }
            }
            writer.join()

            val piperFinished = piper.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            val ffmpegFinished = ffmpeg.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!piperFinished) piper.destroyForcibly()
            if (!ffmpegFinished) ffmpeg.destroyForcibly()

            if (piperFinished && ffmpegFinished && ffmpeg.exitValue() == 0 && outputFile.exists()) {
                outputFile
            } else {
                null
            }
        } catch (e: Exception) {
            KateLog.error { "❌ Erro no TTS da Kate (Piper): ${e.message}" }
            null
        }

    private companion object {
        const val PIPER_SAMPLE_RATE = 22_050
        const val PROCESS_TIMEOUT_SECONDS = 20L
    }
}
