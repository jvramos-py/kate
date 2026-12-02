import org.gradle.api.tasks.JavaExec

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

group = "dev.notnull"
version = "1.0.0"

val ktorVersion = "3.6.1"
val discord4jVersion = "3.3.3"
val exposedVersion = "0.61.0"
val coroutinesVersion = "1.11.0"
val serializationVersion = "1.13.0"
val libdaveVersion = "0.2.0"

repositories {
    mavenCentral()
    maven("https://m2.dv8tion.net/releases")
}

dependencies {
    implementation(project(":shared"))

    implementation("com.discord4j:discord4j-core:$discord4jVersion")
    implementation("com.discord4j:discord4j-voice:$discord4jVersion")
    implementation("moe.kyokobot.libdave:impl-jni:$libdaveVersion")
    runtimeOnly("moe.kyokobot.libdave:natives-linux-x86-64:$libdaveVersion")
    runtimeOnly("moe.kyokobot.libdave:natives-linux-musl-x86-64:$libdaveVersion")

    implementation("io.ktor:ktor-client-cio:$ktorVersion")
    implementation("io.ktor:ktor-client-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")

    // Servidor WebSocket usado pelo modo desktop (avatar 3D no Godot).
    implementation("io.ktor:ktor-server-core:$ktorVersion")
    implementation("io.ktor:ktor-server-host-common:$ktorVersion")
    implementation("io.ktor:ktor-server-cio:$ktorVersion")
    implementation("io.ktor:ktor-server-websockets:$ktorVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-reactor:$coroutinesVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:$serializationVersion")

    implementation("ch.qos.logback:logback-classic:1.6.8")
    implementation("org.postgresql:postgresql:42.7.14")
    implementation("org.jetbrains.exposed:exposed-core:$exposedVersion")
    implementation("org.jetbrains.exposed:exposed-jdbc:$exposedVersion")
    implementation("com.pgvector:pgvector:0.1.6")

    implementation("io.github.jaredmdobson:concentus:1.0.2")
    implementation("org.jsoup:jsoup:1.24.1")

    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("dev.notnull.MainKt")
}

// O Gradle não carrega .env automaticamente. Carrega as variáveis do arquivo
// para as tarefas JavaExec (run, ingestRag), sem sobrescrever variáveis já
// exportadas no shell (ex.: KATE_RUN_MODE=desktop ./gradlew run).
val dotenvValues =
    rootDir
        .resolve(".env")
        .takeIf { it.exists() }
        ?.readLines()
        ?.mapNotNull { line ->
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
        }?.toMap()
        ?.filterKeys { System.getenv(it) == null }
        .orEmpty()

tasks.withType<JavaExec>().configureEach {
    environment(dotenvValues)
}

tasks.test {
    useJUnitPlatform()
}

ktlint {
    version.set("1.8.0")
}

tasks.register<JavaExec>("ingestRag") {
    group = "rag"
    description = "Baixa páginas da Fandom, gera chunks e embeddings no Postgres"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.notnull.rag.RagIngestKt")
}
