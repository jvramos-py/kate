package dev.notnull

import dev.notnull.audio.Speaker
import dev.notnull.audio.VoiceAudioProvider
import dev.notnull.audio.VoiceAudioReceiver
import dev.notnull.audio.WakeWordMatcher
import dev.notnull.audio.WhisperClient
import dev.notnull.avatar.AvatarWebSocketServer
import dev.notnull.avatar.DesktopRunner
import dev.notnull.avatar.ReloadConfigResult
import dev.notnull.config.Config
import dev.notnull.llm.LlmClient
import dev.notnull.llm.OllamaClient
import dev.notnull.llm.ReloadableLlmClient
import dev.notnull.llm.ResponseFormatter
import dev.notnull.llm.ResponseMode
import dev.notnull.rag.HistoryStore
import dev.notnull.rag.RagClient
import dev.notnull.rag.VectorClient
import dev.notnull.shared.EmotionTags
import discord4j.common.util.Snowflake
import discord4j.core.DiscordClient
import discord4j.core.event.domain.interaction.ApplicationCommandInteractionEvent
import discord4j.core.event.domain.message.MessageCreateEvent
import discord4j.core.`object`.entity.channel.MessageChannel
import discord4j.core.spec.AudioChannelJoinSpec
import discord4j.discordjson.json.ApplicationCommandRequest
import discord4j.gateway.intent.Intent
import discord4j.gateway.intent.IntentSet
import discord4j.voice.VoiceConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.reactor.awaitSingle
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.reactor.mono
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import moe.kyokobot.libdave.natives.DaveNativeBindings
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// AudioReceiver é deprecated no Discord4J porque o Discord não oferece suporte oficial
// à recepção de áudio por bots. Não existe substituto na biblioteca.
@Suppress("DEPRECATION")
fun main(args: Array<String>): Unit =
    runBlocking {
        KateLog.configure(args)
        val ollamaClient = OllamaClient()
        val llm = ReloadableLlmClient(ollamaClient)
        val activeLlm = llm.currentConfig()
        KateLog.info {
            "Kate iniciada | modo=${Config.runMode} | llm=${activeLlm.activeProvider} | " +
                "fallbackOllama=${activeLlm.fallbackEnabled}"
        }
        val vectorClient = VectorClient()
        val ragClient = RagClient(ollamaClient, vectorClient)
        val whisperClient =
            WhisperClient(
                modelPath = Config.whisperModelPath,
                whisperCliPath = Config.whisperCliPath,
            )
        val speakerService =
            Speaker(
                outputDir = Config.soundsDir,
            )
        KateLog.debug { "🔊 [TTS] tiny-voca-ptbr ativo (24 kHz, loudnorm -16 LUFS)" }

        if (Config.runMode == "desktop") {
            var desktopRunner: DesktopRunner? = null
            val avatar =
                AvatarWebSocketServer(
                    onReloadConfig = {
                        val snapshot = withContext(Dispatchers.IO) { Config.reload() }
                        val active = llm.reload(snapshot)
                        desktopRunner?.onConfigReloaded(snapshot)
                        ReloadConfigResult(
                            provider = active.activeProvider,
                            fallbackEnabled = active.fallbackEnabled,
                            googleModel = active.googleModel,
                            ollamaModel = active.ollamaModel,
                        )
                    },
                )
            try {
                desktopRunner =
                    DesktopRunner(
                        llm = llm,
                        ollamaClient = ollamaClient,
                        vectorClient = vectorClient,
                        ragClient = ragClient,
                        whisperClient = whisperClient,
                        speaker = speakerService,
                        avatar = avatar,
                    )
                desktopRunner.start()
            } finally {
                llm.close()
            }
            return@runBlocking
        }

        configureDave()

        val botToken =
            Config.botToken
                ?: error("Defina a variável de ambiente BOT_TOKEN antes de iniciar a Kate.")

        val voiceAudioProvider = VoiceAudioProvider()

        val activeVoiceConnections = ConcurrentHashMap<Long, VoiceConnection>()
        val activeTextChannels = ConcurrentHashMap<Long, MessageChannel>()

        val gateway =
            DiscordClient
                .create(botToken)
                .gateway()
                .setEnabledIntents(IntentSet.nonPrivileged().or(IntentSet.of(Intent.MESSAGE_CONTENT)))
                .login()
                .awaitSingle()

        val joinCommand =
            ApplicationCommandRequest
                .builder()
                .name("join")
                .description("Faz a Kate entrar no seu canal de voz para trocar uma ideia")
                .build()

        val leaveCommand =
            ApplicationCommandRequest
                .builder()
                .name("leave")
                .description("Faz a Kate sair do seu canal de voz")
                .build()

        val discordClient = gateway.restClient
        val applicationId = discordClient.applicationId.awaitSingle()

        discordClient.applicationService
            .bulkOverwriteGlobalApplicationCommand(applicationId, listOf(joinCommand, leaveCommand))
            .doOnNext { KateLog.debug { "✅ [Discord] Comandos registrados" } }
            .then()
            .awaitSingleOrNull()

        gateway
            .on(MessageCreateEvent::class.java)
            .flatMap { event ->
                mono {
                    val collectionId = event.message.channelId.asString()
                    handleMessage(event, llm, ollamaClient, vectorClient, ragClient, collectionId)
                }
            }.doOnError { it.printStackTrace() }
            .subscribe()

        gateway
            .on(ApplicationCommandInteractionEvent::class.java)
            .flatMap { event ->
                mono {
                    when {
                        event.commandName.equals("leave", ignoreCase = true) -> {
                            val guildId =
                                event.interaction.guildId
                                    .map { it.asLong() }
                                    .orElse(null)
                            if (guildId != null) {
                                activeVoiceConnections.remove(guildId)?.disconnect()?.subscribe()
                                activeTextChannels.remove(guildId)
                            }
                            voiceAudioProvider.clearQueue()
                            event.reply("Beleza, vou sair.").awaitSingleOrNull()
                        }

                        event.commandName.equals("join", ignoreCase = true) -> {
                            val guildId =
                                event.interaction.guildId
                                    .map { it.asLong() }
                                    .orElse(null)
                                    ?: return@mono
                            val member = event.user.asMember(Snowflake.of(guildId)).awaitSingle()
                            val voiceState = member.voiceState.awaitSingleOrNull()
                            val voiceChannel = voiceState?.channel?.awaitSingleOrNull()

                            if (voiceChannel == null) {
                                event
                                    .reply("Ei, você precisa estar conectado em um canal de voz para eu entrar!")
                                    .awaitSingleOrNull()
                                return@mono
                            }

                            event.interaction.channel.awaitSingleOrNull()?.let { channel ->
                                activeTextChannels[guildId] = channel
                            }

                            val collectionId = "voice_$guildId"
                            val voiceReceiver =
                                createVoiceReceiver(
                                    guildId = guildId,
                                    collectionId = collectionId,
                                    llm = llm,
                                    ollamaClient = ollamaClient,
                                    vectorClient = vectorClient,
                                    ragClient = ragClient,
                                    speakerService = speakerService,
                                    voiceAudioProvider = voiceAudioProvider,
                                    whisperClient = whisperClient,
                                    activeTextChannels = activeTextChannels,
                                )

                            val voiceConnection =
                                voiceChannel
                                    .join(
                                        AudioChannelJoinSpec
                                            .builder()
                                            .provider(voiceAudioProvider)
                                            .receiver(voiceReceiver)
                                            .selfDeaf(false)
                                            .selfMute(false)
                                            .build(),
                                    ).awaitSingle()

                            activeVoiceConnections[guildId] = voiceConnection

                            val introFile = File(Config.introSoundPath)
                            if (introFile.exists()) {
                                voiceAudioProvider.playFile(introFile)
                            }

                            event.reply("Opa! Tô na área ouvindo e pronta pra falar!").awaitSingleOrNull()
                        }
                    }
                }
            }.doOnError { it.printStackTrace() }
            .subscribe()

        gateway.onDisconnect().awaitSingle()
    }

