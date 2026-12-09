use crate::m3u::Channel;
use egui::Context;
use libloading::Library;
use std::ffi::{CStr, CString};
use std::os::raw::{c_char, c_float, c_int, c_uint, c_void};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

// Opaque LibVLC C structs
#[repr(C)]
struct LibVlcInstance {
    _private: [u8; 0],
}

#[repr(C)]
struct LibVlcMedia {
    _private: [u8; 0],
}

#[repr(C)]
struct LibVlcMediaPlayer {
    _private: [u8; 0],
}

#[repr(C)]
struct LibVlcTrackDescription {
    i_id: c_int,
    psz_name: *mut c_char,
    p_next: *mut LibVlcTrackDescription,
}

type VideoLockCb = unsafe extern "C" fn(opaque: *mut c_void, planes: *mut *mut c_void) -> *mut c_void;
type VideoUnlockCb = unsafe extern "C" fn(opaque: *mut c_void, picture: *mut c_void, planes: *const *mut c_void);
type VideoDisplayCb = unsafe extern "C" fn(opaque: *mut c_void, picture: *mut c_void);
type VideoFormatCb = unsafe extern "C" fn(
    opaque: *mut *mut c_void,
    chroma: *mut c_char,
    width: *mut c_uint,
    height: *mut c_uint,
    pitches: *mut c_uint,
    lines: *mut c_uint,
) -> c_uint;
type VideoCleanupCb = unsafe extern "C" fn(opaque: *mut c_void);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PlaybackState {
    Idle,
    Opening,
    Buffering,
    Playing,
    Paused,
    Stopped,
    Ended,
    Error,
}

