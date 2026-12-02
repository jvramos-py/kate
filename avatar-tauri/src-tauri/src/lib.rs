use tauri::Manager;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    #[cfg(target_os = "linux")]
    if std::env::var_os("GDK_BACKEND").is_none() {
        std::env::set_var("GDK_BACKEND", "x11");
    }

    tauri::Builder::default()
        .setup(|app| {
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

            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("erro ao criar o avatar da Kate");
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
