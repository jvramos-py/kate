use std::net::{SocketAddr, TcpStream, ToSocketAddrs};
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::Duration;

use serde::{Deserialize, Serialize};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, RunEvent, WebviewUrl, WebviewWindowBuilder};
use tauri_plugin_shell::process::{CommandChild, CommandEvent};
use tauri_plugin_shell::ShellExt;

struct BackendSidecarState(Mutex<Option<CommandChild>>);

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct KateConfig {
    pub llm_provider: String,
    pub google_api_key: String,
    pub google_model: String,
    pub ollama_model: String,
    pub ws_host: String,
    pub ws_port: u16,
    pub custom_vrm_path: Option<String>,
    pub expression_strength: f32,
    pub audio_input_device: Option<String>,
}

impl Default for KateConfig {
    fn default() -> Self {
        Self {
            llm_provider: "google".to_string(),
            google_api_key: String::new(),
            google_model: "gemini-3.5-flash-lite".to_string(),
            ollama_model: "kate".to_string(),
            ws_host: "localhost".to_string(),
            ws_port: 8765,
            custom_vrm_path: None,
            expression_strength: 0.65,
            audio_input_device: None,
        }
    }
}

fn app_data_dir(app: &AppHandle) -> Result<PathBuf, String> {
    app.path()
        .app_data_dir()
        .map_err(|e| format!("falha ao resolver app_data_dir: {e}"))
}

fn config_file_path(app: &AppHandle) -> Result<PathBuf, String> {
    Ok(app_data_dir(app)?.join("config.json"))
}

#[tauri::command]
fn get_config(app: AppHandle) -> Result<KateConfig, String> {
    let path = config_file_path(&app)?;
    if !path.exists() {
        return Ok(KateConfig::default());
    }

    let raw = std::fs::read_to_string(&path)
        .map_err(|e| format!("falha ao ler {}: {e}", path.display()))?;
    serde_json::from_str(&raw).map_err(|e| format!("falha ao analisar config.json: {e}"))
}

#[tauri::command]
fn save_config(app: AppHandle, config: KateConfig) -> Result<(), String> {
    let dir = app_data_dir(&app)?;
    std::fs::create_dir_all(&dir)
        .map_err(|e| format!("falha ao criar diretório de dados {}: {e}", dir.display()))?;

    let path = dir.join("config.json");
    let json = serde_json::to_string_pretty(&config)
        .map_err(|e| format!("falha ao serializar config: {e}"))?;
    std::fs::write(&path, json).map_err(|e| format!("falha ao gravar {}: {e}", path.display()))?;

    app.emit("config-updated", &config)
        .map_err(|e| format!("falha ao emitir evento config-updated: {e}"))?;

    Ok(())
}

#[tauri::command]
fn import_vrm_file(app: AppHandle, source_path: String) -> Result<String, String> {
    let dir = app_data_dir(&app)?;
    std::fs::create_dir_all(&dir)
        .map_err(|e| format!("falha ao criar diretório de dados {}: {e}", dir.display()))?;

    let src = Path::new(&source_path);
    let dest = dir.join("custom_avatar.vrm");

    // Evita truncar o arquivo caso o usuário reimporte o próprio custom_avatar.vrm já salvo.
    let same_file = match (std::fs::canonicalize(src), std::fs::canonicalize(&dest)) {
        (Ok(a), Ok(b)) => a == b,
        _ => src == dest,
    };

    if !same_file {
        std::fs::copy(src, &dest)
            .map_err(|e| format!("falha ao copiar VRM de {}: {e}", src.display()))?;
    }

    Ok(dest.to_string_lossy().into_owned())
}

#[tauri::command]
fn resolve_vrm_path(app: AppHandle) -> Result<String, String> {
    let config = get_config(app.clone()).unwrap_or_default();
    if let Some(custom_path) = config.custom_vrm_path {
        if !custom_path.is_empty() && Path::new(&custom_path).is_file() {
            return Ok(custom_path);
        }
    }

    let resource_path = app
        .path()
        .resolve("resources/default.vrm", tauri::path::BaseDirectory::Resource)
        .map_err(|e| format!("falha ao resolver resources/default.vrm: {e}"))?;

    Ok(resource_path.to_string_lossy().into_owned())
}

