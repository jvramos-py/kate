plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
}

repositories {
    mavenCentral()
}

kotlin {
    js {
        browser {
            commonWebpackConfig {
                outputFileName = "avatar.js"
                // Evita que o dev server abra o navegador do usuário; o frontend
                // deve aparecer somente na janela do Tauri.
                configDirectory = file("webpack.config.d")
            }
        }
        binaries.executable()
    }

    sourceSets {
        jsMain {
            dependencies {
                implementation(project(":shared"))
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
                implementation("org.jetbrains.kotlin:kotlin-dom-api-compat:2.4.21")

                // Versões fixadas: os externals em ThreeExternals.kt são escritos
                // contra estas APIs. Não atualizar sem revisar as declarações.
                implementation(npm("three", "0.180.0"))
                implementation(npm("@pixiv/three-vrm", "3.6.0"))
                implementation(npm("@tauri-apps/api", "2.9.0"))
            }
        }
    }
}
