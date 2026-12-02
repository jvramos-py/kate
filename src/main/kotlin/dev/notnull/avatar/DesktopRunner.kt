package dev.notnull.avatar

import dev.notnull.KateLog
import dev.notnull.audio.LocalAudioPlayer
import dev.notnull.audio.LocalMicrophone
import dev.notnull.audio.Speaker
import dev.notnull.audio.WhisperClient
import dev.notnull.config.Config
import dev.notnull.config.ConfigSnapshot
import dev.notnull.llm.LlmClient
import dev.notnull.llm.OllamaClient
import dev.notnull.llm.ResponseFormatter
import dev.notnull.llm.ResponseMode
import dev.notnull.rag.GameDetector
import dev.notnull.rag.HistoryStore
import dev.notnull.rag.RagClient
import dev.notnull.rag.RagContext
import dev.notnull.rag.VectorClient
import dev.notnull.shared.EmotionTags
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

/**
 * Modo de execução sem Discord: microfone local, TTS local e avatar 3D via WebSocket.
 * Reaproveita integralmente o pipeline de IA usado pelo bot, com teto de latência.
 */
class DesktopRunner(
    private val llm: LlmClient,
    private val ollamaClient: OllamaClient,
    private val vectorClient: VectorClient,
    private val ragClient: RagClient,
    private val whisperClient: WhisperClient,
    private val speaker: Speaker,
    private val avatar: AvatarWebSocketServer,
) {
    private val player = LocalAudioPlayer()
    private val backgroundScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val historyMutex = Mutex()
    private var fallbackSpeechFile: File? = null

    @Volatile
    private var lastResponseFinishedAt: Long = 0L

    private val isSpeaking = AtomicBoolean(false)

    @Volatile
    private var activeAudioInputDevice: String? = Config.audioInputDevice

    private val microphone =
        LocalMicrophone(
            whisperClient = whisperClient,
            isSpeakingProvider = { isSpeaking.get() || player.isPlaying() },
            onSpeechRecognized = ::handleSpeech,
            initialDeviceName = activeAudioInputDevice,
        )

    fun onConfigReloaded(snapshot: ConfigSnapshot) {
        if (snapshot.audioInputDevice != activeAudioInputDevice) {
            activeAudioInputDevice = snapshot.audioInputDevice
            KateLog.info {
                "🎤 [DESKTOP] Alterando entrada de áudio para: ${activeAudioInputDevice ?: "padrão do sistema"}"
            }
            microphone.restart(activeAudioInputDevice)
        }
    }

    suspend fun start() {
        try {
            avatar.start()
            fallbackSpeechFile =
                withContext(Dispatchers.IO) {
                    speaker.generateSpeech(FALLBACK_TEXT, "kate_desktop_fallback.wav", "thinking")
                }
            if (fallbackSpeechFile == null) {
                KateLog.warn { "⚠️ [DESKTOP] Não foi possível pré-sintetizar a resposta fallback" }
            }
            microphone.start()
            KateLog.debug { "🖥️ [DESKTOP] Modo desktop ativo. Diga \"Kate, ...\" para conversar." }
            awaitCancellation()
        } finally {
            KateLog.info { "🛑 [DESKTOP] Encerrando modo desktop e liberando recursos..." }
            runCatching { microphone.stop() }
            runCatching { avatar.stop() }
            backgroundScope.cancel()
        }
    }

    private suspend fun handleSpeech(text: String) {
        if (isSpeaking.get()) {
            KateLog.debug { "🔇 [DESKTOP] Ignorando captura enquanto Kate está falando: $text" }
            return
        }

        val startedAt = System.currentTimeMillis()
        KateLog.info { "🎤 [DESKTOP] Ouvi: $text" }

        val cleanText =
            when (val decision = DesktopConversationPolicy.evaluate(text, startedAt, lastResponseFinishedAt)) {
                DesktopConversationPolicy.SpeechDecision.Ignore -> {
                    KateLog.debug { "[DEBUG] Fala ignorada (fora da janela ativa ou alucinação de silêncio)." }
                    return
                }

                DesktopConversationPolicy.SpeechDecision.CloseSession -> {
                    lastResponseFinishedAt = 0L
                    avatar.send(EmotionTags.DEFAULT, 0f)
                    KateLog.info { "👋 [DESKTOP] Janela de conversa encerrada por despedida." }
                    return
                }

                is DesktopConversationPolicy.SpeechDecision.Process -> {
                    if (decision.triggeredByActiveWindow) {
                        KateLog.debug { "💬 [DESKTOP] Continuando conversa na janela ativa sem wake word." }
                    }
                    decision.text
                }
            }

        avatar.send("thinking", 0f)

        val deadline = startedAt + Config.desktopMaxResponseMs
        try {
            var context: String? = null
            var ragContext: RagContext? = null
            coroutineScope {
                val contextDeferred =
                    async(Dispatchers.IO) {
                        vectorClient.getChatDocument(COLLECTION_ID)?.first
                    }
                val ragDeferred =
                    async {
                        when {
                            GameDetector.detect(cleanText) == null -> {
                                KateLog.debug { "⚡ [DESKTOP] RAG pulado: nenhum jogo detectado" }
                                null
                            }

                            System.currentTimeMillis() + RAG_SKIP_MARGIN_MS >= deadline -> {
                                KateLog.debug { "⚡ [DESKTOP] RAG pulado: pouco tempo para responder" }
                                null
                            }

                            else -> {
                                ragClient.retrieve(cleanText, ResponseMode.VOICE)
                            }
                        }
                    }
                context = contextDeferred.await()
                ragContext = ragDeferred.await()
            }
            KateLog.debug { "⏱️ [DESKTOP] contexto+RAG: ${elapsed(startedAt)}ms" }

            val llmBudget =
                (deadline - System.currentTimeMillis() - TTS_RESERVE_MS - SAFETY_MARGIN_MS)
                    .coerceAtLeast(MIN_LLM_MS)
            val response =
                withTimeout(llmBudget.milliseconds) {
                    llm.generateResponse(
                        prompt = cleanText,
                        context = context,
                        knowledgeContext = ragContext?.prompt,
                        mode = ResponseMode.VOICE,
                    )
                }
            KateLog.debug { "⏱️ [DESKTOP] LLM: ${elapsed(startedAt)}ms" }

            val (emotion, cleanResponse) = EmotionTags.parse(response)
            val speechText = ResponseFormatter.format(cleanResponse, ragContext, ResponseMode.VOICE)
            KateLog.info { "🗣️ [DESKTOP] [$emotion] $cleanResponse" }
            avatar.send(emotion, 0f)
            queueHistory(cleanText, cleanResponse)

            val speechFile = speaker.generateSpeech(speechText, "kate_desktop_${System.currentTimeMillis()}.wav", emotion)
            KateLog.debug { "⏱️ [DESKTOP] TTS: ${elapsed(startedAt)}ms" }
            speak(speechFile, emotion)
            KateLog.info { "🔊 [DESKTOP] Resposta final: $speechText (${elapsed(startedAt)}ms)" }
        } catch (_: TimeoutCancellationException) {
            KateLog.warn { "⚠️ [DESKTOP] Limite de ${Config.desktopMaxResponseMs}ms atingido; usando fallback" }
            avatar.send("thinking", 0f)
            queueHistory(cleanText, FALLBACK_TEXT)
            speak(fallbackSpeechFile, "thinking")
            KateLog.info { "🔊 [DESKTOP] Resposta final (fallback): $FALLBACK_TEXT (${elapsed(startedAt)}ms)" }
        } catch (e: Exception) {
            KateLog.error { "❌ Erro ao responder no modo desktop: ${e.message}" }
            e.printStackTrace()
            avatar.send("thinking", 0f)
            speak(fallbackSpeechFile, "thinking")
            KateLog.info { "🔊 [DESKTOP] Resposta final (fallback): $FALLBACK_TEXT (${elapsed(startedAt)}ms)" }
        }
        KateLog.debug { "⏱️ [DESKTOP] total até falar: ${elapsed(startedAt)}ms" }
    }

    private suspend fun speak(
        file: File?,
        emotion: String,
    ) {
        isSpeaking.set(true)
        try {
            if (file != null && file.exists()) {
                player.play(file) { mouth -> avatar.send(emotion, mouth) }
            } else {
                KateLog.error { "❌ Falha ao sintetizar voz da Kate" }
                avatar.send(emotion, 0f)
            }
            avatar.send(EmotionTags.DEFAULT, 0f)
            delay(POST_SPEECH_COOLDOWN_MS.milliseconds)
            lastResponseFinishedAt = System.currentTimeMillis()
        } finally {
            isSpeaking.set(false)
        }
    }

    private fun queueHistory(
        userText: String,
        kateText: String,
    ) {
        backgroundScope.launch {
            runCatching {
                historyMutex.withLock {
                    HistoryStore.append(
                        collectionId = COLLECTION_ID,
                        entries = listOf("Usuário" to userText, "Kate" to kateText),
                        ollamaClient = ollamaClient,
                        vectorClient = vectorClient,
                    )
                }
            }.onFailure { KateLog.error { "❌ Erro ao salvar histórico: ${it.message}" } }
        }
    }

    private fun elapsed(startedAt: Long): Long = System.currentTimeMillis() - startedAt

    private companion object {
        const val COLLECTION_ID = "desktop"
        const val FALLBACK_TEXT = "Tô pensando, me dá um segundo."
        const val RAG_SKIP_MARGIN_MS = 6_000L
        const val TTS_RESERVE_MS = 2_000L
        const val SAFETY_MARGIN_MS = 300L
        const val MIN_LLM_MS = 1_500L
        const val POST_SPEECH_COOLDOWN_MS = 300L
    }
}