impl PlaybackState {
    fn from_vlc(code: c_int) -> Self {
        match code {
            0 => Self::Idle,
            1 => Self::Opening,
            2 => Self::Buffering,
            3 => Self::Playing,
            4 => Self::Paused,
            5 => Self::Stopped,
            6 => Self::Ended,
            7 => Self::Error,
            _ => Self::Idle,
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            Self::Idle => "Listo",
            Self::Opening => "Conectando...",
            Self::Buffering => "Cargando búfer...",
            Self::Playing => "Reproduciendo",
            Self::Paused => "En pausa",
            Self::Stopped => "Detenido",
            Self::Ended => "Finalizado",
            Self::Error => "Error de reproducción",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TrackInfo {
    pub id: i32,
    pub name: String,
}

#[derive(Debug, Clone)]
pub struct PlayerStatus {
    pub state: PlaybackState,
    pub time_ms: i64,
    pub length_ms: i64,
    pub position: f32,
    pub is_seekable: bool,
    pub video_width: u32,
    pub video_height: u32,
    pub audio_tracks: Vec<TrackInfo>,
    pub current_audio_track: i32,
    pub sub_tracks: Vec<TrackInfo>,
    pub current_sub_track: i32,
    pub error_message: Option<String>,
}

impl Default for PlayerStatus {
    fn default() -> Self {
        Self {
            state: PlaybackState::Idle,
            time_ms: 0,
            length_ms: 0,
            position: 0.0,
            is_seekable: false,
            video_width: 0,
            video_height: 0,
            audio_tracks: Vec::new(),
            current_audio_track: -1,
            sub_tracks: Vec::new(),
            current_sub_track: -1,
            error_message: None,
        }
    }
}

struct FrontFrame {
    pixels: Vec<u8>,
    width: u32,
    height: u32,
    seq: u64,
}

/// Lock-safe pooled RGBA video frame hub shared between LibVLC vout callbacks and the egui UI thread.
struct VideoFrameHub {
    width: AtomicU32,
    height: AtomicU32,
    pool: Mutex<Vec<Vec<u8>>>,
    front: Mutex<FrontFrame>,
    ctx: Mutex<Option<Context>>,
    has_frame: AtomicBool,
}

impl VideoFrameHub {
    fn new() -> Self {
        Self {
            width: AtomicU32::new(0),
            height: AtomicU32::new(0),
            pool: Mutex::new(Vec::with_capacity(4)),
            front: Mutex::new(FrontFrame {
                pixels: Vec::new(),
                width: 0,
                height: 0,
                seq: 0,
            }),
            ctx: Mutex::new(None),
            has_frame: AtomicBool::new(false),
        }
    }

    fn set_ctx(&self, ctx: Context) {
        if let Ok(mut guard) = self.ctx.lock() {
            *guard = Some(ctx);
        }
    }

    fn clear_frame(&self) {
        self.has_frame.store(false, Ordering::Relaxed);
        if let Ok(mut f) = self.front.lock() {
            f.width = 0;
            f.height = 0;
            f.seq = f.seq.wrapping_add(1);
        }
    }

    /// Swaps out the latest ready frame into `dest` if `seq != last_seq`.
    /// Returns `Some((width, height, new_seq))` when a new frame was taken.
    fn take_frame_if_newer(&self, last_seq: u64, dest: &mut Vec<u8>) -> Option<(u32, u32, u64)> {
        if !self.has_frame.load(Ordering::Relaxed) {
            return None;
        }
        let mut front = self.front.lock().ok()?;
        if front.seq == last_seq || front.width == 0 || front.height == 0 {
            return None;
        }
        let expected = (front.width as usize) * (front.height as usize) * 4;
        if front.pixels.len() < expected {
            return None;
        }
        std::mem::swap(&mut front.pixels, dest);
        Some((front.width, front.height, front.seq))
    }
}

unsafe extern "C" fn vlc_video_format_cb(
    opaque: *mut *mut c_void,
    chroma: *mut c_char,
    width: *mut c_uint,
    height: *mut c_uint,
    pitches: *mut c_uint,
    lines: *mut c_uint,
) -> c_uint {
    if opaque.is_null() || (*opaque).is_null() {
        return 0;
    }
    let hub = &*((*opaque) as *const VideoFrameHub);

    let mut w = *width;
    let mut h = *height;
    if w == 0 || h == 0 {
        w = 1280;
        h = 720;
    }
    w = w.clamp(16, 3840);
    h = h.clamp(16, 2160);

    // Request packed RGBA (4 bytes/pixel), which matches egui::ColorImage directly.
    let rgba = b"RGBA";
    for (i, &byte) in rgba.iter().enumerate() {
        *chroma.add(i) = byte as c_char;
    }

    *width = w;
    *height = h;
    *pitches = w * 4;
    *lines = h;

    hub.width.store(w, Ordering::Relaxed);
    hub.height.store(h, Ordering::Relaxed);

    let buf_len = (w as usize) * (h as usize) * 4;
    if let Ok(mut pool) = hub.pool.lock() {
        pool.clear();
        pool.push(vec![0u8; buf_len]);
        pool.push(vec![0u8; buf_len]);
    }
    if let Ok(mut front) = hub.front.lock() {
        front.pixels.resize(buf_len, 0);
    }

    1
}

unsafe extern "C" fn vlc_video_cleanup_cb(_opaque: *mut c_void) {}

unsafe extern "C" fn vlc_video_lock_cb(
    opaque: *mut c_void,
    planes: *mut *mut c_void,
) -> *mut c_void {
    let hub = &*(opaque as *const VideoFrameHub);
    let w = hub.width.load(Ordering::Relaxed) as usize;
    let h = hub.height.load(Ordering::Relaxed) as usize;
    let needed = (w * h * 4).max(16);

    let mut buf = hub
        .pool
        .lock()
        .ok()
        .and_then(|mut pool| pool.pop())
        .unwrap_or_default();
    if buf.len() != needed {
        buf.resize(needed, 0);
    }

    *planes = buf.as_mut_ptr() as *mut c_void;
    Box::into_raw(Box::new(buf)) as *mut c_void
}

unsafe extern "C" fn vlc_video_unlock_cb(
    opaque: *mut c_void,
    picture: *mut c_void,
    _planes: *const *mut c_void,
) {
    if picture.is_null() {
        return;
    }
    let hub = &*(opaque as *const VideoFrameHub);
    let mut decoded = *Box::from_raw(picture as *mut Vec<u8>);
    let w = hub.width.load(Ordering::Relaxed);
    let h = hub.height.load(Ordering::Relaxed);

    if w > 0 && h > 0 {
        if let Ok(mut front) = hub.front.lock() {
            std::mem::swap(&mut decoded, &mut front.pixels);
            front.width = w;
            front.height = h;
            front.seq = front.seq.wrapping_add(1);
            hub.has_frame.store(true, Ordering::Relaxed);
        }
    }

    if let Ok(mut pool) = hub.pool.lock() {
        if pool.len() < 4 {
            pool.push(decoded);
        }
    }
}

unsafe extern "C" fn vlc_video_display_cb(opaque: *mut c_void, _picture: *mut c_void) {
    let hub = &*(opaque as *const VideoFrameHub);
    if let Ok(guard) = hub.ctx.lock() {
        if let Some(ctx) = guard.as_ref() {
            ctx.request_repaint();
        }
    }
}

struct LibVlcApi {
    _core_lib: Option<Library>,
    lib: Library,
    vlc_dir: Option<PathBuf>,
}

impl LibVlcApi {
    fn load() -> Result<Self, String> {
        let mut candidate_dirs: Vec<PathBuf> = Vec::new();

        if let Ok(env_path) = std::env::var("VLC_PATH") {
            let p = PathBuf::from(env_path);
            if p.exists() {
                candidate_dirs.push(p);
            }
        }

        if let Ok(exe) = std::env::current_exe() {
            if let Some(dir) = exe.parent() {
                let portable = dir.join("vlc");
                if portable.exists() {
                    candidate_dirs.push(portable);
                }
                candidate_dirs.push(dir.to_path_buf());
            }
        }

        #[cfg(target_os = "windows")]
        {
            candidate_dirs.push(PathBuf::from(r"C:\Program Files\VideoLAN\VLC"));
            candidate_dirs.push(PathBuf::from(r"C:\Program Files (x86)\VideoLAN\VLC"));
        }

        for dir in &candidate_dirs {
            let dll = dir.join("libvlc.dll");
            if dll.exists() {
                let plugins = dir.join("plugins");
                if plugins.exists() {
                    std::env::set_var("VLC_PLUGIN_PATH", &plugins);
                }

                // Prepend VLC dir to PATH so transitive plugin DLLs resolve cleanly.
                if let Ok(old_path) = std::env::var("PATH") {
                    let dir_str = dir.to_string_lossy();
                    if !old_path.contains(dir_str.as_ref()) {
                        std::env::set_var("PATH", format!("{dir_str};{old_path}"));
                    }
                }

                let core_dll = dir.join("libvlccore.dll");
                let core_lib = if core_dll.exists() {
                    unsafe { Library::new(&core_dll).ok() }
                } else {
                    None
                };

                match unsafe { Library::new(&dll) } {
                    Ok(lib) => {
                        return Ok(Self {
                            _core_lib: core_lib,
                            lib,
                            vlc_dir: Some(dir.clone()),
                        });
                    }
                    Err(e) => {
                        return Err(format!(
                            "Se encontró libvlc.dll en '{}' pero falló al cargar (asegúrate de tener VLC de 64 bits): {e}",
                            dir.display()
                        ));
                    }
                }
            }
        }

        // Last resort: try loading from system PATH
        #[cfg(target_os = "windows")]
        let default_name = "libvlc.dll";
        #[cfg(not(target_os = "windows"))]
        let default_name = "libvlc.so.5";

        unsafe { Library::new(default_name) }
            .map(|lib| Self {
                _core_lib: None,
                lib,
                vlc_dir: None,
            })
            .map_err(|_| {
                "No se encontró VLC (64 bits). Instala VLC Media Player (64-bit) en C:\\Program Files\\VideoLAN\\VLC o define la variable VLC_PATH.".to_string()
            })
    }

    unsafe fn sym<T>(&self, name: &[u8]) -> Result<libloading::Symbol<'_, T>, String> {
        self.lib
            .get(name)
            .map_err(|e| format!("Símbolo LibVLC ausente {:?}: {e}", String::from_utf8_lossy(name)))
    }

    unsafe fn new_instance(&self, args: &[&str]) -> Result<*mut LibVlcInstance, String> {
        let f: libloading::Symbol<unsafe extern "C" fn(c_int, *const *const c_char) -> *mut LibVlcInstance> =
            self.sym(b"libvlc_new\0")?;
        let c_args: Vec<CString> = args
            .iter()
            .filter_map(|s| CString::new(*s).ok())
            .collect();
        let ptrs: Vec<*const c_char> = c_args.iter().map(|s| s.as_ptr()).collect();
        let inst = f(ptrs.len() as c_int, ptrs.as_ptr());
        if inst.is_null() {
            return Err("libvlc_new devolvió null (comprueba la carpeta plugins de VLC).".to_string());
        }
        Ok(inst)
    }

    unsafe fn release_instance(&self, inst: *mut LibVlcInstance) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcInstance)>(b"libvlc_release\0") {
            f(inst);
        }
    }

