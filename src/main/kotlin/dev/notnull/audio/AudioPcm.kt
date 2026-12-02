package dev.notnull.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Utilitários compartilhados para áudio PCM 16-bit. */
object AudioPcm {
    fun writeWavFile(
        file: File,
        pcm16Data: ByteArray,
        sampleRate: Int,
        channels: Int,
    ) {
        val totalAudioLen = pcm16Data.size.toLong()
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * 2

        val header = ByteArray(44)
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray())
        buffer.putInt(totalDataLen.toInt())
        buffer.put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray())
        buffer.putInt(16) // Subchunk1Size
        buffer.putShort(1.toShort()) // PCM
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate)
        buffer.putShort((channels * 2).toShort()) // BlockAlign
        buffer.putShort(16.toShort()) // BitsPerSample
        buffer.put("data".toByteArray())
        buffer.putInt(totalAudioLen.toInt())

        file.outputStream().use { output ->
            output.write(header)
            output.write(pcm16Data)
        }
    }
}
