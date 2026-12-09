use crate::icons::{paint_equalizer, paint_icon, Icon};
use crate::logos::LogoCache;
use crate::m3u::{self, Channel};
use crate::storage::{AppState, AspectRatioMode, PlaylistOrigin, SavedPlaylist};
use crate::vlc::{PlaybackState, PlayerStatus, VlcPlayer};
use egui::{
    Align, Align2, Color32, ColorImage, CornerRadius, FontId, Frame, Id, Key, Layout, Margin,
    Order, Pos2, Rect, RichText, ScrollArea, Sense, Stroke, StrokeKind, TextureHandle,
    TextureOptions, Ui, Vec2, ViewportCommand,
};
use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::mpsc::{self, Receiver};
use std::time::{Duration, Instant};

// --- Cinema Glass Palette ---
const BG_VOID: Color32 = Color32::from_rgb(6, 8, 13);
const BG_RAIL: Color32 = Color32::from_rgb(10, 13, 21);
const BG_DRAWER: Color32 = Color32::from_rgb(13, 17, 27);
const BG_SURFACE: Color32 = Color32::from_rgb(20, 26, 40);
const BG_SURFACE_HOVER: Color32 = Color32::from_rgb(28, 36, 54);
const BG_ACTIVE_TINT: Color32 = Color32::from_rgb(17, 42, 62);

const ACCENT: Color32 = Color32::from_rgb(56, 189, 248); // Electric Sky Cyan
const ACCENT_INDIGO: Color32 = Color32::from_rgb(99, 102, 241); // Luminous Indigo
const ACCENT_DIM: Color32 = Color32::from_rgb(14, 116, 144);
const AMBER: Color32 = Color32::from_rgb(245, 158, 11);
const GOLD: Color32 = Color32::from_rgb(251, 191, 36);
const LIVE_ROSE: Color32 = Color32::from_rgb(244, 63, 94);
const EMERALD: Color32 = Color32::from_rgb(16, 185, 129);

const TEXT_PRIMARY: Color32 = Color32::from_rgb(244, 247, 252);
const TEXT_SECONDARY: Color32 = Color32::from_rgb(148, 163, 184);
const TEXT_DIM: Color32 = Color32::from_rgb(94, 108, 132);

const HAIRLINE: Color32 = Color32::from_rgb(28, 36, 52);
const HAIRLINE_STRONG: Color32 = Color32::from_rgb(44, 56, 78);

#[derive(Debug, Clone, PartialEq, Eq)]
enum SidebarTab {
    All,
    Favorites,
    Recents,
}

struct PlaylistLoadResult {
    playlist_id: String,
    result: Result<Vec<Channel>, String>,
}

pub struct LumenApp {
    state: AppState,
    player: Result<VlcPlayer, String>,
    channels: Vec<Channel>,
    categories: Vec<(String, usize)>,
    filtered_indices: Vec<usize>,
    filter_dirty: bool,

    // Filters
    search_query: String,
    focus_search_requested: bool,
    sidebar_tab: SidebarTab,
    selected_category: Option<String>,

    // Active playback
    current_channel: Option<Channel>,
    status: PlayerStatus,
    video_texture: Option<TextureHandle>,
    video_frame_buf: Vec<u8>,
    last_frame_seq: u64,
    seeking_preview: Option<f32>,

    // Fullscreen & HUD
    is_fullscreen: bool,
    last_mouse_pos: Option<Pos2>,
    last_mouse_move: Instant,
    toast: Option<(String, Instant)>,

    // Async playlist loading
    playlist_rx: Option<Receiver<PlaylistLoadResult>>,
    is_loading_playlist: bool,
    playlist_error: Option<String>,

    // Modals
    show_add_url_modal: bool,
    url_input_name: String,
    url_input_addr: String,
    show_settings_modal: bool,

    // Logos
    logos: LogoCache,
    ctx_attached: bool,
}

impl LumenApp {
    pub fn new(cc: &eframe::CreationContext<'_>) -> Self {
        configure_fonts_and_theme(&cc.egui_ctx);

        let state = AppState::load();
        let player = VlcPlayer::new();

        let mut app = Self {
            state,
            player,
            channels: Vec::new(),
            categories: Vec::new(),
            filtered_indices: Vec::new(),
            filter_dirty: true,
            search_query: String::new(),
            focus_search_requested: false,
            sidebar_tab: SidebarTab::All,
            selected_category: None,
            current_channel: None,
            status: PlayerStatus::default(),
            video_texture: None,
            video_frame_buf: Vec::new(),
            last_frame_seq: 0,
            seeking_preview: None,
            is_fullscreen: false,
            last_mouse_pos: None,
            last_mouse_move: Instant::now(),
            toast: None,
            playlist_rx: None,
            is_loading_playlist: false,
            playlist_error: None,
            show_add_url_modal: false,
            url_input_name: String::new(),
            url_input_addr: String::new(),
            show_settings_modal: false,
            logos: LogoCache::new(),
            ctx_attached: false,
        };

        if let Some(active_id) = app.state.active_playlist_id.clone() {
            app.load_playlist_by_id(&active_id);
        }

        app
    }

    fn show_toast(&mut self, msg: impl Into<String>) {
        self.toast = Some((msg.into(), Instant::now()));
    }

    fn load_playlist_by_id(&mut self, id: &str) {
        let Some(pl) = self.state.playlists.iter().find(|p| p.id == id).cloned() else {
            return;
        };
        self.state.active_playlist_id = Some(pl.id.clone());
        self.state.save();
        self.playlist_error = None;
        self.selected_category = None;

        match pl.origin {
            PlaylistOrigin::Demo => {
                let channels = m3u::parse_m3u(m3u::demo_sample_m3u(), None);
                self.set_channels(channels);
            }
            PlaylistOrigin::File(path) => {
                self.is_loading_playlist = true;
                let (tx, rx) = mpsc::channel();
                let pid = pl.id.clone();
                std::thread::spawn(move || {
                    let result = m3u::load_playlist_from_file(&path);
                    let _ = tx.send(PlaylistLoadResult {
                        playlist_id: pid,
                        result,
                    });
                });
                self.playlist_rx = Some(rx);
            }
            PlaylistOrigin::Url(url) => {
                self.is_loading_playlist = true;
                let (tx, rx) = mpsc::channel();
                let pid = pl.id.clone();
                std::thread::spawn(move || {
                    let result = m3u::fetch_playlist_from_url(&url);
                    let _ = tx.send(PlaylistLoadResult {
                        playlist_id: pid,
                        result,
                    });
                });
                self.playlist_rx = Some(rx);
            }
        }
    }

    fn set_channels(&mut self, channels: Vec<Channel>) {
        let mut counts: BTreeMap<String, usize> = BTreeMap::new();
        for ch in &channels {
            *counts.entry(ch.group.clone()).or_insert(0) += 1;
        }
        self.categories = counts.into_iter().collect();
        self.channels = channels;
        self.filter_dirty = true;
    }

    fn rebuild_filtered_channels(&mut self) {
        let query = self.search_query.trim().to_ascii_lowercase();
        let mut out = Vec::new();

        match self.sidebar_tab {
            SidebarTab::Recents => {
                for recent_url in &self.state.recents {
                    if let Some((idx, ch)) = self
                        .channels
                        .iter()
                        .enumerate()
                        .find(|(_, c)| &c.url == recent_url)
                    {
                        if matches_filter(ch, &query, self.selected_category.as_deref()) {
                            out.push(idx);
                        }
                    }
                }
            }
            SidebarTab::Favorites => {
                for (idx, ch) in self.channels.iter().enumerate() {
                    if self.state.is_favorite(&ch.url)
                        && matches_filter(ch, &query, self.selected_category.as_deref())
                    {
                        out.push(idx);
                    }
                }
            }
            SidebarTab::All => {
                for (idx, ch) in self.channels.iter().enumerate() {
                    if matches_filter(ch, &query, self.selected_category.as_deref()) {
                        out.push(idx);
                    }
                }
            }
        }

        self.filtered_indices = out;
        self.filter_dirty = false;
    }

    fn play_channel(&mut self, ch: Channel) {
        self.state.push_recent(&ch.url);
        self.state.save();
        if self.sidebar_tab == SidebarTab::Recents {
            self.filter_dirty = true;
        }
        self.current_channel = Some(ch.clone());
        self.video_texture = None;
        self.last_frame_seq = 0;
        self.last_mouse_move = Instant::now();

        if let Ok(ref player) = self.player {
            player.play(
                ch,
                self.state.network_caching_ms,
                self.state.volume,
                self.state.muted,
            );
        }
    }

    fn play_relative_channel(&mut self, delta: isize) {
        if self.filtered_indices.is_empty() {
            return;
        }
        let current_pos = self.current_channel.as_ref().and_then(|cur| {
            self.filtered_indices
                .iter()
                .position(|&idx| self.channels[idx].id == cur.id)
        });

        let len = self.filtered_indices.len() as isize;
        let next_pos = match current_pos {
            Some(pos) => ((pos as isize + delta).rem_euclid(len)) as usize,
            None => 0,
        };
        let ch = self.channels[self.filtered_indices[next_pos]].clone();
        self.play_channel(ch);
    }

    fn open_local_m3u_dialog(&mut self) {
        if let Some(path) = rfd::FileDialog::new()
            .set_title("Abrir lista IPTV (M3U / M3U8)")
            .add_filter("Listas M3U", &["m3u", "m3u8"])
            .add_filter("Todos los archivos", &["*"])
            .pick_file()
        {
            self.add_local_playlist(path);
        }
    }

    fn add_local_playlist(&mut self, path: PathBuf) {
        let name = path
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or("Lista local")
            .to_string();

        if let Some(existing) = self
            .state
            .playlists
            .iter()
            .find(|p| p.origin == PlaylistOrigin::File(path.clone()))
            .cloned()
        {
            self.load_playlist_by_id(&existing.id);
            self.show_toast(format!("Cargando «{}»...", existing.name));
            return;
        }

        let id = format!(
            "file-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_millis())
                .unwrap_or(0)
        );
        self.state.playlists.push(SavedPlaylist {
            id: id.clone(),
            name: name.clone(),
            origin: PlaylistOrigin::File(path),
        });
        self.load_playlist_by_id(&id);
        self.show_toast(format!("Cargando «{name}»..."));
    }

    fn add_url_playlist(&mut self, name: String, url: String) {
        let trimmed_url = url.trim().to_string();
        if trimmed_url.is_empty() {
            return;
        }
        let final_name = if name.trim().is_empty() {
            url::Url::parse(&trimmed_url)
                .ok()
                .and_then(|u| u.host_str().map(|s| s.to_string()))
                .unwrap_or_else(|| "Lista IPTV".to_string())
        } else {
            name.trim().to_string()
        };

        let id = format!(
            "url-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_millis())
                .unwrap_or(0)
        );
        self.state.playlists.push(SavedPlaylist {
            id: id.clone(),
            name: final_name.clone(),
            origin: PlaylistOrigin::Url(trimmed_url),
        });
        self.load_playlist_by_id(&id);
        self.show_toast(format!("Descargando «{final_name}»..."));
    }

    fn open_external_subtitle_dialog(&mut self) {
        if let Some(path) = rfd::FileDialog::new()
            .set_title("Cargar subtítulos externos")
            .add_filter("Subtítulos", &["srt", "ass", "ssa", "vtt", "sub"])
            .pick_file()
        {
            if let Ok(ref player) = self.player {
                player.add_subtitle_file(path.clone());
                let fname = path
                    .file_name()
                    .and_then(|s| s.to_str())
                    .unwrap_or("subtítulos");
                self.show_toast(format!("Subtítulos cargados: {fname}"));
            }
        }
    }

    fn set_fullscreen(&mut self, ctx: &egui::Context, enabled: bool) {
        self.is_fullscreen = enabled;
        self.last_mouse_move = Instant::now();
        ctx.send_viewport_cmd(ViewportCommand::Fullscreen(enabled));
    }