fn build_context_menu(app: &AppHandle) -> tauri::Result<Menu<tauri::Wry>> {
    let settings_item = MenuItem::with_id(app, "settings", "Configurações...", true, None::<&str>)?;
    let reset_pos_item =
        MenuItem::with_id(app, "reset_pos", "Resetar Posição", true, None::<&str>)?;
    let quit_item = MenuItem::with_id(app, "quit", "Sair", true, None::<&str>)?;

    Menu::with_items(app, &[&settings_item, &reset_pos_item, &quit_item])
}

fn handle_menu_event(app: &AppHandle, id: &str) {
    match id {
        "settings" => open_settings_window(app),
        "reset_pos" => {
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.center();
            }
        }
        "quit" => {
            kill_backend_sidecar(app);
            app.exit(0);
        }
        _ => {}
    }
}

#[tauri::command]
fn show_context_menu(window: tauri::Window) -> Result<(), String> {
    let menu = build_context_menu(window.app_handle())
        .map_err(|e| format!("falha ao construir menu de contexto: {e}"))?;
    window
        .popup_menu(&menu)
        .map_err(|e| format!("falha ao exibir menu de contexto: {e}"))
}

fn open_settings_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("settings") {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
        return;
    }

    if let Err(err) = WebviewWindowBuilder::new(
        app,
        "settings",
        WebviewUrl::App("index.html?view=settings".into()),
    )
    .title("Kate — Configurações")
    .inner_size(460.0, 650.0)
    .transparent(false)
    .decorations(true)
    .resizable(false)
    .always_on_top(false)
    .center()
    .build()
    {
        eprintln!("erro ao abrir janela de configurações: {err}");
    }
}

fn is_backend_port_open(host: &str, port: u16) -> bool {
    let trimmed = host.trim();
    let target_host = if trimmed.is_empty()
        || trimmed.eq_ignore_ascii_case("localhost")
        || trimmed == "0.0.0.0"
    {
        "127.0.0.1"
    } else {
        trimmed
    };

    let timeout = Duration::from_millis(250);
    let addrs: Vec<SocketAddr> = match format!("{target_host}:{port}").to_socket_addrs() {
        Ok(iter) => iter.collect(),
        Err(_) => vec![SocketAddr::from(([127, 0, 0, 1], port))],
    };

    addrs
        .into_iter()
        .any(|addr| TcpStream::connect_timeout(&addr, timeout).is_ok())
}

fn spawn_backend_sidecar(app: &AppHandle) -> Result<CommandChild, String> {
    let mut command = app
        .shell()
        .sidecar("kate-backend")
        .map_err(|e| format!("falha ao preparar sidecar kate-backend: {e}"))?
        .env("KATE_RUN_MODE", "desktop");

    if let Ok(backend_dir) = app
        .path()
        .resolve("resources/backend", tauri::path::BaseDirectory::Resource)
    {
        if backend_dir.join("lib").is_dir() {
            command = command.env("KATE_BACKEND_DIR", backend_dir);
        }
    }

    let (mut rx, child) = command
        .spawn()
        .map_err(|e| format!("falha ao iniciar sidecar kate-backend: {e}"))?;

    tauri::async_runtime::spawn(async move {
        while let Some(event) = rx.recv().await {
            match event {
                CommandEvent::Stdout(line) => {
                    let text = String::from_utf8_lossy(&line);
                    print!("[kate-backend] {text}");
                }
                CommandEvent::Stderr(line) => {
                    let text = String::from_utf8_lossy(&line);
                    eprint!("[kate-backend] {text}");
                }
                CommandEvent::Error(err) => {
                    eprintln!("[kate-backend] erro de E/S: {err}");
                }
                CommandEvent::Terminated(payload) => {
                    eprintln!(
                        "[kate-backend] encerrado (code={:?}, signal={:?})",
                        payload.code, payload.signal
                    );
                }
                _ => {}
            }
        }
    });

    Ok(child)
}

