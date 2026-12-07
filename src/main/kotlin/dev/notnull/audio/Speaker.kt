package dev.notnull.audio

import dev.notnull.KateLog
import dev.notnull.config.Config
import java.io.File
import java.util.concurrent.TimeUnit

class Speaker(
    private val outputDir: String = Config.soundsDir,
) {
    private val ffmpegFilter =
        listOf(
            "highpass=f=100",
            "equalizer=f=240:t=q:w=1.2:g=-2.5",
            "equalizer=f=3500:t=q:w=1.4:g=1.8",
            "loudnorm=I=-16:TP=-1.5:LRA=11:linear=true",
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

        return generateWithTinyVoca(cleanText, emotion, outputFile, stderr)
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
                    ffmpegFilter,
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
            KateLog.error { "❌ [TTS] Falha ao sintetizar com tiny-voca-ptbr: ${e.message}" }
            null
        }

    private companion object {
        const val PROCESS_TIMEOUT_SECONDS = 20L
    }
}
