package dev.notnull.config

import dev.notnull.KateLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

data class ConfigSnapshot(
    val botToken: String?,
    val verbose: Boolean,
    val runMode: String,
    val desktopWebSocketHost: String,
    val desktopWebSocketPort: Int,
    val desktopMaxResponseMs: Long,
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    val ollamaUrl: String,
    val ollamaModel: String,
    val llmProvider: String,
    val googleApiKey: String?,
    val googleModel: String,
    val ollamaSummaryModel: String,
    val ollamaEmbeddingModel: String,
    val searxngUrl: String,
    val whisperModelPath: String,
    val whisperCliPath: String,
    val piperVoicePath: String,
    val tinyVocaModelDir: String,
    val ttsProvider: String,
    val soundsDir: String,
    val introSoundPath: String,
    val audioInputDevice: String? = null,
)

@Serializable
private data class DesktopConfigFile(
    val llmProvider: String? = null,
    val googleApiKey: String? = null,
    val googleModel: String? = null,
    val ollamaModel: String? = null,
    val wsHost: String? = null,
    val wsPort: Int? = null,
    val audioInputDevice: String? = null,
)

object Config {
    const val TAURI_APP_IDENTIFIER = "dev.notnull.kate.avatar"
    const val CONFIG_FILE_NAME = "config.json"

    private val json =
        Json {
            ignoreUnknownKeys = true
        }
    private val reloadLock = Any()
    private val snapshot = AtomicReference(load())

    val botToken: String?
        get() = snapshot.get().botToken

    val verbose: Boolean
        get() = snapshot.get().verbose

    /** "discord" (padrão) ou "desktop". */
    val runMode: String
        get() = snapshot.get().runMode

    val desktopWebSocketHost: String
        get() = snapshot.get().desktopWebSocketHost

    val desktopWebSocketPort: Int
        get() = snapshot.get().desktopWebSocketPort

    /** Teto rígido para começar a responder, medido após a transcrição. */
    val desktopMaxResponseMs: Long
        get() = snapshot.get().desktopMaxResponseMs

    val databaseUrl: String
        get() = snapshot.get().databaseUrl

    val databaseUser: String
        get() = snapshot.get().databaseUser

    val databasePassword: String
        get() = snapshot.get().databasePassword

    val ollamaUrl: String
        get() = snapshot.get().ollamaUrl

    val ollamaModel: String
        get() = snapshot.get().ollamaModel

    /** `ollama` ou `google` (Google AI Studio / Gemini, padrão). */
    val llmProvider: String
        get() = snapshot.get().llmProvider

    val googleApiKey: String?
        get() = snapshot.get().googleApiKey

    val googleModel: String
        get() = snapshot.get().googleModel

    val ollamaSummaryModel: String
        get() = snapshot.get().ollamaSummaryModel

    val ollamaEmbeddingModel: String
        get() = snapshot.get().ollamaEmbeddingModel

    val searxngUrl: String
        get() = snapshot.get().searxngUrl

    val whisperModelPath: String
        get() = snapshot.get().whisperModelPath

    val whisperCliPath: String
        get() = snapshot.get().whisperCliPath

    val piperVoicePath: String
        get() = snapshot.get().piperVoicePath

    val tinyVocaModelDir: String
        get() = snapshot.get().tinyVocaModelDir

    /** "auto" (padrão: tiny-voca-ptbr com fallback para piper) ou "piper". */
    val ttsProvider: String
        get() = snapshot.get().ttsProvider

    val soundsDir: String
        get() = snapshot.get().soundsDir

    val introSoundPath: String
        get() = snapshot.get().introSoundPath

    val audioInputDevice: String?
        get() = snapshot.get().audioInputDevice

    fun current(): ConfigSnapshot = snapshot.get()

    fun reload(
        env: (String) -> String? = System::getenv,
        dotenvPath: Path = Path.of(".env"),
        configPath: Path = resolveConfigPath(env = env),
    ): ConfigSnapshot =
        synchronized(reloadLock) {
            val next = load(env = env, dotenvPath = dotenvPath, configPath = configPath)
            snapshot.set(next)
            next
        }

