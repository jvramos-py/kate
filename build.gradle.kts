import org.gradle.api.tasks.JavaExec
import java.io.File
import java.util.Locale

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

group = "dev.notnull"
version = "0.1.3"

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
    implementation("com.microsoft.onnxruntime:onnxruntime:1.20.0")

    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("dev.notnull.MainKt")
}

// O arquivo .env é carregado diretamente por Config.kt para preservar a precedência:
// variáveis explícitas no shell > config.json (Tauri) > .env > valores padrão.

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

fun detectTauriTargetTriple(overrideTriple: String?): String {
    if (!overrideTriple.isNullOrBlank()) {
        return overrideTriple.trim()
    }
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
    val osArch = System.getProperty("os.arch").orEmpty().lowercase(Locale.ROOT)
    val arch =
        when (osArch) {
            "amd64", "x86_64" -> "x86_64"
            "aarch64", "arm64" -> "aarch64"
            else -> error("Arquitetura não suportada para sidecar Tauri: $osArch")
        }
    return when {
        osName.contains("win") -> "$arch-pc-windows-msvc"
        osName.contains("mac") || osName.contains("darwin") -> "$arch-apple-darwin"
        else -> "$arch-unknown-linux-gnu"
    }
}

fun windowsSidecarLauncherSource(): String =
    """
    use std::env;
    use std::ffi::c_void;
    use std::mem::size_of;
    use std::os::windows::io::AsRawHandle;
    use std::path::{Path, PathBuf};
    use std::process::{Command, ExitCode};
    use std::ptr::{null, null_mut};

    #[repr(C)]
    struct JobObjectBasicLimitInformation {
        per_process_user_time_limit: i64,
        per_job_user_time_limit: i64,
        limit_flags: u32,
        minimum_working_set_size: usize,
        maximum_working_set_size: usize,
        active_process_limit: u32,
        affinity: usize,
        priority_class: u32,
        scheduling_class: u32,
    }

    #[repr(C)]
    struct IoCounters {
        read_operation_count: u64,
        write_operation_count: u64,
        other_operation_count: u64,
        read_transfer_count: u64,
        write_transfer_count: u64,
        other_transfer_count: u64,
    }

    #[repr(C)]
    struct JobObjectExtendedLimitInformation {
        basic_limit_information: JobObjectBasicLimitInformation,
        io_info: IoCounters,
        process_memory_limit: usize,
        job_memory_limit: usize,
        peak_process_memory_used: usize,
        peak_job_memory_used: usize,
    }

    const JOB_OBJECT_EXTENDED_LIMIT_INFORMATION_CLASS: u32 = 9;
    const JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE: u32 = 0x0000_2000;

    #[link(name = "kernel32")]
    extern "system" {
        fn CreateJobObjectW(lp_job_attributes: *mut c_void, lp_name: *const u16) -> *mut c_void;
        fn SetInformationJobObject(
            h_job: *mut c_void,
            job_object_information_class: u32,
            lp_job_object_information: *const c_void,
            cb_job_object_information_length: u32,
        ) -> i32;
        fn AssignProcessToJobObject(h_job: *mut c_void, h_process: *mut c_void) -> i32;
        fn CloseHandle(h_object: *mut c_void) -> i32;
    }

    struct JobHandle(*mut c_void);

    impl Drop for JobHandle {
        fn drop(&mut self) {
            if !self.0.is_null() {
                unsafe {
                    CloseHandle(self.0);
                }
            }
        }
    }

    fn attach_kill_on_close_job(process_handle: *mut c_void) -> Option<JobHandle> {
        unsafe {
            let job = CreateJobObjectW(null_mut(), null());
            if job.is_null() {
                return None;
            }
            let info = JobObjectExtendedLimitInformation {
                basic_limit_information: JobObjectBasicLimitInformation {
                    per_process_user_time_limit: 0,
                    per_job_user_time_limit: 0,
                    limit_flags: JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
                    minimum_working_set_size: 0,
                    maximum_working_set_size: 0,
                    active_process_limit: 0,
                    affinity: 0,
                    priority_class: 0,
                    scheduling_class: 0,
                },
                io_info: IoCounters {
                    read_operation_count: 0,
                    write_operation_count: 0,
                    other_operation_count: 0,
                    read_transfer_count: 0,
                    write_transfer_count: 0,
                    other_transfer_count: 0,
                },
                process_memory_limit: 0,
                job_memory_limit: 0,
                peak_process_memory_used: 0,
                peak_job_memory_used: 0,
            };
            let ok = SetInformationJobObject(
                job,
                JOB_OBJECT_EXTENDED_LIMIT_INFORMATION_CLASS,
                (&info as *const JobObjectExtendedLimitInformation).cast::<c_void>(),
                size_of::<JobObjectExtendedLimitInformation>() as u32,
            );
            if ok == 0 {
                CloseHandle(job);
                return None;
            }
            let _ = AssignProcessToJobObject(job, process_handle);
            Some(JobHandle(job))
        }
    }

    fn has_lib_dir(dir: &Path) -> bool {
        dir.join("lib").is_dir()
    }

    fn resolve_backend_dir() -> Option<PathBuf> {
        if let Ok(env_dir) = env::var("KATE_BACKEND_DIR") {
            let path = PathBuf::from(env_dir);
            if has_lib_dir(&path) {
                return Some(path);
            }
        }

        let exe_dir = env::current_exe().ok()?.parent()?.to_path_buf();
        let candidates = [
            exe_dir.join("resources").join("backend"),
            exe_dir.join("..").join("resources").join("backend"),
            exe_dir.join("..").join("..").join("resources").join("backend"),
            exe_dir
                .join("..")
                .join("..")
                .join("..")
                .join("build")
                .join("install")
                .join("kate"),
        ];

        candidates.into_iter().find(|dir| has_lib_dir(dir))
    }

    fn resolve_java_bin() -> PathBuf {
        if let Ok(java_home) = env::var("JAVA_HOME") {
            let candidate = PathBuf::from(java_home).join("bin").join("java.exe");
            if candidate.is_file() {
                return candidate;
            }
        }
        PathBuf::from("java.exe")
    }

    fn main() -> ExitCode {
        let Some(backend_dir) = resolve_backend_dir() else {
            eprintln!("Erro: diretório de bibliotecas do backend Kate não encontrado.");
            return ExitCode::from(1);
        };

        let classpath = format!("{}\\*", backend_dir.join("lib").display());
        let mut cmd = Command::new(resolve_java_bin());
        cmd.arg("-cp")
            .arg(classpath)
            .arg("dev.notnull.MainKt")
            .args(env::args_os().skip(1));

        if env::var_os("KATE_RUN_MODE").is_none() {
            cmd.env("KATE_RUN_MODE", "desktop");
        }

        match cmd.spawn() {
            Ok(mut child) => {
                let _job = attach_kill_on_close_job(child.as_raw_handle().cast::<c_void>());
                match child.wait() {
                    Ok(status) => ExitCode::from(status.code().unwrap_or(1) as u8),
                    Err(err) => {
                        eprintln!("Erro ao aguardar processo Java do backend Kate: {err}");
                        ExitCode::from(1)
                    }
                }
            }
            Err(err) => {
                eprintln!("Erro ao iniciar JVM do backend Kate: {err}");
                ExitCode::from(1)
            }
        }
    }
    """.trimIndent() + "\n"