private fun configureDave() {
    try {
        DaveNativeBindings.inst().daveSetLogSink { severity, file, line, message ->
            KateLog.debug { "[DAVE][$severity] $file:$line $message" }
        }
        val protocolVersion = DaveNativeBindings.inst().daveMaxSupportedProtocolVersion()
        KateLog.debug { "✅ [DAVE] Log nativo habilitado, protocolo=$protocolVersion" }
    } catch (t: Throwable) {
        KateLog.error { "❌ [DAVE] Falha ao inicializar libdave: ${t.message}" }
        t.printStackTrace()
    }
}

private fun createVoiceReceiver(
    guildId: Long,
    collectionId: String,
    llm: LlmClient,
    ollamaClient: OllamaClient,
    vectorClient: VectorClient,
    ragClient: RagClient,
    speakerService: Speaker,
    voiceAudioProvider: VoiceAudioProvider,
    whisperClient: WhisperClient,
    activeTextChannels: ConcurrentHashMap<Long, MessageChannel>,
): VoiceAudioReceiver =
    VoiceAudioReceiver(
        whisperClient = whisperClient,
        isBotSpeakingProvider = voiceAudioProvider::isPlaying,
    ) { _, userSpeech ->
        KateLog.debug { "🎤 [VOZ] Detectado no canal de voz: $userSpeech" }

        if (!WakeWordMatcher.isCalled(userSpeech)) {
            KateLog.debug { "[DEBUG] Fala não chamou pela Kate. Ignorando." }
            return@VoiceAudioReceiver
        }

        try {
            val context = vectorClient.getChatDocument(collectionId)?.first

            KateLog.debug { "🧠 [VOZ] Gerando resposta da Kate para: $userSpeech" }
            val ragContext = ragClient.retrieve(userSpeech, ResponseMode.VOICE)
            val response =
                llm.generateResponse(
                    prompt = userSpeech,
                    context = context,
                    knowledgeContext = ragContext?.prompt,
                    mode = ResponseMode.VOICE,
                )
            val (emotion, cleanResponse) = EmotionTags.parse(response)
            val displayResponse = ResponseFormatter.format(cleanResponse, ragContext, ResponseMode.VOICE)
            KateLog.debug { "🗣️ [VOZ] Resposta da Kate [$emotion]: $cleanResponse" }

            HistoryStore.append(collectionId, "Usuário", userSpeech, ollamaClient, vectorClient)
            HistoryStore.append(collectionId, "Kate", cleanResponse, ollamaClient, vectorClient)

            activeTextChannels[guildId]?.createMessage("🎙️ **Kate:** $displayResponse")?.subscribe()

            val speechFile =
                speakerService.generateSpeech(
                    displayResponse,
                    "kate_voice_${System.currentTimeMillis()}.wav",
                    emotion,
                )
            if (speechFile != null) {
                voiceAudioProvider.playFile(speechFile)
            } else {
                KateLog.error { "❌ Falha ao sintetizar voz da Kate" }
            }
        } catch (e: Exception) {
            if (e is CancellationException) {
                currentCoroutineContext().ensureActive()
            }
            KateLog.error { "❌ Erro ao responder por voz: ${e.message}" }
            e.printStackTrace()
        }
    }

