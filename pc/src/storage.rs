use directories::ProjectDirs;
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::path::PathBuf;

#[derive(Debug, Clone, Copy, Default, Serialize, Deserialize, PartialEq, Eq)]
pub enum AspectRatioMode {
    #[default]
    Auto,
    Ratio16x9,
    Ratio4x3,
    Ratio21x9,
    Ratio16x10,
    Stretch,
    Zoom,
}

impl AspectRatioMode {
    pub const ALL: [AspectRatioMode; 7] = [
        Self::Auto,
        Self::Ratio16x9,
        Self::Ratio4x3,
        Self::Ratio21x9,
        Self::Ratio16x10,
        Self::Stretch,
        Self::Zoom,
    ];

    pub fn label(self) -> &'static str {
        match self {
            Self::Auto => "Automático",
            Self::Ratio16x9 => "16:9",
            Self::Ratio4x3 => "4:3",
            Self::Ratio21x9 => "21:9 (Cine)",
            Self::Ratio16x10 => "16:10",
            Self::Stretch => "Rellenar (Estirar)",
            Self::Zoom => "Zoom (Recortar)",
        }
    }

    pub fn short_label(self) -> &'static str {
        match self {
            Self::Auto => "Auto",
            Self::Ratio16x9 => "16:9",
            Self::Ratio4x3 => "4:3",
            Self::Ratio21x9 => "21:9",
            Self::Ratio16x10 => "16:10",
            Self::Stretch => "Estirar",
            Self::Zoom => "Zoom",
        }
    }

    pub fn next(self) -> Self {
        let idx = Self::ALL.iter().position(|&m| m == self).unwrap_or(0);
        Self::ALL[(idx + 1) % Self::ALL.len()]
    }

    pub fn fixed_ratio(self) -> Option<f32> {
        match self {
            Self::Ratio16x9 => Some(16.0 / 9.0),
            Self::Ratio4x3 => Some(4.0 / 3.0),
            Self::Ratio21x9 => Some(21.0 / 9.0),
            Self::Ratio16x10 => Some(16.0 / 10.0),
            Self::Auto | Self::Stretch | Self::Zoom => None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub enum PlaylistOrigin {
    Demo,
    Url(String),
    File(PathBuf),
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SavedPlaylist {
    pub id: String,
    pub name: String,
    pub origin: PlaylistOrigin,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct AppState {
    pub playlists: Vec<SavedPlaylist>,
    pub active_playlist_id: Option<String>,
    pub favorites: HashSet<String>,
    pub recents: Vec<String>,
    pub volume: i32,
    pub muted: bool,
    pub aspect_ratio: AspectRatioMode,
    pub network_caching_ms: u32,
    pub sidebar_visible: bool,
}

impl Default for AppState {
    fn default() -> Self {
        let demo = SavedPlaylist {
            id: "builtin-demo".to_string(),
            name: "Canales de Prueba (Demo)".to_string(),
            origin: PlaylistOrigin::Demo,
        };
        Self {
            active_playlist_id: Some(demo.id.clone()),
            playlists: vec![demo],
            favorites: HashSet::new(),
            recents: Vec::new(),
            volume: 85,
            muted: false,
            aspect_ratio: AspectRatioMode::Auto,
            network_caching_ms: 1500,
            sidebar_visible: true,
        }
    }
}

impl AppState {
    pub fn config_path() -> PathBuf {
        if let Some(dirs) = ProjectDirs::from("com", "LumenIPTV", "LumenIPTV") {
            let dir = dirs.config_dir();
            let _ = std::fs::create_dir_all(dir);
            return dir.join("state.json");
        }
        PathBuf::from("lumen_iptv_state.json")
    }

    pub fn load() -> Self {
        let path = Self::config_path();
        if let Ok(raw) = std::fs::read_to_string(&path) {
            if let Ok(mut state) = serde_json::from_str::<AppState>(&raw) {
                state.volume = state.volume.clamp(0, 150);
                if state.playlists.is_empty() {
                    let def = Self::default();
                    state.playlists = def.playlists;
                    state.active_playlist_id = def.active_playlist_id;
                }
                return state;
            }
        }
        Self::default()
    }

    pub fn save(&self) {
        let path = Self::config_path();
        if let Some(parent) = path.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        if let Ok(json) = serde_json::to_string_pretty(self) {
            let tmp = path.with_extension("json.tmp");
            if std::fs::write(&tmp, &json).is_ok() {
                if std::fs::rename(&tmp, &path).is_err() {
                    let _ = std::fs::write(&path, &json);
                    let _ = std::fs::remove_file(&tmp);
                }
            } else {
                let _ = std::fs::write(&path, &json);
            }
        }
    }

    pub fn push_recent(&mut self, channel_url: &str) {
        self.recents.retain(|u| u != channel_url);
        self.recents.insert(0, channel_url.to_string());
        self.recents.truncate(30);
    }

    pub fn toggle_favorite(&mut self, channel_url: &str) -> bool {
        if self.favorites.contains(channel_url) {
            self.favorites.remove(channel_url);
            false
        } else {
            self.favorites.insert(channel_url.to_string());
            true
        }
    }

    pub fn is_favorite(&self, channel_url: &str) -> bool {
        self.favorites.contains(channel_url)
    }
}