    fun resolveConfigPath(
        osName: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        userHome: String = System.getProperty("user.home").orEmpty(),
    ): Path {
        val os = osName.lowercase()
        return when {
            os.contains("win") -> {
                val appData = env("APPDATA")?.trim()?.takeIf { it.isNotEmpty() }
                if (appData != null) {
                    Path.of(appData, TAURI_APP_IDENTIFIER, CONFIG_FILE_NAME)
                } else {
                    Path.of(userHome, "AppData", "Roaming", TAURI_APP_IDENTIFIER, CONFIG_FILE_NAME)
                }
            }

            os.contains("mac") || os.contains("darwin") -> {
                Path.of(userHome, "Library", "Application Support", TAURI_APP_IDENTIFIER, CONFIG_FILE_NAME)
            }

            else -> {
                val xdgDataHome = env("XDG_DATA_HOME")?.trim()?.takeIf { it.isNotEmpty() }
                if (xdgDataHome != null) {
                    Path.of(xdgDataHome, TAURI_APP_IDENTIFIER, CONFIG_FILE_NAME)
                } else {
                    Path.of(userHome, ".local", "share", TAURI_APP_IDENTIFIER, CONFIG_FILE_NAME)
                }
            }
        }
    }

    fun load(
        env: (String) -> String? = System::getenv,
        dotenvPath: Path = Path.of(".env"),
        configPath: Path = resolveConfigPath(env = env),
    ): ConfigSnapshot {
        val dotenv = parseDotEnv(dotenvPath)
        val desktopConfig = parseDesktopConfig(configPath)

        fun shellOrNull(name: String): String? = env(name)?.trim()?.takeIf { it.isNotEmpty() }

        fun dotenvOrNull(name: String): String? = dotenv[name]?.trim()?.takeIf { it.isNotEmpty() }

        fun resolveEnvOnly(
            name: String,
            default: String,
        ): String = shellOrNull(name) ?: dotenvOrNull(name) ?: default

        fun resolveString(
            envName: String,
            configValue: String?,
            default: String,
        ): String =
            shellOrNull(envName)
                ?: configValue?.trim()?.takeIf { it.isNotEmpty() }
                ?: dotenvOrNull(envName)
                ?: default

        fun resolvePort(
            envName: String,
            configValue: Int?,
            default: Int,
        ): Int =
            shellOrNull(envName)?.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: configValue?.takeIf { it in 1..65535 }
                ?: dotenvOrNull(envName)?.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: default

        val soundsDirValue = resolveEnvOnly("KATE_SOUNDS_DIR", "lavalink/sounds")
        val resolvedGoogleApiKey =
            (shellOrNull("GOOGLE_API_KEY") ?: shellOrNull("GEMINI_API_KEY") ?: shellOrNull("GOOGLE_AI_STUDIO_API_KEY"))
                ?: desktopConfig?.googleApiKey?.trim()?.takeIf { it.isNotEmpty() }
                ?: (dotenvOrNull("GOOGLE_API_KEY") ?: dotenvOrNull("GEMINI_API_KEY") ?: dotenvOrNull("GOOGLE_AI_STUDIO_API_KEY"))

        val resolvedAudioInputDevice =
            shellOrNull("KATE_AUDIO_INPUT_DEVICE")
                ?: desktopConfig?.audioInputDevice?.trim()?.takeIf { it.isNotEmpty() }
                ?: dotenvOrNull("KATE_AUDIO_INPUT_DEVICE")

        return ConfigSnapshot(
            botToken = shellOrNull("BOT_TOKEN") ?: dotenvOrNull("BOT_TOKEN"),
            verbose = (shellOrNull("KATE_VERBOSE") ?: dotenvOrNull("KATE_VERBOSE"))?.lowercase() in setOf("1", "true", "yes", "on"),
            runMode = resolveEnvOnly("KATE_RUN_MODE", "discord").lowercase(),
            desktopWebSocketHost = resolveString("KATE_DESKTOP_WS_HOST", desktopConfig?.wsHost, "localhost"),
            desktopWebSocketPort = resolvePort("KATE_DESKTOP_WS_PORT", desktopConfig?.wsPort, 8765),
            desktopMaxResponseMs =
                (shellOrNull("KATE_DESKTOP_MAX_RESPONSE_MS") ?: dotenvOrNull("KATE_DESKTOP_MAX_RESPONSE_MS"))?.toLongOrNull() ?: 15_000L,
            databaseUrl = resolveEnvOnly("KATE_DB_URL", "jdbc:postgresql://localhost:5432/kate"),
            databaseUser = resolveEnvOnly("KATE_DB_USER", "kate"),
            databasePassword = resolveEnvOnly("KATE_DB_PASSWORD", "kate"),
            ollamaUrl = resolveEnvOnly("OLLAMA_URL", "http://localhost:11434"),
            ollamaModel = resolveString("OLLAMA_MODEL", desktopConfig?.ollamaModel, "kate"),
            llmProvider = resolveString("KATE_LLM_PROVIDER", desktopConfig?.llmProvider, "google").lowercase(),
            googleApiKey = resolvedGoogleApiKey,
            googleModel = resolveString("GOOGLE_MODEL", desktopConfig?.googleModel, "gemini-3.5-flash-lite"),
            ollamaSummaryModel = resolveEnvOnly("OLLAMA_SUMMARY_MODEL", "gemma4:e4b"),
            ollamaEmbeddingModel = resolveEnvOnly("OLLAMA_EMBEDDING_MODEL", "embeddinggemma:latest"),
            searxngUrl = resolveEnvOnly("SEARXNG_URL", "http://localhost:8080"),
            whisperModelPath = resolveEnvOnly("WHISPER_MODEL_PATH", "models/ggml-base.bin"),
            whisperCliPath = resolveEnvOnly("WHISPER_CLI_PATH", "/usr/bin/whisper-cli"),
            piperVoicePath = resolveEnvOnly("PIPER_VOICE_PATH", "src/main/resources/voices/pt_BR-dii-high.onnx"),
            tinyVocaModelDir = resolveEnvOnly("KATE_TINY_VOCA_DIR", "models/tiny-voca-ptbr"),
            ttsProvider = resolveEnvOnly("KATE_TTS_PROVIDER", "auto").lowercase(),
            soundsDir = soundsDirValue,
            introSoundPath = resolveEnvOnly("KATE_INTRO_SOUND", "$soundsDirValue/voce-nao-tem-aura.mp3"),
            audioInputDevice = resolvedAudioInputDevice,
        )
    }

    private fun parseDotEnv(path: Path): Map<String, String> {
        if (!Files.isRegularFile(path)) return emptyMap()
        return runCatching {
            Files
                .readAllLines(path)
                .mapNotNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) return@mapNotNull null
                    val separator = trimmed.indexOf('=')
                    if (separator <= 0) return@mapNotNull null
                    val key = trimmed.substring(0, separator).trim()
                    val value =
                        trimmed
                            .substring(separator + 1)
                            .trim()
                            .trim('"', '\'')
                    key.takeIf { it.isNotBlank() }?.let { it to value }
                }.toMap()
        }.getOrElse { error ->
            KateLog.warn { "⚠️ [CONFIG] Não foi possível ler $path: ${error.message}" }
            emptyMap()
        }
    }

    private fun parseDesktopConfig(path: Path): DesktopConfigFile? {
        if (!Files.isRegularFile(path)) return null
        return runCatching {
            val raw = Files.readString(path)
            if (raw.isBlank()) return null
            json.decodeFromString<DesktopConfigFile>(raw)
        }.getOrElse { error ->
            KateLog.warn { "⚠️ [CONFIG] Não foi possível ler $path: ${error.message}" }
            null
        }
    }
}
