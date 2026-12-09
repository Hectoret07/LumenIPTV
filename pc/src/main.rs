#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod app;
mod icons;
mod logos;
mod m3u;
mod storage;
mod vlc;

use app::LumenApp;

fn main() -> eframe::Result<()> {
    let mut viewport = egui::ViewportBuilder::default()
        .with_title("LumenIPTV — Reproductor IPTV Nativo")
        .with_inner_size([1280.0, 760.0])
        .with_min_inner_size([860.0, 540.0])
        .with_drag_and_drop(true);

    if let Ok(icon) = eframe::icon_data::from_png_bytes(include_bytes!("../assets/lumen-iptv.png")) {
        viewport = viewport.with_icon(std::sync::Arc::new(icon));
    }

    let options = eframe::NativeOptions {
        viewport,
        vsync: true,
        ..Default::default()
    };

    eframe::run_native(
        "LumenIPTV",
        options,
        Box::new(|cc| Ok(Box::new(LumenApp::new(cc)))),
    )
}