    fn poll_background_tasks(&mut self, ctx: &egui::Context) {
        if !self.ctx_attached {
            if let Ok(ref player) = self.player {
                player.attach_egui_ctx(ctx.clone());
            }
            self.ctx_attached = true;
        }

        if let Some(ref rx) = self.playlist_rx {
            if let Ok(done) = rx.try_recv() {
                self.is_loading_playlist = false;
                self.playlist_rx = None;
                if self.state.active_playlist_id.as_deref() == Some(done.playlist_id.as_str()) {
                    match done.result {
                        Ok(channels) => {
                            let count = channels.len();
                            self.set_channels(channels);
                            self.playlist_error = None;
                            self.show_toast(format!("{count} canales cargados"));
                        }
                        Err(err) => {
                            self.playlist_error = Some(err);
                            self.set_channels(Vec::new());
                        }
                    }
                }
            }
        }

        if let Ok(ref player) = self.player {
            self.status = player.status();
            if let Some((w, h, seq)) =
                player.take_frame_if_newer(self.last_frame_seq, &mut self.video_frame_buf)
            {
                self.last_frame_seq = seq;
                let byte_len = (w as usize) * (h as usize) * 4;
                if self.video_frame_buf.len() >= byte_len {
                    // Ensure alpha channel is always fully opaque (some swscale decoders leave A=0)
                    for px in self.video_frame_buf[..byte_len].as_chunks_mut::<4>().0 {
                        px[3] = 255;
                    }
                    let img = ColorImage::from_rgba_unmultiplied(
                        [w as usize, h as usize],
                        &self.video_frame_buf[..byte_len],
                    );
                    match self.video_texture.as_mut() {
                        Some(tex) => tex.set(img, TextureOptions::LINEAR),
                        None => {
                            self.video_texture = Some(ctx.load_texture(
                                "lumen-video-frame",
                                img,
                                TextureOptions::LINEAR,
                            ));
                        }
                    }
                }
            }
        }

        self.logos.poll(ctx);

        if self.filter_dirty {
            self.rebuild_filtered_channels();
        }

        if self.is_loading_playlist
            || matches!(
                self.status.state,
                PlaybackState::Opening | PlaybackState::Buffering | PlaybackState::Playing
            )
            || self.toast.is_some()
        {
            ctx.request_repaint_after(Duration::from_millis(60));
        }

        if let Some((_, created)) = self.toast {
            if created.elapsed() > Duration::from_secs(3) {
                self.toast = None;
            }
        }
    }

    fn handle_drag_and_drop(&mut self, ctx: &egui::Context) {
        let dropped = ctx.input(|i| i.raw.dropped_files.clone());
        for file in dropped {
            if let Some(path) = file.path {
                let ext = path
                    .extension()
                    .and_then(|e| e.to_str())
                    .unwrap_or("")
                    .to_ascii_lowercase();
                if matches!(ext.as_str(), "m3u" | "m3u8") {
                    self.add_local_playlist(path);
                } else if matches!(ext.as_str(), "srt" | "ass" | "ssa" | "vtt" | "sub") {
                    if let Ok(ref player) = self.player {
                        player.add_subtitle_file(path.clone());
                        self.show_toast("Subtítulos externos cargados");
                    }
                }
            }
        }
    }

    fn handle_shortcuts(&mut self, ctx: &egui::Context) {
        if let Some(pos) = ctx.input(|i| i.pointer.hover_pos()) {
            if self.last_mouse_pos != Some(pos) {
                self.last_mouse_pos = Some(pos);
                self.last_mouse_move = Instant::now();
            }
        }

        let typing = ctx.wants_keyboard_input();

        if ctx.input(|i| i.modifiers.ctrl && i.key_pressed(Key::F)) {
            if self.is_fullscreen {
                self.set_fullscreen(ctx, false);
            }
            self.state.sidebar_visible = true;
            self.focus_search_requested = true;
            return;
        }

        if ctx.input(|i| i.modifiers.ctrl && i.key_pressed(Key::O)) {
            self.open_local_m3u_dialog();
            return;
        }

        if ctx.input(|i| i.key_pressed(Key::Escape)) {
            if self.show_add_url_modal {
                self.show_add_url_modal = false;
                return;
            }
            if self.show_settings_modal {
                self.show_settings_modal = false;
                return;
            }
            if self.is_fullscreen {
                self.set_fullscreen(ctx, false);
                return;
            }
        }

        if typing || self.show_add_url_modal || self.show_settings_modal {
            return;
        }

        if ctx.input(|i| i.key_pressed(Key::Space)) {
            self.last_mouse_move = Instant::now();
            if let Ok(ref player) = self.player {
                player.toggle_pause();
            }
        }
        if ctx.input(|i| i.key_pressed(Key::F)) {
            self.set_fullscreen(ctx, !self.is_fullscreen);
        }
        if ctx.input(|i| i.key_pressed(Key::M)) {
            self.state.muted = !self.state.muted;
            if let Ok(ref player) = self.player {
                player.set_mute(self.state.muted);
            }
            self.state.save();
            self.show_toast(if self.state.muted {
                "Sonido silenciado"
            } else {
                "Sonido activado"
            });
        }
        if ctx.input(|i| i.key_pressed(Key::A)) {
            self.state.aspect_ratio = self.state.aspect_ratio.next();
            self.state.save();
            self.show_toast(format!("Aspecto: {}", self.state.aspect_ratio.label()));
        }
        if ctx.input(|i| i.key_pressed(Key::S)) && !self.is_fullscreen {
            self.state.sidebar_visible = !self.state.sidebar_visible;
            self.state.save();
        }
        if ctx.input(|i| i.key_pressed(Key::ArrowUp)) {
            self.state.volume = (self.state.volume + 5).clamp(0, 150);
            self.state.muted = false;
            if let Ok(ref player) = self.player {
                player.set_mute(false);
                player.set_volume(self.state.volume);
            }
            self.state.save();
            self.show_toast(format!("Volumen {}%", self.state.volume));
        }
        if ctx.input(|i| i.key_pressed(Key::ArrowDown)) {
            self.state.volume = (self.state.volume - 5).clamp(0, 150);
            if let Ok(ref player) = self.player {
                player.set_volume(self.state.volume);
            }
            self.state.save();
            self.show_toast(format!("Volumen {}%", self.state.volume));
        }
        if ctx.input(|i| i.key_pressed(Key::PageUp)) {
            self.play_relative_channel(-1);
        }
        if ctx.input(|i| i.key_pressed(Key::PageDown)) {
            self.play_relative_channel(1);
        }
    }

    // =========================================================================
    // 1. SLIM LEFT NAVIGATION RAIL (Plex / Stremio / Modern Native Style)
    // =========================================================================
    fn render_nav_rail(&mut self, ctx: &egui::Context) {
        let fav_count = self
            .channels
            .iter()
            .filter(|c| self.state.is_favorite(&c.url))
            .count();

        egui::SidePanel::left("lumen-nav-rail")
            .exact_width(64.0)
            .resizable(false)
            .frame(
                Frame::new()
                    .fill(BG_RAIL)
                    .inner_margin(Margin::symmetric(8, 14))
                    .stroke(Stroke::new(1.0_f32, HAIRLINE)),
            )
            .show(ctx, |ui| {
                ui.vertical_centered(|ui| {
                    // Glowing brand emblem (click returns to Home view when desired)
                    let (logo_rect, logo_resp) =
                        ui.allocate_exact_size(Vec2::splat(38.0), Sense::click());
                    // Soft halo behind brand
                    ui.painter().circle_filled(
                        logo_rect.center(),
                        23.0,
                        Color32::from_rgba_unmultiplied(56, 189, 248, 22),
                    );
                    paint_icon(ui.painter(), logo_rect, Icon::LumenLogo, ACCENT);
                    if logo_resp
                        .on_hover_text("LumenIPTV — Inicio")
                        .clicked()
                    {
                        if let Ok(ref player) = self.player {
                            player.stop();
                        }
                        self.current_channel = None;
                        self.video_texture = None;
                    }

                    ui.add_space(18.0);

                    // Primary views
                    if rail_button(
                        ui,
                        Icon::Tv,
                        "Todos los canales",
                        self.state.sidebar_visible && self.sidebar_tab == SidebarTab::All,
                        None,
                        ACCENT,
                    ) {
                        self.sidebar_tab = SidebarTab::All;
                        self.state.sidebar_visible = true;
                        self.filter_dirty = true;
                    }

                    ui.add_space(6.0);

                    let fav_badge = if fav_count > 0 {
                        Some(fav_count)
                    } else {
                        None
                    };
                    if rail_button(
                        ui,
                        Icon::StarFilled,
                        "Favoritos",
                        self.state.sidebar_visible && self.sidebar_tab == SidebarTab::Favorites,
                        fav_badge,
                        GOLD,
                    ) {
                        self.sidebar_tab = SidebarTab::Favorites;
                        self.state.sidebar_visible = true;
                        self.filter_dirty = true;
                    }

                    ui.add_space(6.0);

                    if rail_button(
                        ui,
                        Icon::Clock,
                        "Vistos recientemente",
                        self.state.sidebar_visible && self.sidebar_tab == SidebarTab::Recents,
                        None,
                        ACCENT,
                    ) {
                        self.sidebar_tab = SidebarTab::Recents;
                        self.state.sidebar_visible = true;
                        self.filter_dirty = true;
                    }

                    ui.add_space(14.0);
                    // Subtle hairline separator
                    let (sep_rect, _) =
                        ui.allocate_exact_size(Vec2::new(28.0, 1.0), Sense::hover());
                    ui.painter().rect_filled(sep_rect, CornerRadius::ZERO, HAIRLINE_STRONG);
                    ui.add_space(14.0);

                    // Quick Playlist Actions
                    if rail_button(
                        ui,
                        Icon::Plus,
                        "Añadir lista IPTV por URL",
                        self.show_add_url_modal,
                        None,
                        ACCENT,
                    ) {
                        self.show_add_url_modal = true;
                    }

                    ui.add_space(6.0);

                    if rail_button(
                        ui,
                        Icon::Folder,
                        "Abrir archivo M3U / M3U8 local (Ctrl+O)",
                        false,
                        None,
                        ACCENT,
                    ) {
                        self.open_local_m3u_dialog();
                    }

                    ui.add_space(6.0);

                    if rail_button(
                        ui,
                        Icon::Refresh,
                        "Recargar lista actual",
                        self.is_loading_playlist,
                        None,
                        ACCENT,
                    ) {
                        if let Some(id) = self.state.active_playlist_id.clone() {
                            self.load_playlist_by_id(&id);
                        }
                    }

                    // Bottom pinned utilities
                    ui.with_layout(Layout::bottom_up(Align::Center), |ui| {
                        if rail_button(
                            ui,
                            Icon::Settings,
                            "Ajustes y atajos de teclado",
                            self.show_settings_modal,
                            None,
                            ACCENT,
                        ) {
                            self.show_settings_modal = true;
                        }

                        ui.add_space(6.0);

                        if rail_button(
                            ui,
                            Icon::Sidebar,
                            "Mostrar / Ocultar panel de canales (S)",
                            self.state.sidebar_visible,
                            None,
                            ACCENT,
                        ) {
                            self.state.sidebar_visible = !self.state.sidebar_visible;
                            self.state.save();
                        }
                    });
                });
            });
    }