    unsafe fn media_new_location(&self, inst: *mut LibVlcInstance, mrl: &str) -> Option<*mut LibVlcMedia> {
        let f: libloading::Symbol<unsafe extern "C" fn(*mut LibVlcInstance, *const c_char) -> *mut LibVlcMedia> =
            self.sym(b"libvlc_media_new_location\0").ok()?;
        let c = CString::new(mrl).ok()?;
        let ptr = f(inst, c.as_ptr());
        if ptr.is_null() { None } else { Some(ptr) }
    }

    unsafe fn media_new_path(&self, inst: *mut LibVlcInstance, path: &str) -> Option<*mut LibVlcMedia> {
        let f: libloading::Symbol<unsafe extern "C" fn(*mut LibVlcInstance, *const c_char) -> *mut LibVlcMedia> =
            self.sym(b"libvlc_media_new_path\0").ok()?;
        let c = CString::new(path).ok()?;
        let ptr = f(inst, c.as_ptr());
        if ptr.is_null() { None } else { Some(ptr) }
    }

    unsafe fn media_add_option(&self, media: *mut LibVlcMedia, opt: &str) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMedia, *const c_char)>(b"libvlc_media_add_option\0") {
            if let Ok(c) = CString::new(opt) {
                f(media, c.as_ptr());
            }
        }
    }

    unsafe fn media_release(&self, media: *mut LibVlcMedia) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMedia)>(b"libvlc_media_release\0") {
            f(media);
        }
    }

    unsafe fn player_new(&self, inst: *mut LibVlcInstance) -> Result<*mut LibVlcMediaPlayer, String> {
        let f: libloading::Symbol<unsafe extern "C" fn(*mut LibVlcInstance) -> *mut LibVlcMediaPlayer> =
            self.sym(b"libvlc_media_player_new\0")?;
        let mp = f(inst);
        if mp.is_null() {
            return Err("No se pudo crear libvlc_media_player.".to_string());
        }
        Ok(mp)
    }

    unsafe fn player_release(&self, mp: *mut LibVlcMediaPlayer) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer)>(b"libvlc_media_player_release\0") {
            f(mp);
        }
    }

    unsafe fn player_set_media(&self, mp: *mut LibVlcMediaPlayer, media: *mut LibVlcMedia) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer, *mut LibVlcMedia)>(b"libvlc_media_player_set_media\0") {
            f(mp, media);
        }
    }

    unsafe fn player_play(&self, mp: *mut LibVlcMediaPlayer) -> i32 {
        self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> c_int>(b"libvlc_media_player_play\0")
            .map(|f| f(mp))
            .unwrap_or(-1)
    }

    unsafe fn player_pause(&self, mp: *mut LibVlcMediaPlayer) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer)>(b"libvlc_media_player_pause\0") {
            f(mp);
        }
    }

    unsafe fn player_stop(&self, mp: *mut LibVlcMediaPlayer) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer)>(b"libvlc_media_player_stop\0") {
            f(mp);
        }
    }

    unsafe fn player_get_state(&self, mp: *mut LibVlcMediaPlayer) -> PlaybackState {
        self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> c_int>(b"libvlc_media_player_get_state\0")
            .map(|f| PlaybackState::from_vlc(f(mp)))
            .unwrap_or(PlaybackState::Idle)
    }

    unsafe fn player_get_time(&self, mp: *mut LibVlcMediaPlayer) -> i64 {
        self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> i64>(b"libvlc_media_player_get_time\0")
            .map(|f| f(mp).max(0))
            .unwrap_or(0)
    }

    unsafe fn player_get_length(&self, mp: *mut LibVlcMediaPlayer) -> i64 {
        self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> i64>(b"libvlc_media_player_get_length\0")
            .map(|f| f(mp).max(0))
            .unwrap_or(0)
    }

    unsafe fn player_get_position(&self, mp: *mut LibVlcMediaPlayer) -> f32 {
        self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> c_float>(b"libvlc_media_player_get_position\0")
            .map(|f| f(mp).clamp(0.0, 1.0))
            .unwrap_or(0.0)
    }

    unsafe fn player_set_position(&self, mp: *mut LibVlcMediaPlayer, pos: f32) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer, c_float)>(b"libvlc_media_player_set_position\0") {
            f(mp, pos.clamp(0.0, 1.0));
        }
    }

    unsafe fn player_is_seekable(&self, mp: *mut LibVlcMediaPlayer) -> bool {
        self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> c_int>(b"libvlc_media_player_is_seekable\0")
            .map(|f| f(mp) != 0)
            .unwrap_or(false)
    }

    unsafe fn audio_set_volume(&self, mp: *mut LibVlcMediaPlayer, vol: i32) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer, c_int) -> c_int>(b"libvlc_audio_set_volume\0") {
            f(mp, vol.clamp(0, 150));
        }
    }

    unsafe fn audio_set_mute(&self, mp: *mut LibVlcMediaPlayer, muted: bool) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer, c_int)>(b"libvlc_audio_set_mute\0") {
            f(mp, if muted { 1 } else { 0 });
        }
    }

    unsafe fn audio_get_tracks(&self, mp: *mut LibVlcMediaPlayer) -> Vec<TrackInfo> {
        let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> *mut LibVlcTrackDescription>(b"libvlc_audio_get_track_description\0") else {
            return Vec::new();
        };
        let list = f(mp);
        let tracks = collect_track_list(list);
        self.release_track_list(list);
        tracks
    }

    unsafe fn audio_get_track(&self, mp: *mut LibVlcMediaPlayer) -> i32 {
        self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> c_int>(b"libvlc_audio_get_track\0")
            .map(|f| f(mp))
            .unwrap_or(-1)
    }

    unsafe fn audio_set_track(&self, mp: *mut LibVlcMediaPlayer, id: i32) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer, c_int) -> c_int>(b"libvlc_audio_set_track\0") {
            f(mp, id);
        }
    }

    unsafe fn video_get_spu_tracks(&self, mp: *mut LibVlcMediaPlayer) -> Vec<TrackInfo> {
        let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> *mut LibVlcTrackDescription>(b"libvlc_video_get_spu_description\0") else {
            return Vec::new();
        };
        let list = f(mp);
        let tracks = collect_track_list(list);
        self.release_track_list(list);
        tracks
    }

    unsafe fn video_get_spu(&self, mp: *mut LibVlcMediaPlayer) -> i32 {
        self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer) -> c_int>(b"libvlc_video_get_spu\0")
            .map(|f| f(mp))
            .unwrap_or(-1)
    }

    unsafe fn video_set_spu(&self, mp: *mut LibVlcMediaPlayer, id: i32) {
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer, c_int) -> c_int>(b"libvlc_video_set_spu\0") {
            f(mp, id);
        }
    }

    unsafe fn player_add_subtitle_slave(&self, mp: *mut LibVlcMediaPlayer, path: &Path) -> bool {
        let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcMediaPlayer, c_uint, *const c_char, bool) -> c_int>(
            b"libvlc_media_player_add_slave\0",
        ) else {
            return false;
        };
        let Ok(uri) = url::Url::from_file_path(path) else {
            return false;
        };
        let Ok(c_uri) = CString::new(uri.as_str()) else {
            return false;
        };
        // libvlc_media_slave_type_subtitle = 0
        f(mp, 0, c_uri.as_ptr(), true) == 0
    }

    unsafe fn release_track_list(&self, list: *mut LibVlcTrackDescription) {
        if list.is_null() {
            return;
        }
        if let Ok(f) = self.sym::<unsafe extern "C" fn(*mut LibVlcTrackDescription)>(
            b"libvlc_track_description_list_release\0",
        ) {
            f(list);
        }
    }

    unsafe fn video_set_callbacks(&self, mp: *mut LibVlcMediaPlayer, opaque: *mut c_void) -> Result<(), String> {
        let f: libloading::Symbol<
            unsafe extern "C" fn(*mut LibVlcMediaPlayer, VideoLockCb, VideoUnlockCb, VideoDisplayCb, *mut c_void),
        > = self.sym(b"libvlc_video_set_callbacks\0")?;
        f(
            mp,
            vlc_video_lock_cb,
            vlc_video_unlock_cb,
            vlc_video_display_cb,
            opaque,
        );
        Ok(())
    }

    unsafe fn video_set_format_callbacks(&self, mp: *mut LibVlcMediaPlayer) -> Result<(), String> {
        let f: libloading::Symbol<
            unsafe extern "C" fn(*mut LibVlcMediaPlayer, VideoFormatCb, VideoCleanupCb),
        > = self.sym(b"libvlc_video_set_format_callbacks\0")?;
        f(mp, vlc_video_format_cb, vlc_video_cleanup_cb);
        Ok(())
    }

    unsafe fn last_errmsg(&self) -> Option<String> {
        let f = self.sym::<unsafe extern "C" fn() -> *const c_char>(b"libvlc_errmsg\0").ok()?;
        let ptr = f();
        if ptr.is_null() {
            return None;
        }
        Some(CStr::from_ptr(ptr).to_string_lossy().into_owned())
    }
}

