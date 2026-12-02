package dev.notnull.config

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConfigTest {
    @TempDir
    lateinit var tempDir: Path

    @AfterEach
    fun resetGlobalConfig() {
        Config.reload()
    }

    @Test
    fun `resolveConfigPath uses XDG_DATA_HOME on Linux and falls back to local share`() {
        val withXdg =
            Config.resolveConfigPath(
                osName = "Linux",
                env = { key -> if (key == "XDG_DATA_HOME") "/custom/xdg" else null },
                userHome = "/home/kate",
            )
        assertEquals(
            Path.of("/custom/xdg", Config.TAURI_APP_IDENTIFIER, Config.CONFIG_FILE_NAME),
            withXdg,
        )

        val fallback =
            Config.resolveConfigPath(
                osName = "Linux",
                env = { null },
                userHome = "/home/kate",
            )
        assertEquals(
            Path.of("/home/kate", ".local", "share", Config.TAURI_APP_IDENTIFIER, Config.CONFIG_FILE_NAME),
            fallback,
        )
    }

    @Test
    fun `resolveConfigPath uses APPDATA on Windows and falls back to AppData Roaming`() {
        val withAppData =
            Config.resolveConfigPath(
                osName = "Windows 11",
                env = { key -> if (key == "APPDATA") "C:/Users/kate/AppData/Roaming" else null },
                userHome = "C:/Users/kate",
            )
        assertEquals(
            Path.of("C:/Users/kate/AppData/Roaming", Config.TAURI_APP_IDENTIFIER, Config.CONFIG_FILE_NAME),
            withAppData,
        )

        val fallback =
            Config.resolveConfigPath(
                osName = "Windows 11",
                env = { null },
                userHome = "C:/Users/kate",
            )
        assertEquals(
            Path.of("C:/Users/kate", "AppData", "Roaming", Config.TAURI_APP_IDENTIFIER, Config.CONFIG_FILE_NAME),
            fallback,
        )
    }

    @Test
    fun `precedence applies shell over config json over dotenv over defaults`() {
        val dotenvPath = tempDir.resolve(".env")
        Files.writeString(
            dotenvPath,
            """
            KATE_LLM_PROVIDER=ollama
            GOOGLE_API_KEY=dotenv-key
            GOOGLE_MODEL=gemini-dotenv
            OLLAMA_MODEL=ollama-dotenv
            KATE_DESKTOP_WS_HOST=127.0.0.1
            KATE_DESKTOP_WS_PORT=9001
            """.trimIndent(),
        )

        val configPath = tempDir.resolve("config.json")
        Files.writeString(
            configPath,
            """
            {
              "llmProvider": "google",
              "googleApiKey": "json-key",
              "googleModel": "gemini-json",
              "ollamaModel": "ollama-json",
              "wsHost": "0.0.0.0",
              "wsPort": 9002
            }
            """.trimIndent(),
        )

        // config.json overrides .env when shell does not set the variables
        val fromConfigJson =
            Config.load(
                env = { null },
                dotenvPath = dotenvPath,
                configPath = configPath,
            )
        assertEquals("google", fromConfigJson.llmProvider)
        assertEquals("json-key", fromConfigJson.googleApiKey)
        assertEquals("gemini-json", fromConfigJson.googleModel)
        assertEquals("ollama-json", fromConfigJson.ollamaModel)
        assertEquals("0.0.0.0", fromConfigJson.desktopWebSocketHost)
        assertEquals(9002, fromConfigJson.desktopWebSocketPort)

        // Explicit shell variables override config.json and .env
        val shellVars =
            mapOf(
                "KATE_LLM_PROVIDER" to "OLLAMA",
                "GEMINI_API_KEY" to "shell-key",
                "GOOGLE_MODEL" to "gemini-shell",
                "OLLAMA_MODEL" to "ollama-shell",
                "KATE_DESKTOP_WS_HOST" to "localhost",
                "KATE_DESKTOP_WS_PORT" to "9999",
            )
        val fromShell =
            Config.load(
                env = shellVars::get,
                dotenvPath = dotenvPath,
                configPath = configPath,
            )
        assertEquals("ollama", fromShell.llmProvider)
        assertEquals("shell-key", fromShell.googleApiKey)
        assertEquals("gemini-shell", fromShell.googleModel)
        assertEquals("ollama-shell", fromShell.ollamaModel)
        assertEquals("localhost", fromShell.desktopWebSocketHost)
        assertEquals(9999, fromShell.desktopWebSocketPort)
    }

    @Test
    fun `blank or omitted fields in config json fall back to dotenv and defaults`() {
        val dotenvPath = tempDir.resolve(".env")
        Files.writeString(
            dotenvPath,
            """
            GOOGLE_API_KEY=dotenv-key
            OLLAMA_MODEL=ollama-from-env
            KATE_DESKTOP_WS_PORT=8888
            """.trimIndent(),
        )

        val configPath = tempDir.resolve("config.json")
        Files.writeString(
            configPath,
            """
            {
              "llmProvider": "",
              "googleApiKey": "   ",
              "ollamaModel": ""
            }
            """.trimIndent(),
        )

        val snapshot =
            Config.load(
                env = { null },
                dotenvPath = dotenvPath,
                configPath = configPath,
            )
        assertEquals("google", snapshot.llmProvider)
        assertEquals("dotenv-key", snapshot.googleApiKey)
        assertEquals("gemini-3.5-flash-lite", snapshot.googleModel)
        assertEquals("ollama-from-env", snapshot.ollamaModel)
        assertEquals("localhost", snapshot.desktopWebSocketHost)
        assertEquals(8888, snapshot.desktopWebSocketPort)
    }

    @Test
    fun `missing or malformed config json falls back cleanly`() {
        val dotenvPath = tempDir.resolve(".env")
        Files.writeString(dotenvPath, "OLLAMA_MODEL=dotenv-only\n")

        val missing =
            Config.load(
                env = { null },
                dotenvPath = dotenvPath,
                configPath = tempDir.resolve("does-not-exist.json"),
            )
        assertEquals("dotenv-only", missing.ollamaModel)
        assertNull(missing.googleApiKey)

        val malformedPath = tempDir.resolve("malformed.json")
        Files.writeString(malformedPath, "{ not valid json")
        val malformed =
            Config.load(
                env = { null },
                dotenvPath = dotenvPath,
                configPath = malformedPath,
            )
        assertEquals("dotenv-only", malformed.ollamaModel)
        assertEquals("google", malformed.llmProvider)
    }

    @Test
    fun `reload updates active Config snapshot when config json changes on disk`() {
        val dotenvPath = tempDir.resolve(".env")
        val configPath = tempDir.resolve("config.json")
        Files.writeString(
            configPath,
            """
            {
              "llmProvider": "ollama",
              "ollamaModel": "kate-v1"
            }
            """.trimIndent(),
        )

        Config.reload(env = { null }, dotenvPath = dotenvPath, configPath = configPath)
        assertEquals("ollama", Config.llmProvider)
        assertEquals("kate-v1", Config.ollamaModel)

        Files.writeString(
            configPath,
            """
            {
              "llmProvider": "google",
              "googleApiKey": "new-key",
              "googleModel": "gemini-updated",
              "ollamaModel": "kate-v2"
            }
            """.trimIndent(),
        )

        val updated = Config.reload(env = { null }, dotenvPath = dotenvPath, configPath = configPath)
        assertEquals("google", updated.llmProvider)
        assertEquals("new-key", updated.googleApiKey)
        assertEquals("gemini-updated", updated.googleModel)
        assertEquals("kate-v2", Config.ollamaModel)
    }

    @Test
    fun `desktopMaxResponseMs defaults to 15000ms and respects override`() {
        val dotenvPath = tempDir.resolve(".env")
        val configPath = tempDir.resolve("config.json")

        val defaults =
            Config.load(
                env = { null },
                dotenvPath = dotenvPath,
                configPath = configPath,
            )
        assertEquals(15_000L, defaults.desktopMaxResponseMs)

        val overridden =
            Config.load(
                env = { key -> if (key == "KATE_DESKTOP_MAX_RESPONSE_MS") "18500" else null },
                dotenvPath = dotenvPath,
                configPath = configPath,
            )
        assertEquals(18_500L, overridden.desktopMaxResponseMs)
    }

    @Test
    fun `audioInputDevice follows shell over config json over dotenv precedence`() {
        val dotenvPath = tempDir.resolve(".env")
        Files.writeString(dotenvPath, "KATE_AUDIO_INPUT_DEVICE=Mic Dotenv\n")

        val configPath = tempDir.resolve("config.json")
        Files.writeString(configPath, """{"audioInputDevice": "Mic Json"}""")

        assertNull(
            Config
                .load(
                    env = { null },
                    dotenvPath = tempDir.resolve("missing.env"),
                    configPath = tempDir.resolve("missing.json"),
                ).audioInputDevice,
        )

        assertEquals(
            "Mic Json",
            Config
                .load(
                    env = { null },
                    dotenvPath = dotenvPath,
                    configPath = configPath,
                ).audioInputDevice,
        )

        assertEquals(
            "Mic Shell",
            Config
                .load(
                    env = { key -> if (key == "KATE_AUDIO_INPUT_DEVICE") "Mic Shell" else null },
                    dotenvPath = dotenvPath,
                    configPath = configPath,
                ).audioInputDevice,
        )
    }
}