suspend fun handleMessage(
    event: MessageCreateEvent,
    llm: LlmClient,
    ollamaClient: OllamaClient,
    vectorClient: VectorClient,
    ragClient: RagClient,
    collectionId: String,
) {
    val content = event.message.content
    val channel = event.message.channel.awaitSingle()
    val author = event.message.author.orElse(null) ?: return
    if (author.isBot) return

    val isKateCalled = WakeWordMatcher.isCalled(content)

    val context =
        if (isKateCalled) {
            vectorClient.getChatDocument(collectionId)?.first.also { chatContext ->
                if (chatContext != null) {
                    KateLog.debug { "[DEBUG] Contexto único recuperado: ${chatContext.take(100)}..." }
                }
            }
        } else {
            null
        }

    var response: String? = null
    var displayResponse: String? = null
    if (isKateCalled) {
        val ragContext = ragClient.retrieve(content, ResponseMode.TEXT)
        response =
            llm.generateResponse(
                prompt = content,
                context = context,
                knowledgeContext = ragContext?.prompt,
                mode = ResponseMode.TEXT,
            )
        val (_, cleanResponse) = EmotionTags.parse(response)
        response = cleanResponse
        displayResponse = ResponseFormatter.format(cleanResponse, ragContext, ResponseMode.TEXT)
    }

    if (displayResponse != null) {
        channel.createMessage(displayResponse).awaitSingle()
        KateLog.debug { "[DEBUG] Respondendo $content com $response" }
    }

    HistoryStore.append(collectionId, author.username, content, ollamaClient, vectorClient)
    if (response != null) {
        HistoryStore.append(collectionId, "Kate", response, ollamaClient, vectorClient)
    }
}