unsafe fn collect_track_list(mut cur: *mut LibVlcTrackDescription) -> Vec<TrackInfo> {
    let mut out = Vec::new();
    while !cur.is_null() {
        let id = (*cur).i_id;
        let name = if (*cur).psz_name.is_null() {
            format!("Pista {id}")
        } else {
            CStr::from_ptr((*cur).psz_name)
                .to_string_lossy()
                .into_owned()
        };
        out.push(TrackInfo { id, name });
        cur = (*cur).p_next;
    }
    out
}

enum VlcCmd {
    Play {
        channel: Box<Channel>,
        caching_ms: u32,
        volume: i32,
        muted: bool,
    },
    TogglePause,
    Stop,
    SetVolume(i32),
    SetMute(bool),
    Seek(f32),
    SetAudioTrack(i32),
    SetSubTrack(i32),
    AddSubtitleFile(PathBuf),
    Shutdown,
}

/// Thread-safe native LibVLC media player handle.
/// All LibVLC calls execute on a dedicated worker thread so network hiccups never stall the UI.
pub struct VlcPlayer {
    cmd_tx: Sender<VlcCmd>,
    hub: Arc<VideoFrameHub>,
    status: Arc<Mutex<PlayerStatus>>,
    worker: Option<std::thread::JoinHandle<()>>,
    pub vlc_path_info: String,
}