    // =========================================================================
    // 2. GLASS CHANNEL DRAWER (Playlist Selector + Search + Category Pills)
    // =========================================================================
    fn render_channel_drawer(&mut self, ctx: &egui::Context) {
        egui::SidePanel::left("lumen-channel-drawer")
            .resizable(true)
            .default_width(346.0)
            .width_range(270.0..=480.0)
            .frame(
                Frame::new()
                    .fill(BG_DRAWER)
                    .inner_margin(Margin::symmetric(14, 14))
                    .stroke(Stroke::new(1.0_f32, HAIRLINE)),
            )
            .show(ctx, |ui| {
                // Header: Section Title + Channel Count Pill
                ui.horizontal(|ui| {
                    let heading = match self.sidebar_tab {
                        SidebarTab::All => "Canales",
                        SidebarTab::Favorites => "Favoritos",
                        SidebarTab::Recents => "Recientes",
                    };
                    ui.label(
                        RichText::new(heading)
                            .size(19.0)
                            .strong()
                            .color(TEXT_PRIMARY),
                    );
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        Frame::new()
                            .fill(BG_SURFACE)
                            .corner_radius(12.0)
                            .inner_margin(Margin::symmetric(9, 3))
                            .stroke(Stroke::new(1.0_f32, HAIRLINE))
                            .show(ui, |ui| {
                                ui.label(
                                    RichText::new(format!("{}", self.filtered_indices.len()))
                                        .size(11.5)
                                        .strong()
                                        .color(ACCENT),
                                );
                            });
                    });
                });

                ui.add_space(10.0);

                // Playlist Switcher Pill
                let active_name = self
                    .state
                    .active_playlist_id
                    .as_deref()
                    .and_then(|id| self.state.playlists.iter().find(|p| p.id == id))
                    .map(|p| p.name.clone())
                    .unwrap_or_else(|| "Seleccionar lista".to_string());

                let mut switch_to: Option<String> = None;
                egui::ComboBox::from_id_salt("drawer-playlist-selector")
                    .width(ui.available_width())
                    .selected_text(RichText::new(active_name).size(12.5).color(TEXT_PRIMARY))
                    .show_ui(ui, |ui| {
                        for pl in &self.state.playlists {
                            let selected =
                                self.state.active_playlist_id.as_deref() == Some(&pl.id);
                            let tag = match pl.origin {
                                PlaylistOrigin::Demo => "DEMO  ",
                                PlaylistOrigin::Url(_) => "URL   ",
                                PlaylistOrigin::File(_) => "M3U   ",
                            };
                            if ui
                                .selectable_label(selected, format!("{tag}{}", pl.name))
                                .clicked()
                            {
                                switch_to = Some(pl.id.clone());
                            }
                        }
                    });
                if let Some(id) = switch_to {
                    self.load_playlist_by_id(&id);
                }

                ui.add_space(10.0);

                // Bespoke Pill Search Field with Vector Search Icon (fixed compact height!)
                Frame::new()
                    .fill(BG_SURFACE)
                    .corner_radius(10.0)
                    .inner_margin(Margin::symmetric(10, 6))
                    .stroke(Stroke::new(1.0_f32, HAIRLINE))
                    .show(ui, |ui| {
                        let inner_w = ui.available_width();
                        ui.allocate_ui_with_layout(
                            Vec2::new(inner_w, 22.0),
                            Layout::left_to_right(Align::Center),
                            |ui| {
                                let (ico_rect, _) =
                                    ui.allocate_exact_size(Vec2::splat(16.0), Sense::hover());
                                paint_icon(ui.painter(), ico_rect, Icon::Search, TEXT_DIM);
                                ui.add_space(4.0);

                                let text_w = (ui.available_width() - 24.0).max(60.0);
                                let search_resp = ui.add_sized(
                                    Vec2::new(text_w, 20.0),
                                    egui::TextEdit::singleline(&mut self.search_query)
                                        .frame(false)
                                        .hint_text(
                                            RichText::new("Buscar canal o grupo... (Ctrl+F)")
                                                .color(TEXT_DIM),
                                        ),
                                );
                                if self.focus_search_requested {
                                    search_resp.request_focus();
                                    self.focus_search_requested = false;
                                }
                                if search_resp.changed() {
                                    self.filter_dirty = true;
                                }

                                if !self.search_query.is_empty() {
                                    let (cl_rect, cl_resp) =
                                        ui.allocate_exact_size(Vec2::splat(18.0), Sense::click());
                                    paint_icon(
                                        ui.painter(),
                                        cl_rect,
                                        Icon::Close,
                                        if cl_resp.hovered() {
                                            TEXT_PRIMARY
                                        } else {
                                            TEXT_SECONDARY
                                        },
                                    );
                                    if cl_resp.clicked() {
                                        self.search_query.clear();
                                        self.filter_dirty = true;
                                    }
                                }
                            },
                        );
                    });

                // Sleek Category Selector (handles 3 or 100+ categories effortlessly)
                if !self.categories.is_empty() {
                    ui.add_space(10.0);
                    let cat_label = match &self.selected_category {
                        Some(cat) => {
                            let cnt = self
                                .categories
                                .iter()
                                .find(|(c, _)| c == cat)
                                .map(|(_, n)| *n)
                                .unwrap_or(0);
                            format!("{cat} ({cnt})")
                        }
                        None => format!("Todas las categorías ({})", self.channels.len()),
                    };

                    let mut next_cat = self.selected_category.clone();
                    let mut cat_changed = false;

                    egui::ComboBox::from_id_salt("drawer-category-selector")
                        .width(ui.available_width())
                        .selected_text(RichText::new(&cat_label).size(12.0).color(
                            if self.selected_category.is_some() {
                                ACCENT
                            } else {
                                TEXT_SECONDARY
                            },
                        ))
                        .show_ui(ui, |ui| {
                            if ui
                                .selectable_label(
                                    self.selected_category.is_none(),
                                    format!("Todas las categorías ({})", self.channels.len()),
                                )
                                .clicked()
                            {
                                next_cat = None;
                                cat_changed = true;
                            }
                            for (cat, cnt) in &self.categories {
                                let active =
                                    self.selected_category.as_deref() == Some(cat.as_str());
                                if ui
                                    .selectable_label(active, format!("{cat} ({cnt})"))
                                    .clicked()
                                {
                                    next_cat = Some(cat.clone());
                                    cat_changed = true;
                                }
                            }
                        });

                    if cat_changed {
                        self.selected_category = next_cat;
                        self.filter_dirty = true;
                    }
                }

                ui.add_space(10.0);

                // Channel List Body
                if self.is_loading_playlist {
                    ui.centered_and_justified(|ui| {
                        ui.vertical_centered(|ui| {
                            ui.spinner();
                            ui.add_space(8.0);
                            ui.label(
                                RichText::new("Sincronizando lista IPTV...").color(TEXT_SECONDARY),
                            );
                        });
                    });
                    return;
                }

                if let Some(ref err) = self.playlist_error {
                    Frame::new()
                        .fill(Color32::from_rgba_unmultiplied(244, 63, 94, 24))
                        .corner_radius(10.0)
                        .inner_margin(12.0)
                        .stroke(Stroke::new(
                            1.0_f32,
                            Color32::from_rgba_unmultiplied(244, 63, 94, 90),
                        ))
                        .show(ui, |ui| {
                            ui.label(
                                RichText::new("No se pudo cargar la lista")
                                    .strong()
                                    .color(LIVE_ROSE),
                            );
                            ui.add_space(4.0);
                            ui.label(RichText::new(err).size(12.0).color(TEXT_PRIMARY));
                        });
                    return;
                }

                if self.filtered_indices.is_empty() {
                    ui.centered_and_justified(|ui| {
                        ui.vertical_centered(|ui| {
                            let msg = match self.sidebar_tab {
                                SidebarTab::Favorites => {
                                    "Aún no tienes canales en favoritos.\nPulsa la estrella en cualquier canal."
                                }
                                SidebarTab::Recents => "Tu historial reciente aparecerá aquí.",
                                SidebarTab::All => "Ningún canal coincide con tu búsqueda.",
                            };
                            ui.label(RichText::new(msg).size(13.0).color(TEXT_SECONDARY));
                        });
                    });
                    return;
                }

                let row_height = 64.0;
                let total_rows = self.filtered_indices.len();
                let mut play_clicked: Option<Channel> = None;
                let mut fav_toggled: Option<String> = None;
                let status_state = self.status.state;
                let anim_time = ctx.input(|i| i.time);

                ScrollArea::vertical()
                    .auto_shrink([false, false])
                    .show_rows(ui, row_height, total_rows, |ui, row_range| {
                        for row_idx in row_range {
                            let ch_idx = self.filtered_indices[row_idx];
                            let ch = &self.channels[ch_idx];
                            let is_active = self
                                .current_channel
                                .as_ref()
                                .map(|c| c.id == ch.id)
                                .unwrap_or(false);
                            let is_fav = self.state.is_favorite(&ch.url);

                            let (clicked_row, clicked_fav) = render_channel_card(
                                ui,
                                &mut self.logos,
                                ch,
                                row_idx + 1,
                                is_active,
                                is_fav,
                                status_state,
                                anim_time,
                            );
                            if clicked_fav {
                                fav_toggled = Some(ch.url.clone());
                            } else if clicked_row {
                                play_clicked = Some(ch.clone());
                            }
                            ui.add_space(6.0);
                        }
                    });

                if let Some(url) = fav_toggled {
                    let added = self.state.toggle_favorite(&url);
                    self.state.save();
                    if self.sidebar_tab == SidebarTab::Favorites {
                        self.filter_dirty = true;
                    }
                    self.show_toast(if added {
                        "Guardado en favoritos"
                    } else {
                        "Eliminado de favoritos"
                    });
                }

                if let Some(ch) = play_clicked {
                    self.play_channel(ch);
                }
            });
    }

    // =========================================================================
    // 3. EDGE-TO-EDGE CINEMA VIDEO STAGE + FROSTED FLOATING HUD
    // =========================================================================
    fn render_video_stage(&mut self, ctx: &egui::Context) {
        egui::CentralPanel::default()
            .frame(Frame::new().fill(BG_VOID).inner_margin(Margin::ZERO))
            .show(ctx, |ui| {
                let stage_rect = ui.max_rect();

                // VLC Engine missing error state
                if let Err(ref err_msg) = self.player {
                    ui.centered_and_justified(|ui| {
                        Frame::new()
                            .fill(BG_DRAWER)
                            .corner_radius(16.0)
                            .inner_margin(28.0)
                            .stroke(Stroke::new(
                                1.0_f32,
                                Color32::from_rgba_unmultiplied(244, 63, 94, 140),
                            ))
                            .show(ui, |ui| {
                                ui.set_max_width(480.0);
                                ui.label(
                                    RichText::new("Motor LibVLC no disponible")
                                        .size(20.0)
                                        .strong()
                                        .color(LIVE_ROSE),
                                );
                                ui.add_space(10.0);
                                ui.label(RichText::new(err_msg).color(TEXT_PRIMARY));
                                ui.add_space(10.0);
                                ui.label(
                                    RichText::new(
                                        "Instala VLC Media Player (64-bit) desde videolan.org y reinicia LumenIPTV.",
                                    )
                                    .color(TEXT_SECONDARY),
                                );
                            });
                    });
                    return;
                }

                // Double-click canvas to toggle fullscreen
                let canvas_resp =
                    ui.interact(stage_rect, Id::new("lumen-cinema-canvas"), Sense::click());
                if canvas_resp.double_clicked() {
                    self.set_fullscreen(ctx, !self.is_fullscreen);
                }

                let has_video = self.video_texture.is_some()
                    && !matches!(self.status.state, PlaybackState::Idle | PlaybackState::Stopped);

                if has_video {
                    if let Some(ref tex) = self.video_texture {
                        let tex_size = tex.size_vec2();
                        let (dest_rect, uv_rect) = compute_video_geometry(
                            stage_rect,
                            tex_size,
                            self.state.aspect_ratio,
                        );
                        ui.painter()
                            .with_clip_rect(stage_rect)
                            .image(tex.id(), dest_rect, uv_rect, Color32::WHITE);
                    }
                } else if self.current_channel.is_none() {
                    self.render_cinema_home(ui, stage_rect);
                }

                // Connecting / Buffering / Error Centered Glass Card
                if let Some(ref ch) = self.current_channel.clone() {
                    match self.status.state {
                        PlaybackState::Opening | PlaybackState::Buffering if !has_video => {
                            let overlay_rect = Rect::from_center_size(
                                stage_rect.center(),
                                Vec2::new(320.0, 124.0),
                            );
                            ui.allocate_new_ui(egui::UiBuilder::new().max_rect(overlay_rect), |ui| {
                                Frame::new()
                                    .fill(Color32::from_rgba_unmultiplied(12, 16, 26, 225))
                                    .corner_radius(16.0)
                                    .inner_margin(20.0)
                                    .stroke(Stroke::new(1.0_f32, HAIRLINE_STRONG))
                                    .show(ui, |ui| {
                                        ui.vertical_centered(|ui| {
                                            ui.spinner();
                                            ui.add_space(10.0);
                                            ui.label(
                                                RichText::new(&ch.name)
                                                    .size(15.5)
                                                    .strong()
                                                    .color(TEXT_PRIMARY),
                                            );
                                            ui.label(
                                                RichText::new(self.status.state.label())
                                                    .size(12.5)
                                                    .color(ACCENT),
                                            );
                                        });
                                    });
                            });
                        }
                        PlaybackState::Error | PlaybackState::Ended => {
                            let is_ended = self.status.state == PlaybackState::Ended;
                            let title = if is_ended {
                                "Stream no disponible o finalizado"
                            } else {
                                "Error de reproducción"
                            };
                            let err = self.status.error_message.clone().unwrap_or_else(|| {
                                if is_ended {
                                    "El servidor cerró la emisión o este enlace no es compatible. Prueba otro enlace del canal.".to_string()
                                } else {
                                    "No se pudo conectar con el canal.".to_string()
                                }
                            });
                            let overlay_rect = Rect::from_center_size(
                                stage_rect.center(),
                                Vec2::new(420.0, 178.0),
                            );
                            ui.allocate_new_ui(egui::UiBuilder::new().max_rect(overlay_rect), |ui| {
                                Frame::new()
                                    .fill(Color32::from_rgba_unmultiplied(24, 12, 18, 238))
                                    .corner_radius(16.0)
                                    .inner_margin(22.0)
                                    .stroke(Stroke::new(
                                        1.0_f32,
                                        Color32::from_rgba_unmultiplied(244, 63, 94, 150),
                                    ))
                                    .show(ui, |ui| {
                                        ui.vertical_centered(|ui| {
                                            ui.label(
                                                RichText::new(title)
                                                    .size(16.0)
                                                    .strong()
                                                    .color(LIVE_ROSE),
                                            );
                                            ui.add_space(6.0);
                                            ui.label(
                                                RichText::new(&ch.name)
                                                    .strong()
                                                    .color(TEXT_PRIMARY),
                                            );
                                            ui.add_space(4.0);
                                            ui.label(
                                                RichText::new(err)
                                                    .size(12.0)
                                                    .color(TEXT_SECONDARY),
                                            );
                                            ui.add_space(12.0);
                                            ui.horizontal(|ui| {
                                                let pad = ((ui.available_width() - 290.0) * 0.5).max(0.0);
                                                ui.add_space(pad);
                                                if ui
                                                    .add(
                                                        egui::Button::new(
                                                            RichText::new("Reintentar")
                                                                .strong()
                                                                .color(BG_VOID),
                                                        )
                                                        .fill(ACCENT)
                                                        .corner_radius(8.0)
                                                        .min_size(Vec2::new(135.0, 32.0)),
                                                    )
                                                    .clicked()
                                                {
                                                    self.play_channel(ch.clone());
                                                }
                                                ui.add_space(10.0);
                                                if ui
                                                    .add(
                                                        egui::Button::new("Siguiente canal")
                                                            .fill(BG_SURFACE)
                                                            .corner_radius(8.0)
                                                            .min_size(Vec2::new(135.0, 32.0)),
                                                    )
                                                    .clicked()
                                                {
                                                    self.play_relative_channel(1);
                                                }
                                            });
                                        });
                                    });
                            });
                        }
                        _ => {}
                    }
                }

                // Smart Cinematic Auto-Hide HUD:
                // Always visible when paused/idle/popup open; fades out smoothly after 3.2s of inactivity during active playback.
                let any_popup = ctx.memory(|m| m.any_popup_open());
                let idle_secs = self.last_mouse_move.elapsed().as_secs_f32();
                let should_show_hud = self.current_channel.is_some()
                    && (!has_video
                        || self.status.state != PlaybackState::Playing
                        || any_popup
                        || idle_secs < 3.2);

                if should_show_hud {
                    // Paint silky top & bottom gradient vignettes behind floating HUD
                    if has_video {
                        paint_vertical_vignette(ui.painter(), stage_rect, true, 96.0, 170);
                        paint_vertical_vignette(ui.painter(), stage_rect, false, 136.0, 210);
                    }
                    if let Some(ch) = self.current_channel.clone() {
                        self.render_floating_top_hud(ctx, stage_rect, &ch);
                    }
                    self.render_floating_control_dock(ctx, stage_rect);
                }

                // Floating Glass OSD Toast Notification
                if let Some((ref msg, _)) = self.toast {
                    let pill_w = (msg.len() as f32 * 8.2 + 44.0).clamp(160.0, 380.0);
                    egui::Area::new(Id::new("lumen-osd-toast"))
                        .fixed_pos(Pos2::new(
                            stage_rect.center().x - pill_w * 0.5,
                            stage_rect.top() + 72.0,
                        ))
                        .order(Order::Tooltip)
                        .show(ctx, |ui| {
                            Frame::new()
                                .fill(Color32::from_rgba_unmultiplied(13, 18, 30, 236))
                                .corner_radius(22.0)
                                .inner_margin(Margin::symmetric(18, 9))
                                .stroke(Stroke::new(
                                    1.0_f32,
                                    Color32::from_rgba_unmultiplied(56, 189, 248, 120),
                                ))
                                .show(ui, |ui| {
                                    ui.set_min_width(pill_w - 36.0);
                                    ui.vertical_centered(|ui| {
                                        ui.label(
                                            RichText::new(msg)
                                                .size(13.0)
                                                .strong()
                                                .color(TEXT_PRIMARY),
                                        );
                                    });
                                });
                        });
                }
            });
    }

    // =========================================================================
    // 4. CINEMA HOME HERO (Ambient Glow + Quick-Play Channel Tile Grid)
    // =========================================================================
    fn render_cinema_home(&mut self, ui: &mut Ui, stage_rect: Rect) {
        let painter = ui.painter();

        // Ambient radial-style glow backdrop (layered translucent circles)
        let glow_left = Pos2::new(
            stage_rect.center().x - stage_rect.width() * 0.18,
            stage_rect.top() + stage_rect.height() * 0.28,
        );
        let glow_right = Pos2::new(
            stage_rect.center().x + stage_rect.width() * 0.20,
            stage_rect.top() + stage_rect.height() * 0.42,
        );
        for (radius, alpha) in [(260.0, 10), (190.0, 14), (120.0, 18)] {
            painter.circle_filled(
                glow_left,
                radius,
                Color32::from_rgba_unmultiplied(56, 189, 248, alpha),
            );
            painter.circle_filled(
                glow_right,
                radius,
                Color32::from_rgba_unmultiplied(99, 102, 241, alpha),
            );
        }

        let content_w = (stage_rect.width() - 64.0).clamp(420.0, 760.0);
        let content_rect = Rect::from_center_size(
            stage_rect.center(),
            Vec2::new(content_w, (stage_rect.height() - 48.0).max(320.0)),
        );

        let mut tile_to_play: Option<Channel> = None;

        ui.allocate_new_ui(egui::UiBuilder::new().max_rect(content_rect), |ui| {
            ScrollArea::vertical()
                .id_salt("home-hero-scroll")
                .auto_shrink([false, false])
                .show(ui, |ui| {
                    ui.add_space(18.0);
                    ui.vertical_centered(|ui| {
                        // Brand Emblem
                        let (emblem_rect, _) =
                            ui.allocate_exact_size(Vec2::splat(56.0), Sense::hover());
                        ui.painter().circle_filled(
                            emblem_rect.center(),
                            36.0,
                            Color32::from_rgba_unmultiplied(56, 189, 248, 28),
                        );
                        paint_icon(ui.painter(), emblem_rect, Icon::LumenLogo, ACCENT);

                        ui.add_space(14.0);

                        // Headline
                        ui.label(
                            RichText::new("LumenIPTV")
                                .size(32.0)
                                .strong()
                                .color(TEXT_PRIMARY),
                        );
                        ui.add_space(4.0);
                        ui.label(
                            RichText::new("Cine y TV en vivo · Motor nativo Rust + LibVLC")
                                .size(14.0)
                                .color(TEXT_SECONDARY),
                        );

                        ui.add_space(12.0);

                        // Engine Live Status Badge
                        if let Ok(ref player) = self.player {
                            Frame::new()
                                .fill(Color32::from_rgba_unmultiplied(16, 185, 129, 22))
                                .corner_radius(20.0)
                                .inner_margin(Margin::symmetric(12, 4))
                                .stroke(Stroke::new(
                                    1.0_f32,
                                    Color32::from_rgba_unmultiplied(16, 185, 129, 75),
                                ))
                                .show(ui, |ui| {
                                    ui.label(
                                        RichText::new(format!(
                                            "● LibVLC 64-bit listo  ·  {}",
                                            player.vlc_path_info
                                        ))
                                        .size(11.5)
                                        .color(EMERALD),
                                    );
                                });
                        }

                        ui.add_space(22.0);

                        // Primary Action Pills
                        ui.horizontal(|ui| {
                            let btns_w = 340.0;
                            let pad = ((ui.available_width() - btns_w) * 0.5).max(0.0);
                            ui.add_space(pad);

                            if ui
                                .add(
                                    egui::Button::new(
                                        RichText::new("+ Añadir lista URL")
                                            .size(13.5)
                                            .strong()
                                            .color(BG_VOID),
                                    )
                                    .fill(ACCENT)
                                    .corner_radius(10.0)
                                    .min_size(Vec2::new(164.0, 38.0)),
                                )
                                .clicked()
                            {
                                self.show_add_url_modal = true;
                            }

                            ui.add_space(10.0);

                            if ui
                                .add(
                                    egui::Button::new(
                                        RichText::new("Abrir archivo M3U")
                                            .size(13.5)
                                            .color(TEXT_PRIMARY),
                                    )
                                    .fill(BG_SURFACE)
                                    .stroke(Stroke::new(1.0_f32, HAIRLINE_STRONG))
                                    .corner_radius(10.0)
                                    .min_size(Vec2::new(164.0, 38.0)),
                                )
                                .clicked()
                            {
                                self.open_local_m3u_dialog();
                            }
                        });
                    });

                    // Quick-Play Channel Cards Grid (up to 6 featured channels)
                    if !self.channels.is_empty() {
                        ui.add_space(28.0);
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new("Acceso rápido")
                                    .size(14.5)
                                    .strong()
                                    .color(TEXT_PRIMARY),
                            );
                            ui.label(
                                RichText::new(format!("·  {} disponibles", self.channels.len()))
                                    .size(12.5)
                                    .color(TEXT_DIM),
                            );
                        });
                        ui.add_space(10.0);

                        let preview_count = self.channels.len().min(6);
                        let cols = if content_w >= 620.0 { 3 } else { 2 };
                        let gap = 12.0;
                        let tile_w =
                            ((ui.available_width() - gap * (cols as f32 - 1.0)) / cols as f32)
                                .max(160.0);
                        let tile_h = 92.0;

                        for chunk_start in (0..preview_count).step_by(cols) {
                            ui.horizontal(|ui| {
                                ui.spacing_mut().item_spacing.x = gap;
                                for offset in 0..cols {
                                    let idx = chunk_start + offset;
                                    if idx >= preview_count {
                                        break;
                                    }
                                    let ch = &self.channels[idx];
                                    if render_home_channel_tile(
                                        ui,
                                        &mut self.logos,
                                        ch,
                                        Vec2::new(tile_w, tile_h),
                                    ) {
                                        tile_to_play = Some(ch.clone());
                                    }
                                }
                            });
                            ui.add_space(gap);
                        }
                    }

                    ui.add_space(10.0);
                    ui.vertical_centered(|ui| {
                        ui.label(
                            RichText::new(
                                "Consejo: también puedes arrastrar archivos .m3u, .m3u8 o subtítulos .srt directamente sobre esta ventana.",
                            )
                            .size(12.0)
                            .color(TEXT_DIM),
                        );
                    });
                });
        });

        if let Some(ch) = tile_to_play {
            self.play_channel(ch);
        }
    }

    // =========================================================================
    // 5. FLOATING TOP INFO HEADER (Inside Cinema Stage)
    // =========================================================================
    fn render_floating_top_hud(&mut self, ctx: &egui::Context, stage_rect: Rect, ch: &Channel) {
        let margin_x = 20.0;
        let top_w = (stage_rect.width() - margin_x * 2.0).max(200.0);
        let anim_time = ctx.input(|i| i.time);

        egui::Area::new(Id::new("cinema-top-hud"))
            .fixed_pos(Pos2::new(stage_rect.left() + margin_x, stage_rect.top() + 14.0))
            .constrain(false)
            .order(Order::Foreground)
            .show(ctx, |ui| {
                ui.allocate_ui_with_layout(
                    Vec2::new(top_w, 44.0),
                    Layout::left_to_right(Align::Center),
                    |ui| {
                    // Pulsing LIVE or VOD Pill
                    if !self.status.is_seekable
                        && matches!(
                            self.status.state,
                            PlaybackState::Playing | PlaybackState::Buffering
                        )
                    {
                        let pulse = ((anim_time * 3.5).sin() * 0.5 + 0.5) as f32;
                        let dot_alpha = (140.0 + pulse * 115.0) as u8;
                        Frame::new()
                            .fill(Color32::from_rgba_unmultiplied(244, 63, 94, 42))
                            .corner_radius(20.0)
                            .inner_margin(Margin::symmetric(10, 4))
                            .stroke(Stroke::new(
                                1.0_f32,
                                Color32::from_rgba_unmultiplied(244, 63, 94, 150),
                            ))
                            .show(ui, |ui| {
                                ui.horizontal(|ui| {
                                    let (dot_r, _) =
                                        ui.allocate_exact_size(Vec2::splat(8.0), Sense::hover());
                                    ui.painter().circle_filled(
                                        dot_r.center(),
                                        3.5,
                                        Color32::from_rgba_unmultiplied(244, 63, 94, dot_alpha),
                                    );
                                    ui.label(
                                        RichText::new("EN VIVO")
                                            .size(11.0)
                                            .strong()
                                            .color(Color32::from_rgb(255, 195, 205)),
                                    );
                                });
                            });
                        ui.add_space(10.0);
                    }

                    // Channel Title & Group
                    ui.vertical(|ui| {
                        ui.spacing_mut().item_spacing.y = 1.0;
                        ui.label(
                            RichText::new(&ch.name)
                                .size(17.0)
                                .strong()
                                .color(TEXT_PRIMARY),
                        );
                        ui.label(
                            RichText::new(&ch.group)
                                .size(12.0)
                                .color(TEXT_SECONDARY),
                        );
                    });

                    // Right-aligned badges & actions
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        if self.is_fullscreen {
                            if glass_icon_button(
                                ui,
                                Icon::FullscreenExit,
                                "Salir de pantalla completa (Esc)",
                                false,
                                TEXT_PRIMARY,
                            ) {
                                self.set_fullscreen(ctx, false);
                            }
                            ui.add_space(6.0);
                        }

                        let is_fav = self.state.is_favorite(&ch.url);
                        if glass_icon_button(
                            ui,
                            if is_fav {
                                Icon::StarFilled
                            } else {
                                Icon::StarOutline
                            },
                            if is_fav {
                                "Quitar de favoritos"
                            } else {
                                "Añadir a favoritos"
                            },
                            is_fav,
                            if is_fav { GOLD } else { TEXT_PRIMARY },
                        ) {
                            self.state.toggle_favorite(&ch.url);
                            self.state.save();
                            if self.sidebar_tab == SidebarTab::Favorites {
                                self.filter_dirty = true;
                            }
                        }

                        if self.status.video_width > 0 && self.status.video_height > 0 {
                            ui.add_space(8.0);
                            let quality_tag = if self.status.video_height >= 2160 {
                                "4K"
                            } else if self.status.video_height >= 1080 {
                                "FHD"
                            } else if self.status.video_height >= 720 {
                                "HD"
                            } else {
                                "SD"
                            };
                            Frame::new()
                                .fill(Color32::from_rgba_unmultiplied(12, 16, 26, 200))
                                .corner_radius(8.0)
                                .inner_margin(Margin::symmetric(9, 4))
                                .stroke(Stroke::new(1.0_f32, HAIRLINE_STRONG))
                                .show(ui, |ui| {
                                    ui.horizontal(|ui| {
                                        ui.label(
                                            RichText::new(quality_tag)
                                                .size(10.5)
                                                .strong()
                                                .color(ACCENT),
                                        );
                                        ui.label(
                                            RichText::new(format!(
                                                "{}×{}",
                                                self.status.video_width,
                                                self.status.video_height
                                            ))
                                            .size(11.0)
                                            .color(TEXT_SECONDARY),
                                        );
                                    });
                                });
                        }
                    });
                });
            });
    }

    // =========================================================================
    // 6. FLOATING FROSTED-GLASS CONTROL DOCK (Custom Sliders & Vector Buttons)
    // =========================================================================
    fn render_floating_control_dock(&mut self, ctx: &egui::Context, stage_rect: Rect) {
        let show_seek = self.status.is_seekable && self.status.length_ms > 0;
        let dock_w = (stage_rect.width() - 36.0).clamp(320.0, 960.0);
        let dock_h = if show_seek { 90.0 } else { 60.0 };
        let dock_pos = Pos2::new(
            stage_rect.center().x - dock_w * 0.5,
            stage_rect.bottom() - dock_h - 18.0,
        );
        let inner_w = (dock_w - 36.0).max(260.0);

        egui::Area::new(Id::new("cinema-bottom-dock"))
            .fixed_pos(dock_pos)
            .constrain(false)
            .order(Order::Foreground)
            .show(ctx, |ui| {
                Frame::new()
                    .fill(Color32::from_rgba_unmultiplied(12, 16, 26, 224))
                    .corner_radius(16.0)
                    .inner_margin(Margin::symmetric(18, 10))
                    .stroke(Stroke::new(1.0_f32, HAIRLINE_STRONG))
                    .show(ui, |ui| {
                        ui.set_width(inner_w);
                        // Custom Sleek Seek Timeline (VOD / Rewindable Streams)
                        if show_seek {
                            ui.allocate_ui_with_layout(
                                Vec2::new(inner_w, 22.0),
                                Layout::left_to_right(Align::Center),
                                |ui| {
                                    let pos = self.seeking_preview.unwrap_or(self.status.position);
                                    let cur_ms = (pos * self.status.length_ms as f32) as i64;

                                    ui.label(
                                        RichText::new(format_duration(cur_ms))
                                            .size(11.5)
                                            .color(TEXT_PRIMARY),
                                    );
                                    ui.add_space(6.0);

                                    let bar_w = (ui.available_width() - 56.0).max(80.0);
                                    let (new_pos, dragging, released) =
                                        custom_seek_bar(ui, bar_w, pos);
                                    if dragging {
                                        self.seeking_preview = Some(new_pos);
                                    }
                                    if released {
                                        self.seeking_preview = None;
                                        if let Ok(ref player) = self.player {
                                            player.seek(new_pos);
                                        }
                                    }

                                    ui.add_space(6.0);
                                    ui.label(
                                        RichText::new(format_duration(self.status.length_ms))
                                            .size(11.5)
                                            .color(TEXT_SECONDARY),
                                    );
                                },
                            );
                            ui.add_space(6.0);
                        }

                        // Main Controls Row (strictly bounded height!)
                        ui.allocate_ui_with_layout(
                            Vec2::new(inner_w, 40.0),
                            Layout::left_to_right(Align::Center),
                            |ui| {
                            // Transport Left
                            if glass_icon_button(
                                ui,
                                Icon::Prev,
                                "Canal anterior (RePág)",
                                false,
                                TEXT_PRIMARY,
                            ) {
                                self.play_relative_channel(-1);
                            }

                            ui.add_space(4.0);

                            // Primary Glowing Circular Play / Pause Button
                            let is_playing = self.status.state == PlaybackState::Playing;
                            let (play_rect, play_resp) =
                                ui.allocate_exact_size(Vec2::splat(38.0), Sense::click());
                            let btn_bg = if play_resp.hovered() {
                                Color32::from_rgb(103, 210, 255)
                            } else {
                                ACCENT
                            };
                            // Subtle outer glow
                            ui.painter().circle_filled(
                                play_rect.center(),
                                22.0,
                                Color32::from_rgba_unmultiplied(56, 189, 248, 35),
                            );
                            ui.painter().circle_filled(play_rect.center(), 19.0, btn_bg);
                            paint_icon(
                                ui.painter(),
                                play_rect.shrink(9.0),
                                if is_playing { Icon::Pause } else { Icon::Play },
                                BG_VOID,
                            );
                            if play_resp
                                .on_hover_text("Reproducir / Pausar (Espacio)")
                                .clicked()
                            {
                                if self.current_channel.is_some() {
                                    if matches!(
                                        self.status.state,
                                        PlaybackState::Stopped
                                            | PlaybackState::Ended
                                            | PlaybackState::Error
                                    ) {
                                        if let Some(ch) = self.current_channel.clone() {
                                            self.play_channel(ch);
                                        }
                                    } else if let Ok(ref player) = self.player {
                                        player.toggle_pause();
                                    }
                                } else if !self.channels.is_empty() {
                                    let first = self.channels[0].clone();
                                    self.play_channel(first);
                                }
                            }

                            ui.add_space(4.0);

                            if glass_icon_button(
                                ui,
                                Icon::Next,
                                "Canal siguiente (AvPág)",
                                false,
                                TEXT_PRIMARY,
                            ) {
                                self.play_relative_channel(1);
                            }

                            if glass_icon_button(
                                ui,
                                Icon::Stop,
                                "Detener reproducción",
                                false,
                                TEXT_SECONDARY,
                            ) {
                                if let Ok(ref player) = self.player {
                                    player.stop();
                                }
                                self.video_texture = None;
                            }

                            if glass_icon_button(
                                ui,
                                Icon::Refresh,
                                "Reconectar stream",
                                false,
                                TEXT_SECONDARY,
                            ) {
                                if let Some(ch) = self.current_channel.clone() {
                                    self.play_channel(ch);
                                }
                            }

                            ui.add_space(8.0);
                            // Vertical hairline divider
                            let (div_r, _) =
                                ui.allocate_exact_size(Vec2::new(1.0, 22.0), Sense::hover());
                            ui.painter().rect_filled(div_r, CornerRadius::ZERO, HAIRLINE_STRONG);
                            ui.add_space(8.0);

                            // Volume Icon + Custom Glowing Volume Bar (0-150%)
                            let muted_or_zero = self.state.muted || self.state.volume == 0;
                            if glass_icon_button(
                                ui,
                                if muted_or_zero {
                                    Icon::VolumeMuted
                                } else {
                                    Icon::VolumeHigh
                                },
                                "Silenciar / Activar sonido (M)",
                                muted_or_zero,
                                if muted_or_zero { LIVE_ROSE } else { TEXT_PRIMARY },
                            ) {
                                self.state.muted = !self.state.muted;
                                if let Ok(ref player) = self.player {
                                    player.set_mute(self.state.muted);
                                }
                                self.state.save();
                            }

                            let (new_vol, vol_changed, vol_released) =
                                custom_volume_bar(ui, 88.0, self.state.volume, self.state.muted);
                            if vol_changed {
                                self.state.volume = new_vol;
                                if new_vol > 0 && self.state.muted {
                                    self.state.muted = false;
                                    if let Ok(ref player) = self.player {
                                        player.set_mute(false);
                                    }
                                }
                                if let Ok(ref player) = self.player {
                                    player.set_volume(new_vol);
                                }
                            }
                            if vol_released {
                                self.state.save();
                            }

                            ui.add_space(4.0);
                            let vol_color = if self.state.volume > 100 {
                                AMBER
                            } else {
                                TEXT_SECONDARY
                            };
                            ui.label(
                                RichText::new(format!("{}%", self.state.volume))
                                    .size(11.5)
                                    .color(vol_color),
                            );

                            // Right-aligned Advanced Controls
                            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                                if glass_icon_button(
                                    ui,
                                    if self.is_fullscreen {
                                        Icon::FullscreenExit
                                    } else {
                                        Icon::FullscreenEnter
                                    },
                                    "Pantalla completa (F / Doble clic)",
                                    self.is_fullscreen,
                                    TEXT_PRIMARY,
                                ) {
                                    self.set_fullscreen(ctx, !self.is_fullscreen);
                                }

                                ui.add_space(6.0);

                                // Aspect Ratio Pill Menu
                                let aspect_text = self.state.aspect_ratio.short_label();
                                let aspect_custom = self.state.aspect_ratio != AspectRatioMode::Auto;
                                pill_menu(
                                    ui,
                                    "dock-aspect-menu",
                                    Icon::AspectRatio,
                                    aspect_text,
                                    aspect_custom,
                                    |ui| {
                                        ui.label(
                                            RichText::new("Relación de aspecto (A)")
                                                .size(11.5)
                                                .color(TEXT_SECONDARY),
                                        );
                                        ui.separator();
                                        for mode in AspectRatioMode::ALL {
                                            let sel = self.state.aspect_ratio == mode;
                                            if ui.selectable_label(sel, mode.label()).clicked() {
                                                self.state.aspect_ratio = mode;
                                                self.state.save();
                                                self.show_toast(format!(
                                                    "Aspecto: {}",
                                                    mode.label()
                                                ));
                                                ui.close_menu();
                                            }
                                        }
                                    },
                                );

                                ui.add_space(4.0);

                                // Subtitles Pill Menu
                                let sub_active = self.status.current_sub_track != -1;
                                let mut open_ext_sub = false;
                                pill_menu(
                                    ui,
                                    "dock-sub-menu",
                                    Icon::Subtitles,
                                    "CC",
                                    sub_active,
                                    |ui| {
                                        ui.label(
                                            RichText::new("Subtítulos")
                                                .size(11.5)
                                                .color(TEXT_SECONDARY),
                                        );
                                        ui.separator();
                                        if self.status.sub_tracks.is_empty() {
                                            ui.label(
                                                RichText::new("Sin pistas integradas")
                                                    .size(12.0)
                                                    .color(TEXT_DIM),
                                            );
                                        } else {
                                            let mut chosen: Option<i32> = None;
                                            for tr in &self.status.sub_tracks {
                                                let sel = self.status.current_sub_track == tr.id;
                                                let lbl = if tr.id == -1 {
                                                    "Desactivados".to_string()
                                                } else {
                                                    tr.name.clone()
                                                };
                                                if ui.selectable_label(sel, lbl).clicked() {
                                                    chosen = Some(tr.id);
                                                    ui.close_menu();
                                                }
                                            }
                                            if let Some(id) = chosen {
                                                if let Ok(ref player) = self.player {
                                                    player.set_sub_track(id);
                                                }
                                            }
                                        }
                                        ui.separator();
                                        if ui
                                            .button("Cargar archivo (.srt / .ass / .vtt)...")
                                            .clicked()
                                        {
                                            open_ext_sub = true;
                                            ui.close_menu();
                                        }
                                    },
                                );
                                if open_ext_sub {
                                    self.open_external_subtitle_dialog();
                                }

                                ui.add_space(4.0);

                                // Audio Tracks Pill Menu
                                let audio_count = self
                                    .status
                                    .audio_tracks
                                    .iter()
                                    .filter(|t| t.id != -1)
                                    .count();
                                let audio_lbl = if audio_count > 1 {
                                    format!("Audio ({audio_count})")
                                } else {
                                    "Audio".to_string()
                                };
                                pill_menu(
                                    ui,
                                    "dock-audio-menu",
                                    Icon::AudioTracks,
                                    &audio_lbl,
                                    audio_count > 1,
                                    |ui| {
                                        ui.label(
                                            RichText::new("Pistas de audio")
                                                .size(11.5)
                                                .color(TEXT_SECONDARY),
                                        );
                                        ui.separator();
                                        if self.status.audio_tracks.is_empty() {
                                            ui.label(
                                                RichText::new("Sin pistas detectadas aún")
                                                    .size(12.0)
                                                    .color(TEXT_DIM),
                                            );
                                        } else {
                                            let mut chosen: Option<i32> = None;
                                            for tr in &self.status.audio_tracks {
                                                let sel = self.status.current_audio_track == tr.id;
                                                let lbl = if tr.id == -1 {
                                                    "Desactivar audio".to_string()
                                                } else {
                                                    tr.name.clone()
                                                };
                                                if ui.selectable_label(sel, lbl).clicked() {
                                                    chosen = Some(tr.id);
                                                    ui.close_menu();
                                                }
                                            }
                                            if let Some(id) = chosen {
                                                if let Ok(ref player) = self.player {
                                                    player.set_audio_track(id);
                                                }
                                            }
                                        }
                                    },
                                );
                            });
                        });
                    });
            });
    }

    // =========================================================================
    // 7. MODALS (Add URL & Settings)
    // =========================================================================
    fn render_modals(&mut self, ctx: &egui::Context) {
        if self.show_add_url_modal {
            let mut open = self.show_add_url_modal;
            egui::Window::new("Añadir lista IPTV por URL")
                .open(&mut open)
                .collapsible(false)
                .resizable(false)
                .anchor(Align2::CENTER_CENTER, Vec2::ZERO)
                .fixed_size(Vec2::new(450.0, 195.0))
                .show(ctx, |ui| {
                    ui.add_space(6.0);
                    ui.label(
                        RichText::new("Nombre de la lista (opcional)")
                            .size(12.0)
                            .color(TEXT_SECONDARY),
                    );
                    ui.add_space(3.0);
                    ui.add_sized(
                        Vec2::new(ui.available_width(), 32.0),
                        egui::TextEdit::singleline(&mut self.url_input_name)
                            .hint_text("Ej: Mi lista TDT / Deportes")
                            .margin(Margin::symmetric(10, 7)),
                    );
                    ui.add_space(12.0);
                    ui.label(
                        RichText::new("Dirección URL de la lista M3U / M3U8")
                            .size(12.0)
                            .color(TEXT_SECONDARY),
                    );
                    ui.add_space(3.0);
                    let url_resp = ui.add_sized(
                        Vec2::new(ui.available_width(), 32.0),
                        egui::TextEdit::singleline(&mut self.url_input_addr)
                            .hint_text("https://ejemplo.com/lista.m3u8")
                            .margin(Margin::symmetric(10, 7)),
                    );
                    ui.add_space(16.0);

                    let submit_enter =
                        url_resp.lost_focus() && ui.input(|i| i.key_pressed(Key::Enter));
                    let mut should_add = submit_enter;

                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        let valid = self.url_input_addr.trim().starts_with("http://")
                            || self.url_input_addr.trim().starts_with("https://");
                        if ui
                            .add_enabled(
                                valid,
                                egui::Button::new(
                                    RichText::new("Cargar lista").strong().color(BG_VOID),
                                )
                                .fill(ACCENT)
                                .corner_radius(8.0)
                                .min_size(Vec2::new(118.0, 34.0)),
                            )
                            .clicked()
                        {
                            should_add = true;
                        }
                        if ui
                            .add(
                                egui::Button::new("Cancelar")
                                    .fill(BG_SURFACE)
                                    .corner_radius(8.0)
                                    .min_size(Vec2::new(88.0, 34.0)),
                            )
                            .clicked()
                        {
                            self.show_add_url_modal = false;
                        }
                    });

                    if should_add {
                        let name = std::mem::take(&mut self.url_input_name);
                        let url = std::mem::take(&mut self.url_input_addr);
                        self.add_url_playlist(name, url);
                        self.show_add_url_modal = false;
                    }
                });
            self.show_add_url_modal = open && self.show_add_url_modal;
        }

        if self.show_settings_modal {
            let mut open = self.show_settings_modal;
            egui::Window::new("Ajustes y Atajos de Teclado")
                .open(&mut open)
                .collapsible(false)
                .resizable(false)
                .anchor(Align2::CENTER_CENTER, Vec2::ZERO)
                .fixed_size(Vec2::new(520.0, 470.0))
                .show(ctx, |ui| {
                    ui.add_space(4.0);
                    ui.label(
                        RichText::new("Búfer de red (caché IPTV)")
                            .strong()
                            .color(TEXT_PRIMARY),
                    );
                    ui.add_space(6.0);
                    ui.horizontal(|ui| {
                        for (ms, label) in [
                            (500, "500 ms · Baja latencia"),
                            (1500, "1500 ms · Estándar"),
                            (3000, "3000 ms · Estable"),
                            (5000, "5000 ms · Máx"),
                        ] {
                            let sel = self.state.network_caching_ms == ms;
                            if ui
                                .add(
                                    egui::Button::new(
                                        RichText::new(label).size(11.5).color(if sel {
                                            BG_VOID
                                        } else {
                                            TEXT_PRIMARY
                                        }),
                                    )
                                    .fill(if sel { ACCENT } else { BG_SURFACE })
                                    .corner_radius(8.0),
                                )
                                .clicked()
                            {
                                self.state.network_caching_ms = ms;
                                self.state.save();
                                self.show_toast(format!("Búfer de red: {ms} ms"));
                            }
                        }
                    });

                    ui.add_space(14.0);
                    ui.separator();
                    ui.add_space(10.0);

                    ui.label(
                        RichText::new("Listas guardadas")
                            .strong()
                            .color(TEXT_PRIMARY),
                    );
                    ui.add_space(6.0);
                    let mut delete_id: Option<String> = None;
                    let mut copied_msg: Option<String> = None;
                    ScrollArea::vertical().max_height(155.0).show(ui, |ui| {
                        for pl in &self.state.playlists {
                            let (origin_text, copy_value) = match &pl.origin {
                                PlaylistOrigin::Demo => {
                                    ("Lista de prueba integrada".to_string(), None)
                                }
                                PlaylistOrigin::Url(u) => (u.clone(), Some(u.clone())),
                                PlaylistOrigin::File(p) => {
                                    let s = p.display().to_string();
                                    (s.clone(), Some(s))
                                }
                            };

                            Frame::new()
                                .fill(BG_SURFACE)
                                .corner_radius(8.0)
                                .inner_margin(Margin::symmetric(10, 8))
                                .stroke(Stroke::new(1.0_f32, HAIRLINE))
                                .show(ui, |ui| {
                                    ui.horizontal(|ui| {
                                        ui.label(
                                            RichText::new(&pl.name)
                                                .strong()
                                                .color(TEXT_PRIMARY),
                                        );
                                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                                            if pl.origin != PlaylistOrigin::Demo
                                                && ui
                                                    .add(
                                                        egui::Button::new(
                                                            RichText::new("Eliminar")
                                                                .size(11.5)
                                                                .color(LIVE_ROSE),
                                                        )
                                                        .fill(Color32::from_rgba_unmultiplied(
                                                            244, 63, 94, 24,
                                                        ))
                                                        .corner_radius(6.0),
                                                    )
                                                    .clicked()
                                            {
                                                delete_id = Some(pl.id.clone());
                                            }
                                            if let Some(ref val) = copy_value {
                                                if ui
                                                    .add(
                                                        egui::Button::new(
                                                            RichText::new("Copiar")
                                                                .size(11.5)
                                                                .color(ACCENT),
                                                        )
                                                        .fill(Color32::from_rgba_unmultiplied(
                                                            56, 189, 248, 24,
                                                        ))
                                                        .corner_radius(6.0),
                                                    )
                                                    .on_hover_text("Copiar enlace o ruta al portapapeles")
                                                    .clicked()
                                                {
                                                    ctx.copy_text(val.clone());
                                                    copied_msg = Some(format!(
                                                        "Enlace de «{}» copiado",
                                                        pl.name
                                                    ));
                                                }
                                            }
                                        });
                                    });
                                    ui.add_space(2.0);
                                    ui.add(
                                        egui::Label::new(
                                            RichText::new(&origin_text)
                                                .size(11.0)
                                                .color(TEXT_SECONDARY),
                                        )
                                        .truncate(),
                                    )
                                    .on_hover_text(&origin_text);
                                });
                            ui.add_space(5.0);
                        }
                    });
                    if let Some(msg) = copied_msg {
                        self.show_toast(msg);
                    }
                    if let Some(id) = delete_id {
                        self.state.playlists.retain(|p| p.id != id);
                        if self.state.active_playlist_id.as_deref() == Some(&id) {
                            if let Some(first) = self.state.playlists.first().cloned() {
                                self.load_playlist_by_id(&first.id);
                            }
                        }
                        self.state.save();
                    }

                    ui.add_space(14.0);
                    ui.separator();
                    ui.add_space(10.0);

                    ui.label(
                        RichText::new("Atajos de teclado")
                            .strong()
                            .color(TEXT_PRIMARY),
                    );
                    ui.add_space(6.0);
                    egui::Grid::new("shortcuts-grid")
                        .num_columns(2)
                        .spacing([24.0, 5.0])
                        .show(ui, |ui| {
                            for (key, desc) in [
                                ("Espacio", "Reproducir / Pausar"),
                                ("F  o  Doble clic", "Pantalla completa"),
                                ("Esc", "Salir de pantalla completa / cerrar modal"),
                                ("M", "Silenciar / Activar sonido"),
                                ("↑ / ↓", "Subir / Bajar volumen (0–150%)"),
                                ("A", "Cambiar relación de aspecto"),
                                ("S", "Mostrar / Ocultar panel de canales"),
                                ("RePág / AvPág", "Canal anterior / siguiente"),
                                ("Ctrl + F", "Buscar canal"),
                                ("Ctrl + O", "Abrir archivo M3U local"),
                            ] {
                                ui.label(RichText::new(key).strong().color(ACCENT));
                                ui.label(RichText::new(desc).color(TEXT_SECONDARY));
                                ui.end_row();
                            }
                        });
                });
            self.show_settings_modal = open;
        }
    }
}

