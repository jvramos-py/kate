pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        kotlin("jvm") version "2.4.21"
        kotlin("js") version "2.4.21"
        kotlin("multiplatform") version "2.4.21"
        kotlin("plugin.serialization") version "2.4.21"
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
rootProject.name = "kate"
include(":shared")
// O módulo web não é necessário na imagem Docker do bot.
if (file("avatar-js/build.gradle.kts").exists()) {
    include(":avatar-js")
}