impl VlcPlayer {
    pub fn new() -> Result<Self, String> {
        let (cmd_tx, cmd_rx) = mpsc::channel::<VlcCmd>();
        let (init_tx, init_rx) = mpsc::channel::<Result<String, String>>();
        let hub = Arc::new(VideoFrameHub::new());
        let status = Arc::new(Mutex::new(PlayerStatus::default()));

        let hub_worker = Arc::clone(&hub);
        let status_worker = Arc::clone(&status);

        let worker = std::thread::Builder::new()
            .name("lumen-vlc-worker".to_string())
            .spawn(move || {
                vlc_worker_loop(cmd_rx, init_tx, hub_worker, status_worker);
            })
            .map_err(|e| format!("No se pudo iniciar el hilo de reproducción VLC: {e}"))?;

        let vlc_path_info = init_rx
            .recv()
            .map_err(|_| "El hilo de inicialización de VLC terminó inesperadamente.".to_string())??;

        Ok(Self {
            cmd_tx,
            hub,
            status,
            worker: Some(worker),
            vlc_path_info,
        })
    }

    pub fn attach_egui_ctx(&self, ctx: Context) {
        self.hub.set_ctx(ctx);
    }

    pub fn play(&self, channel: Channel, caching_ms: u32, volume: i32, muted: bool) {
        let _ = self.cmd_tx.send(VlcCmd::Play {
            channel: Box::new(channel),
            caching_ms,
            volume,
            muted,
        });
    }