impl eframe::App for LumenApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.poll_background_tasks(ctx);
        self.handle_drag_and_drop(ctx);
        self.handle_shortcuts(ctx);

        if !self.is_fullscreen {
            self.render_nav_rail(ctx);
            if self.state.sidebar_visible {
                self.render_channel_drawer(ctx);
            }
        }

        self.render_video_stage(ctx);
        self.render_modals(ctx);
    }
}

// =============================================================================
// CUSTOM BESPOKE UI COMPONENTS
// =============================================================================

fn rail_button(
    ui: &mut Ui,
    icon: Icon,
    tooltip: &str,
    active: bool,
    badge: Option<usize>,
    accent: Color32,
) -> bool {
    let (rect, resp) = ui.allocate_exact_size(Vec2::splat(44.0), Sense::click());
    let hovered = resp.hovered();

    let fill = if active {
        Color32::from_rgba_unmultiplied(accent.r(), accent.g(), accent.b(), 30)
    } else if hovered {
        BG_SURFACE
    } else {
        Color32::TRANSPARENT
    };

    ui.painter()
        .rect_filled(rect, CornerRadius::same(11), fill);

    if active {
        // Luminous left vertical pill indicator
        let bar = Rect::from_min_size(
            Pos2::new(rect.left() - 6.0, rect.center().y - 10.0),
            Vec2::new(3.0, 20.0),
        );
        ui.painter().rect_filled(bar, CornerRadius::same(2), accent);
    }

    let icon_color = if active {
        accent
    } else if hovered {
        TEXT_PRIMARY
    } else {
        TEXT_SECONDARY
    };
    paint_icon(ui.painter(), rect.shrink(11.0), icon, icon_color);

    if let Some(count) = badge {
        let badge_pos = Pos2::new(rect.right() - 7.0, rect.top() + 8.0);
        ui.painter().circle_filled(badge_pos, 7.5, accent);
        ui.painter().text(
            badge_pos,
            Align2::CENTER_CENTER,
            if count > 99 {
                "99".to_string()
            } else {
                count.to_string()
            },
            FontId::proportional(9.5),
            BG_VOID,
        );
    }

    resp.on_hover_text(tooltip).clicked()
}

