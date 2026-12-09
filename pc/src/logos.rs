use egui::{ColorImage, Context, TextureHandle, TextureId, TextureOptions};
use image::imageops::FilterType;
use std::collections::{HashMap, VecDeque};
use std::io::Read;
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex};
use std::time::Duration;

enum LogoEntry {
    Loading,
    Loaded(TextureHandle),
    Failed,
}

struct LoadedLogo {
    url: String,
    image: Option<ColorImage>,
}

/// Asynchronous, bounded-memory channel logo loader and GPU texture cache.
pub struct LogoCache {
    entries: HashMap<String, LogoEntry>,
    loaded_order: VecDeque<String>,
    req_tx: Sender<String>,
    res_rx: Receiver<LoadedLogo>,
    in_flight: usize,
    ctx_holder: Arc<Mutex<Option<Context>>>,
}

impl LogoCache {
    pub fn new() -> Self {
        let (req_tx, req_rx) = mpsc::channel::<String>();
        let (res_tx, res_rx) = mpsc::channel::<LoadedLogo>();
        let req_rx = Arc::new(Mutex::new(req_rx));
        let ctx_holder: Arc<Mutex<Option<Context>>> = Arc::new(Mutex::new(None));

        // 4 lightweight worker threads to fetch channel logos in parallel
        for _ in 0..4 {
            let rx = Arc::clone(&req_rx);
            let tx = res_tx.clone();
            let ctx_ref = Arc::clone(&ctx_holder);
            std::thread::spawn(move || {
                let client = match reqwest::blocking::Client::builder()
                    .timeout(Duration::from_secs(6))
                    .user_agent("LumenIPTV/0.1")
                    .build()
                {
                    Ok(c) => c,
                    Err(_) => return,
                };

                loop {
                    let url = {
                        let guard = match rx.lock() {
                            Ok(g) => g,
                            Err(_) => break,
                        };
                        match guard.recv() {
                            Ok(u) => u,
                            Err(_) => break,
                        }
                    };

                    let decoded = fetch_and_decode_logo(&client, &url);
                    let _ = tx.send(LoadedLogo {
                        url,
                        image: decoded,
                    });
                    if let Ok(guard) = ctx_ref.lock() {
                        if let Some(ctx) = guard.as_ref() {
                            ctx.request_repaint();
                        }
                    }
                }
            });
        }

        Self {
            entries: HashMap::new(),
            loaded_order: VecDeque::new(),
            req_tx,
            res_rx,
            in_flight: 0,
            ctx_holder,
        }
    }

    /// Uploads any newly downloaded logos to GPU textures. Call once per frame.
    pub fn poll(&mut self, ctx: &Context) {
        if let Ok(mut guard) = self.ctx_holder.lock() {
            if guard.is_none() {
                *guard = Some(ctx.clone());
            }
        }

        while let Ok(item) = self.res_rx.try_recv() {
            self.in_flight = self.in_flight.saturating_sub(1);
            match item.image {
                Some(img) => {
                    let handle = ctx.load_texture(
                        format!("logo:{}", item.url),
                        img,
                        TextureOptions::LINEAR,
                    );
                    self.loaded_order.push_back(item.url.clone());
                    self.entries.insert(item.url, LogoEntry::Loaded(handle));
                }
                None => {
                    self.entries.insert(item.url, LogoEntry::Failed);
                }
            }
        }

        // Evict oldest textures gracefully instead of clearing all visible logos at once
        if self.entries.len() > 800 {
            self.entries.retain(|_, v| !matches!(v, LogoEntry::Failed));
            while self.entries.len() > 600 {
                if let Some(oldest) = self.loaded_order.pop_front() {
                    self.entries.remove(&oldest);
                } else {
                    break;
                }
            }
        }
    }

    pub fn get_or_request(&mut self, url: &str) -> Option<TextureId> {
        if let Some(entry) = self.entries.get(url) {
            return match entry {
                LogoEntry::Loaded(handle) => Some(handle.id()),
                LogoEntry::Loading | LogoEntry::Failed => None,
            };
        }

        if self.in_flight < 48 && (url.starts_with("http://") || url.starts_with("https://")) {
            self.entries.insert(url.to_string(), LogoEntry::Loading);
            self.in_flight += 1;
            let _ = self.req_tx.send(url.to_string());
        }
        None
    }
}

fn fetch_and_decode_logo(client: &reqwest::blocking::Client, url: &str) -> Option<ColorImage> {
    const MAX_LOGO_BYTES: u64 = 2 * 1024 * 1024;
    let resp = client.get(url).send().ok()?;
    if !resp.status().is_success() {
        return None;
    }
    if resp.content_length().is_some_and(|len| len > MAX_LOGO_BYTES) {
        return None;
    }
    let mut bytes = Vec::new();
    resp.take(MAX_LOGO_BYTES + 1).read_to_end(&mut bytes).ok()?;
    if bytes.len() as u64 > MAX_LOGO_BYTES {
        return None;
    }
    let dyn_img = image::load_from_memory(&bytes).ok()?;
    let resized = if dyn_img.width() > 72 || dyn_img.height() > 72 {
        dyn_img.resize(72, 72, FilterType::Triangle)
    } else {
        dyn_img
    };
    let rgba = resized.to_rgba8();
    let size = [rgba.width() as usize, rgba.height() as usize];
    Some(ColorImage::from_rgba_unmultiplied(size, rgba.as_raw()))
}