    pub fn toggle_pause(&self) {
        let _ = self.cmd_tx.send(VlcCmd::TogglePause);
    }

    pub fn stop(&self) {
        let _ = self.cmd_tx.send(VlcCmd::Stop);
    }

    pub fn set_volume(&self, vol: i32) {
        let _ = self.cmd_tx.send(VlcCmd::SetVolume(vol));
    }

    pub fn set_mute(&self, muted: bool) {
        let _ = self.cmd_tx.send(VlcCmd::SetMute(muted));
    }

    pub fn seek(&self, pos: f32) {
        let _ = self.cmd_tx.send(VlcCmd::Seek(pos));
    }

    pub fn set_audio_track(&self, id: i32) {
        let _ = self.cmd_tx.send(VlcCmd::SetAudioTrack(id));
    }

    pub fn set_sub_track(&self, id: i32) {
        let _ = self.cmd_tx.send(VlcCmd::SetSubTrack(id));
    }

    pub fn add_subtitle_file(&self, path: PathBuf) {
        let _ = self.cmd_tx.send(VlcCmd::AddSubtitleFile(path));
    }

    pub fn status(&self) -> PlayerStatus {
        self.status
            .lock()
            .map(|s| s.clone())
            .unwrap_or_default()
    }

    pub fn take_frame_if_newer(&self, last_seq: u64, dest: &mut Vec<u8>) -> Option<(u32, u32, u64)> {
        self.hub.take_frame_if_newer(last_seq, dest)
    }
}

impl Drop for VlcPlayer {
    fn drop(&mut self) {
        let _ = self.cmd_tx.send(VlcCmd::Shutdown);
        if let Some(handle) = self.worker.take() {
            let _ = handle.join();
        }
    }
}