#[allow(clippy::too_many_arguments)]
fn render_channel_card(
    ui: &mut Ui,
    logos: &mut LogoCache,
    ch: &Channel,
    index_num: usize,
    is_active: bool,
    is_fav: bool,
    status_state: PlaybackState,
    anim_time: f64,
) -> (bool, bool) {
    let desired_size = Vec2::new(ui.available_width(), 58.0);
    let (rect, resp) = ui.allocate_exact_size(desired_size, Sense::click());

    let fav_rect = Rect::from_center_size(
        Pos2::new(rect.right() - 22.0, rect.center().y),
        Vec2::new(28.0, 28.0),
    );
    let fav_resp = ui.interact(fav_rect, Id::new(("fav-card", &ch.id)), Sense::click());

    let fill = if is_active {
        BG_ACTIVE_TINT
    } else if resp.hovered() {
        BG_SURFACE_HOVER
    } else {
        BG_SURFACE
    };
    let stroke = if is_active {
        Stroke::new(1.0_f32, Color32::from_rgba_unmultiplied(56, 189, 248, 130))
    } else if resp.hovered() {
        Stroke::new(1.0_f32, HAIRLINE_STRONG)
    } else {
        Stroke::new(1.0_f32, HAIRLINE)
    };

    let painter = ui.painter();
    painter.rect(rect, CornerRadius::same(11), fill, stroke, StrokeKind::Inside);

    // Active left glow strip
    if is_active {
        let strip = Rect::from_min_size(
            Pos2::new(rect.left() + 2.0, rect.top() + 10.0),
            Vec2::new(3.0, rect.height() - 20.0),
        );
        painter.rect_filled(strip, CornerRadius::same(2), ACCENT);
    }

    // Squircle Logo / Monogram Container (40x40)
    let logo_rect = Rect::from_min_size(
        Pos2::new(rect.left() + 11.0, rect.center().y - 20.0),
        Vec2::splat(40.0),
    );
    let logo_tex = ch.logo.as_deref().and_then(|u| logos.get_or_request(u));
    if let Some(tex_id) = logo_tex {
        painter.rect(
            logo_rect,
            CornerRadius::same(9),
            Color32::from_rgb(10, 14, 22),
            Stroke::new(1.0_f32, HAIRLINE),
            StrokeKind::Inside,
        );
        painter.image(
            tex_id,
            logo_rect.shrink(3.0),
            Rect::from_min_max(Pos2::ZERO, Pos2::new(1.0, 1.0)),
            Color32::WHITE,
        );
    } else {
        let badge_bg = monogram_color(&ch.group);
        painter.rect_filled(logo_rect, CornerRadius::same(9), badge_bg);
        painter.text(
            logo_rect.center(),
            Align2::CENTER_CENTER,
            ch.initials(),
            FontId::proportional(13.5),
            Color32::WHITE,
        );
    }

    // Text column
    let eq_space = if is_active && status_state == PlaybackState::Playing {
        22.0
    } else {
        0.0
    };
    let text_left = logo_rect.right() + 11.0;
    let text_right = fav_rect.left() - 8.0 - eq_space;
    let text_clip = Rect::from_min_max(
        Pos2::new(text_left, rect.top() + 4.0),
        Pos2::new(text_right.max(text_left + 10.0), rect.bottom() - 4.0),
    );
    let clipped = painter.with_clip_rect(text_clip);

    clipped.text(
        Pos2::new(text_left, rect.top() + 20.0),
        Align2::LEFT_CENTER,
        &ch.name,
        FontId::proportional(13.5),
        if is_active { Color32::WHITE } else { TEXT_PRIMARY },
    );

    let sub = if is_active {
        format!("{}  ·  {}", status_state.label(), ch.group)
    } else {
        format!("{index_num:02}  ·  {}", ch.group)
    };
    clipped.text(
        Pos2::new(text_left, rect.top() + 39.0),
        Align2::LEFT_CENTER,
        sub,
        FontId::proportional(11.0),
        if is_active { ACCENT } else { TEXT_DIM },
    );

    // Animated equalizer bars when playing
    if is_active && status_state == PlaybackState::Playing {
        let eq_rect = Rect::from_center_size(
            Pos2::new(fav_rect.left() - 14.0, rect.center().y),
            Vec2::new(14.0, 14.0),
        );
        paint_equalizer(painter, eq_rect, anim_time, ACCENT);
    }

    // Crisp Vector Star
    let star_color = if is_fav {
        GOLD
    } else if fav_resp.hovered() {
        TEXT_PRIMARY
    } else if resp.hovered() {
        TEXT_SECONDARY
    } else {
        Color32::from_rgba_unmultiplied(148, 163, 184, 70)
    };
    paint_icon(
        painter,
        fav_rect.shrink(6.0),
        if is_fav {
            Icon::StarFilled
        } else {
            Icon::StarOutline
        },
        star_color,
    );

    let host_hint = url::Url::parse(&ch.url)
        .ok()
        .and_then(|u| u.host_str().map(|s| s.to_string()));
    let resp = if let Some(host) = host_hint {
        resp.on_hover_text(format!("{} — {}\nFuente: {}", ch.name, ch.group, host))
    } else {
        resp
    };

    (resp.clicked(), fav_resp.clicked())
}

