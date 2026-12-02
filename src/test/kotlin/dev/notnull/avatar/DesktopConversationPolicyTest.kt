package dev.notnull.avatar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopConversationPolicyTest {
    @Test
    fun `cleanTranscription discards blanks, punctuation, whisper markers, and hallucinations`() {
        assertNull(DesktopConversationPolicy.cleanTranscription(""))
        assertNull(DesktopConversationPolicy.cleanTranscription("   ...  "))
        assertNull(DesktopConversationPolicy.cleanTranscription("[BLANK_AUDIO]"))
        assertNull(DesktopConversationPolicy.cleanTranscription("(música)"))
        assertNull(DesktopConversationPolicy.cleanTranscription("♪ música ♪"))
        assertNull(DesktopConversationPolicy.cleanTranscription("Obrigado por assistir!"))
        assertNull(DesktopConversationPolicy.cleanTranscription("Legendas pela comunidade Amara.org"))
        assertNull(DesktopConversationPolicy.cleanTranscription("Nomes: Kate, Ana, João."))
        assertEquals("como funciona isso?", DesktopConversationPolicy.cleanTranscription("  [risos] como funciona isso?  "))
    }

    @Test
    fun `wake word is required outside active window`() {
        val outsideDecision =
            DesktopConversationPolicy.evaluate(
                rawText = "como funciona essa skill?",
                nowMs = 50_000L,
                lastResponseFinishedAt = 0L,
            )
        assertEquals(DesktopConversationPolicy.SpeechDecision.Ignore, outsideDecision)

        val expiredDecision =
            DesktopConversationPolicy.evaluate(
                rawText = "como funciona essa skill?",
                nowMs = 10_000L + DesktopConversationPolicy.ACTIVE_WINDOW_MS,
                lastResponseFinishedAt = 10_000L,
            )
        assertEquals(DesktopConversationPolicy.SpeechDecision.Ignore, expiredDecision)

        val wakeWordDecision =
            DesktopConversationPolicy.evaluate(
                rawText = "Kate, como funciona essa skill?",
                nowMs = 50_000L,
                lastResponseFinishedAt = 0L,
            )
        assertEquals(
            DesktopConversationPolicy.SpeechDecision.Process(
                text = "Kate, como funciona essa skill?",
                triggeredByActiveWindow = false,
            ),
            wakeWordDecision,
        )
    }

    @Test
    fun `active window accepts speech without wake word before 18s`() {
        val lastFinished = 10_000L
        val decision =
            DesktopConversationPolicy.evaluate(
                rawText = "e qual a melhor build pra isso?",
                nowMs = lastFinished + 17_999L,
                lastResponseFinishedAt = lastFinished,
            )
        assertEquals(
            DesktopConversationPolicy.SpeechDecision.Process(
                text = "e qual a melhor build pra isso?",
                triggeredByActiveWindow = true,
            ),
            decision,
        )
    }

    @Test
    fun `closing phrases close session only inside active window and when exact`() {
        val lastFinished = 20_000L
        val closingInputs =
            listOf(
                "obrigado",
                "Obrigada!",
                "valeu",
                "tchau",
                "Até mais!",
                "pode parar",
                "encerrar",
            )

        for (phrase in closingInputs) {
            assertEquals(
                DesktopConversationPolicy.SpeechDecision.CloseSession,
                DesktopConversationPolicy.evaluate(
                    rawText = phrase,
                    nowMs = lastFinished + 3_000L,
                    lastResponseFinishedAt = lastFinished,
                ),
                "Esperava CloseSession para \"$phrase\"",
            )

            assertEquals(
                DesktopConversationPolicy.SpeechDecision.Ignore,
                DesktopConversationPolicy.evaluate(
                    rawText = phrase,
                    nowMs = lastFinished + DesktopConversationPolicy.ACTIVE_WINDOW_MS,
                    lastResponseFinishedAt = lastFinished,
                ),
                "Esperava Ignore fora da janela para \"$phrase\"",
            )
        }

        val multiClause =
            DesktopConversationPolicy.evaluate(
                rawText = "obrigado, agora explica isso",
                nowMs = lastFinished + 3_000L,
                lastResponseFinishedAt = lastFinished,
            )
        assertEquals(
            DesktopConversationPolicy.SpeechDecision.Process(
                text = "obrigado, agora explica isso",
                triggeredByActiveWindow = true,
            ),
            multiClause,
        )
    }
}