fn vlc_worker_loop(
    cmd_rx: Receiver<VlcCmd>,
    init_tx: Sender<Result<String, String>>,
    hub: Arc<VideoFrameHub>,
    status: Arc<Mutex<PlayerStatus>>,
) {
    let api = match LibVlcApi::load() {
        Ok(a) => a,
        Err(e) => {
            let _ = init_tx.send(Err(e));
            return;
        }
    };

    let args = [
        "--no-video-title-show",
        "--no-stats",
        "--quiet",
        "--intf=dummy",
        "--no-osd",
        "--avcodec-hw=none",
        "--drop-late-frames",
        "--skip-frames",
    ];

    let inst = match unsafe { api.new_instance(&args) } {
        Ok(i) => i,
        Err(e) => {
            let _ = init_tx.send(Err(e));
            return;
        }
    };

    let mp = match unsafe { api.player_new(inst) } {
        Ok(p) => p,
        Err(e) => {
            unsafe { api.release_instance(inst) };
            let _ = init_tx.send(Err(e));
            return;
        }
    };

    // Pass a stable raw pointer to the Arc<VideoFrameHub>; we keep `hub` alive until after release.
    let opaque_ptr = Arc::as_ptr(&hub) as *mut c_void;
    if let Err(e) = unsafe {
        api.video_set_callbacks(mp, opaque_ptr)
            .and_then(|_| api.video_set_format_callbacks(mp))
    } {
        unsafe {
            api.player_release(mp);
            api.release_instance(inst);
        }
        let _ = init_tx.send(Err(e));
        return;
    }

    let info = api
        .vlc_dir
        .as_ref()
        .map(|p| p.display().to_string())
        .unwrap_or_else(|| "Sistema (PATH)".to_string());
    let _ = init_tx.send(Ok(info));

    let mut desired_volume: i32 = 85;
    let mut desired_mute: bool = false;
    let mut last_poll = Instant::now();
    let mut running = true;

    while running {
        match cmd_rx.recv_timeout(Duration::from_millis(120)) {
            Ok(cmd) => match cmd {
                VlcCmd::Play {
                    channel,
                    caching_ms,
                    volume,
                    muted,
                } => {
                    desired_volume = volume;
                    desired_mute = muted;
                    hub.clear_frame();
                    if let Ok(mut st) = status.lock() {
                        *st = PlayerStatus {
                            state: PlaybackState::Opening,
                            ..Default::default()
                        };
                    }

                    unsafe {
                        api.player_stop(mp);
                        let is_url = channel.url.contains("://");
                        let media = if is_url {
                            api.media_new_location(inst, &channel.url)
                        } else {
                            api.media_new_path(inst, &channel.url)
                        };

                        if let Some(m) = media {
                            api.media_add_option(m, &format!(":network-caching={caching_ms}"));
                            api.media_add_option(m, ":http-reconnect=true");
                            if let Some(ref ua) = channel.user_agent {
                                api.media_add_option(m, &format!(":http-user-agent={ua}"));
                            }
                            if let Some(ref rf) = channel.referrer {
                                api.media_add_option(m, &format!(":http-referrer={rf}"));
                            }
                            for opt in &channel.vlc_options {
                                api.media_add_option(m, opt);
                            }

                            api.player_set_media(mp, m);
                            api.media_release(m);

                            let rc = api.player_play(mp);
                            api.audio_set_volume(mp, desired_volume);
                            api.audio_set_mute(mp, desired_mute);

                            if rc != 0 {
                                let msg = api
                                    .last_errmsg()
                                    .unwrap_or_else(|| "No se pudo iniciar la reproducción.".to_string());
                                if let Ok(mut st) = status.lock() {
                                    st.state = PlaybackState::Error;
                                    st.error_message = Some(msg);
                                }
                            }
                        } else if let Ok(mut st) = status.lock() {
                            st.state = PlaybackState::Error;
                            st.error_message = Some(format!(
                                "No se pudo abrir la dirección del stream: {}",
                                channel.url
                            ));
                        }
                    }
                }
                VlcCmd::TogglePause => unsafe {
                    api.player_pause(mp);
                },
                VlcCmd::Stop => {
                    unsafe { api.player_stop(mp) };
                    hub.clear_frame();
                    if let Ok(mut st) = status.lock() {
                        *st = PlayerStatus {
                            state: PlaybackState::Stopped,
                            ..Default::default()
                        };
                    }
                }
                VlcCmd::SetVolume(v) => {
                    desired_volume = v.clamp(0, 150);
                    unsafe { api.audio_set_volume(mp, desired_volume) };
                }
                VlcCmd::SetMute(m) => {
                    desired_mute = m;
                    unsafe { api.audio_set_mute(mp, desired_mute) };
                }
                VlcCmd::Seek(pos) => unsafe {
                    api.player_set_position(mp, pos);
                },
                VlcCmd::SetAudioTrack(id) => unsafe {
                    api.audio_set_track(mp, id);
                },
                VlcCmd::SetSubTrack(id) => unsafe {
                    api.video_set_spu(mp, id);
                },
                VlcCmd::AddSubtitleFile(path) => unsafe {
                    let ok = api.player_add_subtitle_slave(mp, &path);
                    if !ok {
                        if let Ok(mut st) = status.lock() {
                            st.error_message = Some(format!(
                                "No se pudo cargar el archivo de subtítulos: {}",
                                path.display()
                            ));
                        }
                    }
                },
                VlcCmd::Shutdown => {
                    running = false;
                }
            },
            Err(mpsc::RecvTimeoutError::Timeout) => {}
            Err(mpsc::RecvTimeoutError::Disconnected) => {
                running = false;
            }
        }

        if running && last_poll.elapsed() >= Duration::from_millis(200) {
            last_poll = Instant::now();
            unsafe {
                let state = api.player_get_state(mp);
                let time_ms = api.player_get_time(mp);
                let length_ms = api.player_get_length(mp);
                let position = api.player_get_position(mp);
                let is_seekable = api.player_is_seekable(mp);
                let audio_tracks = api.audio_get_tracks(mp);
                let current_audio_track = api.audio_get_track(mp);
                let sub_tracks = api.video_get_spu_tracks(mp);
                let current_sub_track = api.video_get_spu(mp);
                let video_width = hub.width.load(Ordering::Relaxed);
                let video_height = hub.height.load(Ordering::Relaxed);

                // Re-apply volume once playback actually starts (VLC sometimes resets on new stream)
                if state == PlaybackState::Playing {
                    api.audio_set_volume(mp, desired_volume);
                    api.audio_set_mute(mp, desired_mute);
                }

                let error_message = if state == PlaybackState::Error {
                    Some(
                        api.last_errmsg()
                            .unwrap_or_else(|| "Error al conectar o decodificar el stream IPTV.".to_string()),
                    )
                } else {
                    None
                };

                if let Ok(mut st) = status.lock() {
                    st.state = state;
                    st.time_ms = time_ms;
                    st.length_ms = length_ms;
                    st.position = position;
                    st.is_seekable = is_seekable;
                    st.video_width = video_width;
                    st.video_height = video_height;
                    st.audio_tracks = audio_tracks;
                    st.current_audio_track = current_audio_track;
                    st.sub_tracks = sub_tracks;
                    st.current_sub_track = current_sub_track;
                    if error_message.is_some() {
                        st.error_message = error_message;
                    } else if state == PlaybackState::Playing {
                        st.error_message = None;
                    }
                }
            }
        }
    }

    // Clean teardown BEFORE `hub` drops so callbacks never see dangling pointers.
    unsafe {
        api.player_stop(mp);
        api.player_release(mp);
        api.release_instance(inst);
    }
    drop(hub);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn libvlc_initializes_and_shuts_down_cleanly() {
        let player = VlcPlayer::new().expect("LibVLC debe inicializarse en esta máquina");
        assert!(!player.vlc_path_info.is_empty());
        let st = player.status();
        assert_eq!(st.state, PlaybackState::Idle);
        drop(player);
    }

    #[test]
    fn libvlc_decodes_real_hls_stream_frame() {
        let player = VlcPlayer::new().expect("LibVLC debe inicializarse");
        let ch = Channel {
            id: "test-bbb".into(),
            name: "Big Buck Bunny Test".into(),
            url: "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8".into(),
            group: "Test".into(),
            logo: None,
            tvg_id: None,
            tvg_name: None,
            user_agent: None,
            referrer: None,
            vlc_options: Vec::new(),
        };
        player.play(ch, 1000, 0, true);

        let mut buf = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(12);
        let mut got_frame = None;
        while Instant::now() < deadline {
            if let Some(frame_info) = player.take_frame_if_newer(0, &mut buf) {
                got_frame = Some(frame_info);
                break;
            }
            std::thread::sleep(Duration::from_millis(100));
        }

        let (w, h, seq) = got_frame.expect("Debería decodificar al menos un fotograma RGBA del stream HLS");
        assert!(w >= 320 && h >= 180, "Resolución inesperada: {w}x{h}");
        assert!(seq >= 1);
        assert!(buf.len() >= (w as usize) * (h as usize) * 4);

        player.stop();
        drop(player);
    }

    #[test]
    fn libvlc_decodes_la1_rtve_non_black_frame() {
        let player = VlcPlayer::new().expect("LibVLC debe inicializarse");
        let ch = Channel {
            id: "test-la1".into(),
            name: "La 1".into(),
            url: "https://rtvelivestream.rtve.es/rtvesec/la1/la1_main_dvr.m3u8".into(),
            group: "Generalistas".into(),
            logo: None,
            tvg_id: None,
            tvg_name: None,
            user_agent: None,
            referrer: None,
            vlc_options: Vec::new(),
        };
        player.play(ch, 1500, 0, true);

        let mut buf = Vec::new();
        let mut last_seq = 0;
        let mut got_non_black = false;
        let mut sample_rgba = [0u8; 4];
        let mut dims = (0u32, 0u32);
        let deadline = Instant::now() + Duration::from_secs(15);

        while Instant::now() < deadline {
            if let Some((w, h, seq)) = player.take_frame_if_newer(last_seq, &mut buf) {
                last_seq = seq;
                dims = (w, h);
                let px_count = (w as usize) * (h as usize);
                let center_idx = (px_count / 2) * 4;
                if center_idx + 4 <= buf.len() {
                    sample_rgba.copy_from_slice(&buf[center_idx..center_idx + 4]);
                }
                let sum_rgb: u64 = buf[..px_count * 4]
                    .as_chunks::<4>()
                    .0
                    .iter()
                    .step_by(64)
                    .map(|p| p[0] as u64 + p[1] as u64 + p[2] as u64)
                    .sum();
                if sum_rgb > 1000 {
                    got_non_black = true;
                    break;
                }
            }
            std::thread::sleep(Duration::from_millis(120));
        }

        println!(
            "La 1 decoded dims={:?}, seq={}, center RGBA={:?}, non_black={}",
            dims, last_seq, sample_rgba, got_non_black
        );
        assert!(last_seq >= 1, "No se recibió ningún fotograma de La 1");
        assert!(got_non_black, "Los fotogramas recibidos fueron totalmente negros");

        player.stop();
        drop(player);
    }
}