fn render_home_channel_tile(
    ui: &mut Ui,
    logos: &mut LogoCache,
    ch: &Channel,
    size: Vec2,
) -> bool {
    let (rect, resp) = ui.allocate_exact_size(size, Sense::click());
    let hovered = resp.hovered();

    let fill = if hovered { BG_SURFACE_HOVER } else { BG_SURFACE };
    let stroke = if hovered {
        Stroke::new(1.0_f32, Color32::from_rgba_unmultiplied(56, 189, 248, 140))
    } else {
        Stroke::new(1.0_f32, HAIRLINE)
    };

    let painter = ui.painter();
    painter.rect(rect, CornerRadius::same(12), fill, stroke, StrokeKind::Inside);

    // Logo badge
    let logo_rect = Rect::from_min_size(
        Pos2::new(rect.left() + 12.0, rect.top() + 14.0),
        Vec2::splat(36.0),
    );
    if let Some(tex_id) = ch.logo.as_deref().and_then(|u| logos.get_or_request(u)) {
        painter.rect_filled(logo_rect, CornerRadius::same(8), Color32::from_rgb(10, 14, 22));
        painter.image(
            tex_id,
            logo_rect.shrink(3.0),
            Rect::from_min_max(Pos2::ZERO, Pos2::new(1.0, 1.0)),
            Color32::WHITE,
        );
    } else {
        painter.rect_filled(logo_rect, CornerRadius::same(8), monogram_color(&ch.group));
        painter.text(
            logo_rect.center(),
            Align2::CENTER_CENTER,
            ch.initials(),
            FontId::proportional(13.0),
            Color32::WHITE,
        );
    }

    // Hover play circle in top-right
    if hovered {
        let play_c = Pos2::new(rect.right() - 22.0, rect.top() + 22.0);
        painter.circle_filled(play_c, 12.0, ACCENT);
        paint_icon(
            painter,
            Rect::from_center_size(play_c, Vec2::splat(13.0)),
            Icon::Play,
            BG_VOID,
        );
    }

    // Text
    let clip = Rect::from_min_max(
        Pos2::new(rect.left() + 12.0, rect.top() + 54.0),
        Pos2::new(rect.right() - 12.0, rect.bottom() - 8.0),
    );
    let cp = painter.with_clip_rect(clip);
    cp.text(
        Pos2::new(rect.left() + 12.0, rect.top() + 63.0),
        Align2::LEFT_CENTER,
        &ch.name,
        FontId::proportional(12.5),
        TEXT_PRIMARY,
    );
    cp.text(
        Pos2::new(rect.left() + 12.0, rect.top() + 79.0),
        Align2::LEFT_CENTER,
        &ch.group,
        FontId::proportional(10.5),
        TEXT_DIM,
    );

    resp.clicked()
}