fn kill_backend_sidecar(app: &AppHandle) {
    if let Some(state) = app.try_state::<BackendSidecarState>() {
        if let Ok(mut guard) = state.0.lock() {
            if let Some(child) = guard.take() {
                if let Err(err) = child.kill() {
                    eprintln!("erro ao encerrar sidecar kate-backend: {err}");
                }
            }
        }
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    #[cfg(target_os = "linux")]
    if std::env::var_os("GDK_BACKEND").is_none() {
        std::env::set_var("GDK_BACKEND", "x11");
    }

    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_shell::init())
        .on_menu_event(|app, event| handle_menu_event(app, event.id().as_ref()))
        .invoke_handler(tauri::generate_handler![
            get_config,
            save_config,
            import_vrm_file,
            resolve_vrm_path,
            show_context_menu
        ])
        .setup(|app| {
            let config = get_config(app.handle().clone()).unwrap_or_default();
            let sidecar_child = if is_backend_port_open(&config.ws_host, config.ws_port) {
                println!(
                    "Backend Kate já está ativo em {}:{} — reutilizando instância existente.",
                    config.ws_host, config.ws_port
                );
                None
            } else {
                match spawn_backend_sidecar(app.handle()) {
                    Ok(child) => Some(child),
                    Err(err) => {
                        eprintln!("aviso: não foi possível iniciar o sidecar kate-backend: {err}");
                        None
                    }
                }
            };
            app.manage(BackendSidecarState(Mutex::new(sidecar_child)));

            let window = app
                .get_webview_window("main")
                .expect("janela main não encontrada");

            // Janela transparente, sem borda e sempre no topo.
            window.set_always_on_top(true).ok();
            window.set_skip_taskbar(true).ok();
            window.set_decorations(false).ok();

            // Ancorar no canto inferior direito do monitor principal/atual
            anchor_bottom_right(&window);

            // Re-ancora após o compositor realizar o mapeamento inicial da janela no XWayland
            let win_clone = window.clone();
            std::thread::spawn(move || {
                std::thread::sleep(std::time::Duration::from_millis(150));
                anchor_bottom_right(&win_clone);
            });

            let tray_menu = build_context_menu(app.handle())?;
            let mut tray_builder = TrayIconBuilder::with_id("main-tray")
                .menu(&tray_menu)
                .show_menu_on_left_click(false)
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        open_settings_window(tray.app_handle());
                    }
                });

            if let Some(icon) = app.default_window_icon() {
                tray_builder = tray_builder.icon(icon.clone());
            }

            tray_builder.build(app)?;

            Ok(())
        })
        .build(tauri::generate_context!())
        .expect("erro ao criar o avatar da Kate")
        .run(|app_handle, event| match event {
            RunEvent::ExitRequested { .. } | RunEvent::Exit => {
                kill_backend_sidecar(app_handle);
            }
            _ => {}
        });
}

fn anchor_bottom_right(window: &tauri::WebviewWindow) {
    let monitor = window
        .primary_monitor()
        .ok()
        .flatten()
        .or_else(|| window.current_monitor().ok().flatten())
        .or_else(|| window.available_monitors().ok().and_then(|mut m| m.pop()));

    if let Some(monitor) = monitor {
        let scale_factor = monitor.scale_factor();
        let monitor_pos = monitor.position();
        let monitor_size = monitor.size();

        let (win_w, win_h) = window
            .outer_size()
            .ok()
            .filter(|s| s.width > 50 && s.height > 50)
            .map(|s| (s.width as i32, s.height as i32))
            .unwrap_or_else(|| {
                let w = (420.0 * scale_factor).round() as i32;
                let h = (620.0 * scale_factor).round() as i32;
                (w, h)
            });

        let margin_x = (20.0 * scale_factor).round() as i32;
        let margin_y = (20.0 * scale_factor).round() as i32;

        let target_x = monitor_pos.x + (monitor_size.width as i32) - win_w - margin_x;
        let target_y = monitor_pos.y + (monitor_size.height as i32) - win_h - margin_y;

        let _ = window.set_position(tauri::Position::Physical(tauri::PhysicalPosition::new(
            target_x, target_y,
        )));
    }
}