fun resolveRustcExecutable(): String {
    val userProfile = System.getenv("USERPROFILE")
    if (!userProfile.isNullOrBlank()) {
        val cargoRustc = File(userProfile, ".cargo/bin/rustc.exe")
        if (cargoRustc.isFile) {
            return cargoRustc.absolutePath
        }
    }
    return "rustc"
}

tasks.register("prepareTauriSidecar") {
    group = "distribution"
    description = "Empacota a distribuição JVM do backend Kotlin e gera o launcher sidecar do Tauri"
    dependsOn(tasks.named("installDist"))

    val distDir = layout.buildDirectory.dir("install/${project.name}")
    val tauriSrcDir = layout.projectDirectory.dir("avatar-tauri/src-tauri")
    val backendResourcesDir = tauriSrcDir.dir("resources/backend")
    val binariesDir = tauriSrcDir.dir("binaries")
    val launcherTempDir = layout.buildDirectory.dir("tmp/tauriSidecarLauncher")
    val targetTriple = detectTauriTargetTriple(providers.gradleProperty("tauriTargetTriple").orNull)
    val isWindowsTarget = targetTriple.contains("windows")
    val binaryExtension = if (isWindowsTarget) ".exe" else ""
    val sidecarBinaryFile = binariesDir.file("kate-backend-$targetTriple$binaryExtension")

    inputs.dir(distDir)
    inputs.property("targetTriple", targetTriple)
    outputs.dir(backendResourcesDir)
    outputs.file(sidecarBinaryFile)

    doLast {
        val sourceDist = distDir.get().asFile
        val targetBackendDir = backendResourcesDir.asFile
        if (targetBackendDir.exists()) {
            targetBackendDir.deleteRecursively()
        }
        sourceDist.copyRecursively(targetBackendDir, overwrite = true)

        val targetBinDir = binariesDir.asFile
        targetBinDir.mkdirs()

        val sidecarFile = sidecarBinaryFile.asFile
        if (isWindowsTarget) {
            val tmpDir = launcherTempDir.get().asFile
            tmpDir.mkdirs()
            val launcherRs = File(tmpDir, "kate_backend_launcher.rs")
            launcherRs.writeText(windowsSidecarLauncherSource(), Charsets.UTF_8)

            val rustc = resolveRustcExecutable()
            val process =
                ProcessBuilder(
                    rustc,
                    "--edition=2021",
                    "-O",
                    launcherRs.absolutePath,
                    "-o",
                    sidecarFile.absolutePath,
                ).redirectErrorStream(true)
                    .start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            if (exitCode != 0) {
                error("Falha ao compilar launcher sidecar Windows com $rustc (exit=$exitCode):\n$output")
            }
        } else {
            val unixLauncher =
                """
                #!/usr/bin/env sh
                set -eu

                export KATE_RUN_MODE="${'$'}{KATE_RUN_MODE:-desktop}"

                SCRIPT_DIR="${'$'}(CDPATH= cd -- "${'$'}(dirname -- "${'$'}0")" && pwd)"

                resolve_backend_dir() {
                  if [ -n "${'$'}{KATE_BACKEND_DIR:-}" ] && [ -d "${'$'}KATE_BACKEND_DIR/lib" ]; then
                    printf '%s' "${'$'}KATE_BACKEND_DIR"
                    return 0
                  fi
                  for candidate in \
                    "${'$'}SCRIPT_DIR/resources/backend" \
                    "${'$'}SCRIPT_DIR/../resources/backend" \
                    "${'$'}SCRIPT_DIR/../lib/Kate/resources/backend" \
                    "${'$'}SCRIPT_DIR/../../resources/backend" \
                    "${'$'}SCRIPT_DIR/../../../build/install/kate"
                  do
                    if [ -d "${'$'}candidate/lib" ]; then
                      printf '%s' "${'$'}candidate"
                      return 0
                    fi
                  done
                  return 1
                }

                BACKEND_DIR="${'$'}(resolve_backend_dir)" || {
                  echo "Erro: diretório de bibliotecas do backend Kate não encontrado." >&2
                  exit 1
                }

                if [ -n "${'$'}{JAVA_HOME:-}" ] && [ -x "${'$'}JAVA_HOME/bin/java" ]; then
                  JAVA_BIN="${'$'}JAVA_HOME/bin/java"
                else
                  JAVA_BIN="java"
                fi

                exec "${'$'}JAVA_BIN" -cp "${'$'}BACKEND_DIR/lib/*" dev.notnull.MainKt "${'$'}@"
                """.trimIndent() + "\n"
            sidecarFile.writeText(unixLauncher, Charsets.UTF_8)
            sidecarFile.setExecutable(true, false)
        }

        logger.lifecycle("Sidecar Tauri preparado em: ${sidecarFile.absolutePath}")
        logger.lifecycle("Bibliotecas do backend copiadas para: ${targetBackendDir.absolutePath}")
    }
}