fn glass_icon_button(
    ui: &mut Ui,
    icon: Icon,
    tooltip: &str,
    highlighted: bool,
    color: Color32,
) -> bool {
    let (rect, resp) = ui.allocate_exact_size(Vec2::splat(34.0), Sense::click());
    let bg = if highlighted {
        Color32::from_rgba_unmultiplied(56, 189, 248, 30)
    } else if resp.hovered() {
        Color32::from_rgba_unmultiplied(255, 255, 255, 18)
    } else {
        Color32::TRANSPARENT
    };
    ui.painter()
        .rect_filled(rect, CornerRadius::same(9), bg);
    paint_icon(
        ui.painter(),
        rect.shrink(8.5),
        icon,
        if resp.hovered() { TEXT_PRIMARY } else { color },
    );
    resp.on_hover_text(tooltip).clicked()
}

fn pill_menu(
    ui: &mut Ui,
    id_salt: &str,
    icon: Icon,
    label: &str,
    active: bool,
    add_contents: impl FnOnce(&mut Ui),
) {
    let popup_id = ui.make_persistent_id(id_salt);
    let text_w = (label.len() as f32 * 6.8).max(20.0);
    let size = Vec2::new(text_w + 34.0, 30.0);
    let (rect, resp) = ui.allocate_exact_size(size, Sense::click());

    let fill = if active {
        Color32::from_rgba_unmultiplied(56, 189, 248, 34)
    } else if resp.hovered() {
        Color32::from_rgba_unmultiplied(255, 255, 255, 20)
    } else {
        Color32::from_rgba_unmultiplied(255, 255, 255, 10)
    };
    let stroke = if active {
        Stroke::new(1.0_f32, Color32::from_rgba_unmultiplied(56, 189, 248, 140))
    } else {
        Stroke::new(1.0_f32, HAIRLINE)
    };
    let fg = if active { ACCENT } else { TEXT_PRIMARY };

    ui.painter()
        .rect(rect, CornerRadius::same(15), fill, stroke, StrokeKind::Inside);

    let ico_rect = Rect::from_min_size(
        Pos2::new(rect.left() + 8.0, rect.center().y - 7.5),
        Vec2::splat(15.0),
    );
    paint_icon(ui.painter(), ico_rect, icon, fg);
    ui.painter().text(
        Pos2::new(ico_rect.right() + 6.0, rect.center().y),
        Align2::LEFT_CENTER,
        label,
        FontId::proportional(11.5),
        fg,
    );

    if resp.clicked() {
        ui.memory_mut(|m| m.toggle_popup(popup_id));
    }

    egui::popup_above_or_below_widget(
        ui,
        popup_id,
        &resp,
        egui::AboveOrBelow::Above,
        egui::PopupCloseBehavior::CloseOnClickOutside,
        |ui| {
            ui.set_min_width(185.0);
            add_contents(ui);
        },
    );
}

