package dev.notnull.audio

import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TinyVocaTest {
    @Test
    fun `normalizes numbers, money, time and dates in pt-BR`() {
        val normalized = DizionePtBr.normalize("Paguei R$ 15,50 às 10h30 no dia 01/05/2026 com 10% de desconto.")
        assertTrue(normalized.contains("quinze reais e cinquenta centavos"), normalized)
        assertTrue(normalized.contains("dez horas e trinta minutos"), normalized)
        assertTrue(normalized.contains("primeiro de maio de dois mil e vinte e seis"), normalized)
        assertTrue(normalized.contains("dez por cento"), normalized)
    }

    @Test
    fun `phonemize wraps with bos, eos and preserves terminal punctuation`() {
        val res = DizionePtBr.phonemize("Oi, tudo bem")
        assertEquals(res.tokens.size, res.stress.size)
        assertEquals(1L, res.tokens.first()) // <bos>
        assertEquals(2L, res.tokens.last()) // <eos>
        val dotId = DizionePtBr.DEFAULT_SYMBOLS.indexOf(".").toLong()
        assertEquals(dotId, res.tokens[res.tokens.size - 2])
        assertTrue(res.stress.any { it == 1L })
    }

    @Test
    fun `prosody mapping covers all Kate emotions`() {
        assertEquals(TinyVocaEngine.ProsodyParams(1.00f, 0.00f, 1.00f), TinyVocaEngine.prosodyForEmotion("neutral"))
        assertEquals(TinyVocaEngine.ProsodyParams(1.04f, 0.035f, 1.18f), TinyVocaEngine.prosodyForEmotion("happy"))
        assertEquals(TinyVocaEngine.ProsodyParams(1.06f, 0.055f, 1.25f), TinyVocaEngine.prosodyForEmotion("surprised"))
        assertEquals(TinyVocaEngine.ProsodyParams(0.93f, -0.025f, 0.85f), TinyVocaEngine.prosodyForEmotion("sad"))
        assertEquals(TinyVocaEngine.ProsodyParams(1.05f, -0.015f, 1.15f), TinyVocaEngine.prosodyForEmotion("angry"))
        assertEquals(TinyVocaEngine.ProsodyParams(0.95f, -0.020f, 0.90f), TinyVocaEngine.prosodyForEmotion("sarcastic"))
        assertEquals(TinyVocaEngine.ProsodyParams(0.94f, 0.010f, 0.92f), TinyVocaEngine.prosodyForEmotion("thinking"))
    }

    @Test
    fun `floatToNormalizedPcm16 caps peak at 0_99`() {
        val loud = floatArrayOf(0.5f, -2.0f, 1.0f)
        val pcm = TinyVocaEngine.floatToNormalizedPcm16(loud)
        assertEquals(6, pcm.size)
        // Segundo sample (-2.0f) deve virar aproximadamente -0.99 * 32767 = -32439
        val s1 = ((pcm[3].toInt() shl 8) or (pcm[2].toInt() and 0xFF)).toShort()
        assertTrue(abs(s1.toInt()) <= 32445, "Expected peak <= 32445, got $s1")
        assertTrue(s1 < -32000, "Expected peak near -32439, got $s1")
    }

    @Test
    fun `resolveModelPaths prefers flat tiny-voca directory`() {
        val dir = Files.createTempDirectory("tiny-voca")
        try {
            val nestedDir = dir.resolve("onnx")
            Files.createDirectories(nestedDir)
            Files.writeString(nestedDir.resolve("model.onnx"), "nested")
            Files.writeString(nestedDir.resolve("model.json"), "{}")

            val flatOnnx = dir.resolve("model.onnx")
            val flatJson = dir.resolve("model.json")
            Files.writeString(flatOnnx, "flat")
            Files.writeString(flatJson, "{}")

            val resolved = TinyVocaEngine.resolveModelPaths(dir.toString())

            assertEquals(flatOnnx, resolved?.first)
            assertEquals(flatJson, resolved?.second)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `onnx synthesis produces non-empty audio when model is present`() {
        if (!TinyVocaEngine.isAvailable()) return
        val pcm = TinyVocaEngine.synthesizePcm16("Olá! Tudo bem com você?", "happy")
        assertTrue(pcm.size > 4800, "Expected at least 0.1s of 24kHz PCM16 audio, got ${pcm.size} bytes")
    }
}