fn custom_seek_bar(ui: &mut Ui, width: f32, pos: f32) -> (f32, bool, bool) {
    let (rect, resp) = ui.allocate_exact_size(Vec2::new(width, 20.0), Sense::click_and_drag());
    let hovered = resp.hovered() || resp.dragged();
    let track_h = if hovered { 6.0 } else { 4.0 };

    let mut out_pos = pos.clamp(0.0, 1.0);
    if (resp.clicked() || resp.dragged()) && rect.width() > 1.0 {
        if let Some(p) = resp.interact_pointer_pos() {
            out_pos = ((p.x - rect.left()) / rect.width()).clamp(0.0, 1.0);
        }
    }

    let cy = rect.center().y;
    let track = Rect::from_min_max(
        Pos2::new(rect.left(), cy - track_h * 0.5),
        Pos2::new(rect.right(), cy + track_h * 0.5),
    );
    let fill = Rect::from_min_max(
        track.min,
        Pos2::new(track.left() + track.width() * out_pos, track.max.y),
    );

    let painter = ui.painter();
    painter.rect_filled(
        track,
        CornerRadius::same(4),
        Color32::from_rgba_unmultiplied(255, 255, 255, 34),
    );
    painter.rect_filled(fill, CornerRadius::same(4), ACCENT);

    let thumb_x = fill.right();
    let thumb_r = if hovered { 6.5 } else { 4.5 };
    if hovered {
        painter.circle_filled(
            Pos2::new(thumb_x, cy),
            thumb_r + 3.5,
            Color32::from_rgba_unmultiplied(56, 189, 248, 55),
        );
    }
    painter.circle_filled(Pos2::new(thumb_x, cy), thumb_r, Color32::WHITE);

    (out_pos, resp.dragged(), resp.drag_stopped() || resp.clicked())
}

fn custom_volume_bar(ui: &mut Ui, width: f32, volume: i32, muted: bool) -> (i32, bool, bool) {
    let (rect, resp) = ui.allocate_exact_size(Vec2::new(width, 22.0), Sense::click_and_drag());
    let hovered = resp.hovered() || resp.dragged();
    let mut out_vol = volume.clamp(0, 150);
    let mut changed = false;

    if (resp.clicked() || resp.dragged()) && rect.width() > 1.0 {
        if let Some(p) = resp.interact_pointer_pos() {
            let frac = ((p.x - rect.left()) / rect.width()).clamp(0.0, 1.0);
            let next = (frac * 150.0).round() as i32;
            if next != out_vol {
                out_vol = next;
                changed = true;
            }
        }
    }

    let cy = rect.center().y;
    let track_h = if hovered { 5.5 } else { 4.0 };
    let track = Rect::from_min_max(
        Pos2::new(rect.left(), cy - track_h * 0.5),
        Pos2::new(rect.right(), cy + track_h * 0.5),
    );
    let frac = if muted {
        0.0
    } else {
        (out_vol as f32 / 150.0).clamp(0.0, 1.0)
    };
    let fill = Rect::from_min_max(
        track.min,
        Pos2::new(track.left() + track.width() * frac, track.max.y),
    );
    let fill_color = if out_vol > 100 { AMBER } else { ACCENT };

    let painter = ui.painter();
    painter.rect_filled(
        track,
        CornerRadius::same(3),
        Color32::from_rgba_unmultiplied(255, 255, 255, 30),
    );
    // Subtle 100% tick marker on the track
    let tick_x = track.left() + track.width() * (100.0 / 150.0);
    painter.line_segment(
        [Pos2::new(tick_x, cy - 4.0), Pos2::new(tick_x, cy + 4.0)],
        Stroke::new(1.0_f32, Color32::from_rgba_unmultiplied(255, 255, 255, 45)),
    );
    if frac > 0.0 {
        painter.rect_filled(fill, CornerRadius::same(3), fill_color);
    }

    let thumb_r = if hovered { 5.5 } else { 4.0 };
    painter.circle_filled(
        Pos2::new(fill.right(), cy),
        thumb_r,
        if muted { TEXT_DIM } else { Color32::WHITE },
    );

    (out_vol, changed, resp.drag_stopped() || resp.clicked())
}

fn paint_vertical_vignette(
    painter: &egui::Painter,
    stage: Rect,
    from_top: bool,
    height: f32,
    max_alpha: u8,
) {
    let bands = 14usize;
    let band_h = height / bands as f32;
    for i in 0..bands {
        let t = (i as f32 + 0.5) / bands as f32;
        // Smooth ease-out curve so gradient melts naturally into video
        let alpha_f = if from_top {
            (1.0 - t).powf(1.8)
        } else {
            t.powf(1.8)
        };
        let a = (alpha_f * max_alpha as f32).round() as u8;
        let y0 = if from_top {
            stage.top() + i as f32 * band_h
        } else {
            stage.bottom() - height + i as f32 * band_h
        };
        let r = Rect::from_min_max(
            Pos2::new(stage.left(), y0),
            Pos2::new(stage.right(), y0 + band_h + 0.5),
        );
        painter.rect_filled(r, CornerRadius::ZERO, Color32::from_rgba_unmultiplied(4, 6, 10, a));
    }
}

fn matches_filter(ch: &Channel, query_lower: &str, selected_cat: Option<&str>) -> bool {
    if let Some(cat) = selected_cat {
        if ch.group != cat {
            return false;
        }
    }
    if query_lower.is_empty() {
        return true;
    }
    ch.name.to_ascii_lowercase().contains(query_lower)
        || ch.group.to_ascii_lowercase().contains(query_lower)
}

fn compute_video_geometry(
    stage: Rect,
    tex_size: Vec2,
    mode: AspectRatioMode,
) -> (Rect, Rect) {
    let full_uv = Rect::from_min_max(Pos2::ZERO, Pos2::new(1.0, 1.0));
    if stage.width() <= 1.0 || stage.height() <= 1.0 || tex_size.x <= 1.0 || tex_size.y <= 1.0 {
        return (stage, full_uv);
    }

    let natural_ratio = tex_size.x / tex_size.y;
    let stage_ratio = stage.width() / stage.height();

    match mode {
        AspectRatioMode::Stretch => (stage, full_uv),
        AspectRatioMode::Zoom => {
            if natural_ratio > stage_ratio {
                let visible_u = stage_ratio / natural_ratio;
                let margin = (1.0 - visible_u) * 0.5;
                let uv = Rect::from_min_max(Pos2::new(margin, 0.0), Pos2::new(1.0 - margin, 1.0));
                (stage, uv)
            } else {
                let visible_v = natural_ratio / stage_ratio;
                let margin = (1.0 - visible_v) * 0.5;
                let uv = Rect::from_min_max(Pos2::new(0.0, margin), Pos2::new(1.0, 1.0 - margin));
                (stage, uv)
            }
        }
        other => {
            let target_ratio = other.fixed_ratio().unwrap_or(natural_ratio);
            let (w, h) = if stage_ratio > target_ratio {
                (stage.height() * target_ratio, stage.height())
            } else {
                (stage.width(), stage.width() / target_ratio)
            };
            let dest = Rect::from_center_size(stage.center(), Vec2::new(w, h));
            (dest, full_uv)
        }
    }
}

fn format_duration(ms: i64) -> String {
    let total_secs = (ms.max(0)) / 1000;
    let h = total_secs / 3600;
    let m = (total_secs % 3600) / 60;
    let s = total_secs % 60;
    if h > 0 {
        format!("{h}:{m:02}:{s:02}")
    } else {
        format!("{m:02}:{s:02}")
    }
}

fn monogram_color(seed: &str) -> Color32 {
    let palette = [
        Color32::from_rgb(14, 116, 144),
        Color32::from_rgb(79, 70, 229),
        Color32::from_rgb(147, 51, 234),
        Color32::from_rgb(219, 39, 119),
        Color32::from_rgb(5, 150, 105),
        Color32::from_rgb(217, 119, 6),
    ];
    let hash = seed
        .bytes()
        .fold(0usize, |acc, b| acc.wrapping_mul(31).wrapping_add(b as usize));
    palette[hash % palette.len()]
}

fn configure_fonts_and_theme(ctx: &egui::Context) {
    let mut fonts = egui::FontDefinitions::default();

    #[cfg(target_os = "windows")]
    {
        // Prefer Segoe UI Variable / Segoe UI for sharp native Windows 11 typography
        let font_candidates = [
            r"C:\Windows\Fonts\SegUIVar.ttf",
            r"C:\Windows\Fonts\segoeui.ttf",
        ];
        for path in font_candidates {
            if let Ok(bytes) = std::fs::read(path) {
                fonts
                    .font_data
                    .insert("win_ui".to_owned(), egui::FontData::from_owned(bytes).into());
                if let Some(fam) = fonts.families.get_mut(&egui::FontFamily::Proportional) {
                    fam.insert(0, "win_ui".to_owned());
                }
                break;
            }
        }
        if let Ok(bytes) = std::fs::read(r"C:\Windows\Fonts\seguisym.ttf") {
            fonts.font_data.insert(
                "win_sym".to_owned(),
                egui::FontData::from_owned(bytes).into(),
            );
            if let Some(fam) = fonts.families.get_mut(&egui::FontFamily::Proportional) {
                let pos = fam.len().min(1);
                fam.insert(pos, "win_sym".to_owned());
            }
        }
    }

    ctx.set_fonts(fonts);

    let mut visuals = egui::Visuals::dark();
    visuals.window_fill = BG_DRAWER;
    visuals.panel_fill = BG_DRAWER;
    visuals.faint_bg_color = BG_SURFACE;
    visuals.extreme_bg_color = BG_VOID;
    visuals.selection.bg_fill = ACCENT_DIM;
    visuals.selection.stroke = Stroke::new(1.0_f32, ACCENT);
    visuals.widgets.noninteractive.bg_fill = BG_DRAWER;
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0_f32, TEXT_PRIMARY);
    visuals.widgets.inactive.bg_fill = BG_SURFACE;
    visuals.widgets.inactive.weak_bg_fill = BG_SURFACE;
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.0_f32, TEXT_PRIMARY);
    visuals.widgets.hovered.bg_fill = BG_SURFACE_HOVER;
    visuals.widgets.hovered.weak_bg_fill = BG_SURFACE_HOVER;
    visuals.widgets.hovered.fg_stroke = Stroke::new(1.0_f32, Color32::WHITE);
    visuals.widgets.active.bg_fill = ACCENT_INDIGO;
    visuals.widgets.active.fg_stroke = Stroke::new(1.0_f32, Color32::WHITE);
    visuals.window_corner_radius = CornerRadius::same(14);
    visuals.menu_corner_radius = CornerRadius::same(10);
    visuals.popup_shadow = egui::epaint::Shadow {
        offset: [0, 8],
        blur: 24,
        spread: 0,
        color: Color32::from_black_alpha(150),
    };
    ctx.set_visuals(visuals);
}
