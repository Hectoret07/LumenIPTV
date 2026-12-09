use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::Path;
use std::time::Duration;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct Channel {
    pub id: String,
    pub name: String,
    pub url: String,
    pub group: String,
    pub logo: Option<String>,
    pub tvg_id: Option<String>,
    pub tvg_name: Option<String>,
    pub user_agent: Option<String>,
    pub referrer: Option<String>,
    pub vlc_options: Vec<String>,
}

impl Channel {
    /// Generates initials (up to 2 chars) for clean monogram fallback when no logo is available.
    pub fn initials(&self) -> String {
        let words: Vec<&str> = self
            .name
            .split(|c: char| !c.is_alphanumeric())
            .filter(|w| !w.is_empty())
            .collect();
        match words.as_slice() {
            [] => "TV".to_string(),
            [single] => single.chars().take(2).collect::<String>().to_uppercase(),
            [first, second, ..] => {
                let mut out = String::new();
                if let Some(c) = first.chars().next() {
                    out.push(c);
                }
                if let Some(c) = second.chars().next() {
                    out.push(c);
                }
                out.to_uppercase()
            }
        }
    }
}

#[derive(Default)]
struct PendingMeta {
    name: Option<String>,
    group: Option<String>,
    logo: Option<String>,
    tvg_id: Option<String>,
    tvg_name: Option<String>,
    user_agent: Option<String>,
    referrer: Option<String>,
    vlc_options: Vec<String>,
}

/// Parses an M3U / M3U8 playlist string into a list of `Channel` entries.
pub fn parse_m3u(content: &str, base_dir: Option<&Path>) -> Vec<Channel> {
    let cleaned = content.strip_prefix('\u{feff}').unwrap_or(content);
    let mut channels = Vec::new();
    let mut pending = PendingMeta::default();
    let mut seen_ids: HashMap<String, usize> = HashMap::new();

    for raw_line in cleaned.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }

        if line.starts_with("#EXTM3U") {
            continue;
        }

        if let Some(rest) = line.strip_prefix("#EXTINF:") {
            let (attrs_part, title_part) = split_extinf_header_and_title(rest);
            let attrs = parse_attributes(attrs_part);

            if let Some(v) = get_attr(&attrs, &["tvg-id", "channel-id"]) {
                pending.tvg_id = Some(v);
            }
            if let Some(v) = get_attr(&attrs, &["tvg-name"]) {
                pending.tvg_name = Some(v);
            }
            if let Some(v) = get_attr(&attrs, &["tvg-logo", "logo"]) {
                if !v.is_empty() {
                    pending.logo = Some(v);
                }
            }
            if let Some(v) = get_attr(&attrs, &["group-title", "tvg-group", "group"]) {
                if !v.is_empty() {
                    pending.group = Some(v);
                }
            }
            if let Some(v) = get_attr(&attrs, &["user-agent", "http-user-agent"]) {
                pending.user_agent = Some(v);
            }
            if let Some(v) = get_attr(&attrs, &["http-referrer", "http-referer", "referrer"]) {
                pending.referrer = Some(v);
            }

            let trimmed_title = title_part.trim();
            if !trimmed_title.is_empty() {
                pending.name = Some(trimmed_title.to_string());
            } else if let Some(ref tvg_name) = pending.tvg_name {
                pending.name = Some(tvg_name.clone());
            }
            continue;
        }

        if let Some(group) = line.strip_prefix("#EXTGRP:") {
            let g = group.trim();
            if !g.is_empty() {
                pending.group = Some(g.to_string());
            }
            continue;
        }

        if let Some(opt) = line.strip_prefix("#EXTVLCOPT:") {
            let opt = opt.trim();
            if let Some((k, v)) = opt.split_once('=') {
                let key = k.trim().to_ascii_lowercase();
                let val = v.trim().to_string();
                match key.as_str() {
                    "http-user-agent" => pending.user_agent = Some(val),
                    "http-referrer" | "http-referer" => pending.referrer = Some(val),
                    _ => {
                        if is_safe_vlc_option(&key) {
                            pending.vlc_options.push(format!(":{key}={val}"));
                        }
                    }
                }
            }
            continue;
        }

        if let Some(prop) = line.strip_prefix("#KODIPROP:") {
            if let Some((k, v)) = prop.trim().split_once('=') {
                if k.trim()
                    .eq_ignore_ascii_case("inputstream.adaptive.stream_headers")
                {
                    for pair in v.split('&') {
                        if let Some((hk, hv)) = pair.split_once('=') {
                            let hk_l = hk.trim().to_ascii_lowercase();
                            let hv_v = hv.trim().to_string();
                            if hk_l == "user-agent" {
                                pending.user_agent = Some(hv_v);
                            } else if hk_l == "referer" || hk_l == "referrer" {
                                pending.referrer = Some(hv_v);
                            }
                        }
                    }
                }
            }
            continue;
        }

        if line.starts_with('#') {
            continue;
        }

        // Stream URL or local path line
        let resolved_url = resolve_stream_url(line, base_dir);
        let name = pending
            .name
            .take()
            .or_else(|| pending.tvg_name.clone())
            .unwrap_or_else(|| derive_name_from_url(&resolved_url));

        let group = pending
            .group
            .take()
            .filter(|g| !g.trim().is_empty())
            .unwrap_or_else(|| "Sin categoría".to_string());

        let base_id = format!("{}|{}", resolved_url, name);
        let count = seen_ids.entry(base_id.clone()).or_insert(0);
        *count += 1;
        let id = if *count == 1 {
            base_id
        } else {
            format!("{}#{}", base_id, count)
        };

        channels.push(Channel {
            id,
            name,
            url: resolved_url,
            group,
            logo: pending.logo.take(),
            tvg_id: pending.tvg_id.take(),
            tvg_name: pending.tvg_name.take(),
            user_agent: pending.user_agent.take(),
            referrer: pending.referrer.take(),
            vlc_options: std::mem::take(&mut pending.vlc_options),
        });
    }

    channels
}

/// Splits `#EXTINF:` payload into `(attributes_section, channel_title)` respecting quoted strings.
fn split_extinf_header_and_title(s: &str) -> (&str, &str) {
    let mut in_double = false;
    let mut in_single = false;
    let bytes = s.as_bytes();
    let mut i = 0;

    while i < bytes.len() {
        let b = bytes[i];
        match b {
            b'"' if !in_single => in_double = !in_double,
            b'\'' if !in_double => in_single = !in_single,
            b',' if !in_double && !in_single => {
                return (&s[..i], &s[i + 1..]);
            }
            _ => {}
        }
        i += 1;
    }

    (s, "")
}

/// Extracts `key="value"` or `key='value'` pairs from the `#EXTINF` attribute header.
fn parse_attributes(header: &str) -> HashMap<String, String> {
    let mut map = HashMap::new();
    let chars: Vec<char> = header.chars().collect();
    let n = chars.len();
    let mut i = 0;

    while i < n {
        // Skip whitespace and leading duration token
        while i < n && (chars[i].is_whitespace() || chars[i] == ',') {
            i += 1;
        }
        if i >= n {
            break;
        }

        // Read potential key until '=' or whitespace
        let key_start = i;
        while i < n && chars[i] != '=' && !chars[i].is_whitespace() {
            i += 1;
        }
        if i >= n || chars[i] != '=' {
            // Not a key=value token (e.g., duration "-1")
            continue;
        }

        let key: String = chars[key_start..i].iter().collect();
        i += 1; // skip '='

        if i >= n {
            break;
        }

        let val = if chars[i] == '"' || chars[i] == '\'' {
            let quote = chars[i];
            i += 1;
            let val_start = i;
            while i < n && chars[i] != quote {
                i += 1;
            }
            let v: String = chars[val_start..i].iter().collect();
            if i < n && chars[i] == quote {
                i += 1;
            }
            v
        } else {
            let val_start = i;
            while i < n && !chars[i].is_whitespace() {
                i += 1;
            }
            chars[val_start..i].iter().collect()
        };

        map.insert(key.to_ascii_lowercase(), val.trim().to_string());
    }

    map
}

fn get_attr(map: &HashMap<String, String>, keys: &[&str]) -> Option<String> {
    for k in keys {
        if let Some(v) = map.get(*k) {
            if !v.is_empty() {
                return Some(v.clone());
            }
        }
    }
    None
}

fn is_safe_vlc_option(key: &str) -> bool {
    matches!(
        key,
        "network-caching"
            | "live-caching"
            | "http-reconnect"
            | "rtsp-tcp"
            | "avcodec-hw"
            | "deinterlace"
            | "deinterlace-mode"
    )
}

fn resolve_stream_url(raw: &str, base_dir: Option<&Path>) -> String {
    let lower = raw.to_ascii_lowercase();
    if lower.starts_with("http://")
        || lower.starts_with("https://")
        || lower.starts_with("rtsp://")
        || lower.starts_with("rtmp://")
        || lower.starts_with("rtmps://")
        || lower.starts_with("udp://")
        || lower.starts_with("rtp://")
        || lower.starts_with("mms://")
        || lower.starts_with("mmsh://")
        || lower.starts_with("file://")
    {
        return raw.to_string();
    }

    let p = Path::new(raw);
    if p.is_absolute() {
        return raw.to_string();
    }

    if let Some(base) = base_dir {
        let joined = base.join(p);
        return joined.to_string_lossy().to_string();
    }

    raw.to_string()
}

fn derive_name_from_url(url: &str) -> String {
    if let Ok(parsed) = url::Url::parse(url) {
        if let Some(seg) = parsed.path_segments().and_then(|mut s| s.next_back()) {
            let cleaned = seg.trim();
            if !cleaned.is_empty() {
                return cleaned
                    .trim_end_matches(".m3u8")
                    .trim_end_matches(".ts")
                    .replace(['_', '-'], " ");
            }
        }
        if let Some(host) = parsed.host_str() {
            return host.to_string();
        }
    }
    url.chars().take(48).collect()
}

/// Fetches a remote M3U/M3U8 playlist over HTTP(S).
pub fn fetch_playlist_from_url(url: &str) -> Result<Vec<Channel>, String> {
    let client = reqwest::blocking::Client::builder()
        .timeout(Duration::from_secs(25))
        .user_agent("LumenIPTV/0.1 (VLC/3.0)")
        .build()
        .map_err(|e| format!("Error creando cliente HTTP: {e}"))?;

    let resp = client
        .get(url)
        .send()
        .map_err(|e| format!("No se pudo descargar la lista: {e}"))?;

    if !resp.status().is_success() {
        return Err(format!("El servidor respondió con código HTTP {}", resp.status()));
    }

    let bytes = resp
        .bytes()
        .map_err(|e| format!("Error leyendo respuesta HTTP: {e}"))?;

    let text = String::from_utf8_lossy(&bytes);
    let channels = parse_m3u(&text, None);
    if channels.is_empty() {
        return Err("La lista se descargó pero no contiene canales válidos.".to_string());
    }
    Ok(channels)
}

/// Reads and parses a local M3U/M3U8 file.
pub fn load_playlist_from_file(path: &Path) -> Result<Vec<Channel>, String> {
    let bytes = std::fs::read(path)
        .map_err(|e| format!("No se pudo leer el archivo '{}': {e}", path.display()))?;
    let text = String::from_utf8_lossy(&bytes);
    let channels = parse_m3u(&text, path.parent());
    if channels.is_empty() {
        return Err("El archivo no contiene canales M3U válidos.".to_string());
    }
    Ok(channels)
}

/// Built-in legal open-source/public sample playlist so the user can test playback immediately.
pub fn demo_sample_m3u() -> &'static str {
    r#"#EXTM3U
#EXTINF:-1 tvg-id="bbb" tvg-name="Big Buck Bunny (HLS Demo)" group-title="Demos Abiertos (HLS)",Big Buck Bunny — 1080p HLS
https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8
#EXTINF:-1 tvg-id="sintel" tvg-name="Sintel (Multiaudio / Subtítulos)" group-title="Demos Abiertos (HLS)",Sintel — Demo VOD HLS
https://bitdash-a.akamaihd.net/content/sintel/hls/playlist.m3u8
#EXTINF:-1 tvg-id="tears" tvg-name="Tears of Steel" group-title="Demos Abiertos (HLS)",Tears of Steel — 4K/HD Demo
https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8
#EXTINF:-1 tvg-id="fmp4" tvg-name="Apple BipBop Multi-Audio & Subtítulos" group-title="Pruebas Audio y Subtítulos",BipBop — Múltiples Pistas Audio & Subtítulos
https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8
#EXTINF:-1 tvg-id="dw-es" tvg-name="DW Español" tvg-logo="https://upload.wikimedia.org/wikipedia/commons/thumb/7/75/Deutsche_Welle_symbol_2012.svg/240px-Deutsche_Welle_symbol_2012.svg.png" group-title="Noticias Internacionales",DW Español (En Vivo)
https://dwamdstream104.akamaized.net/hls/live/2015530/dwstream104/index.m3u8
#EXTINF:-1 tvg-id="france24-es" tvg-name="France 24 Español" tvg-logo="https://upload.wikimedia.org/wikipedia/commons/thumb/8/8a/France24.png/240px-France24.png" group-title="Noticias Internacionales",France 24 Español (En Vivo)
https://static.france24.com/live/F24_ES_HI_HLS/live_web.m3u8
#EXTINF:-1 tvg-id="nasa-tv" tvg-name="NASA+ Live" group-title="Ciencia y Espacio",NASA+ (En Vivo)
https://ntv1.akamaized.net/hls/live/2014075/NASA-NTV1-HLS/master.m3u8
"#
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_extinf_with_commas_in_quotes_and_vlcopt() {
        let sample = "\u{feff}#EXTM3U\r\n\
#EXTINF:-1 tvg-id=\"ch1\" tvg-name=\"News, 24/7\" tvg-logo=\"https://example.com/logo.png\" group-title=\"Noticias\",Canal Noticias HD\r\n\
#EXTVLCOPT:http-user-agent=CustomUA/1.0\r\n\
#EXTVLCOPT:http-referrer=https://ref.example.com/\r\n\
https://stream.example.com/live/ch1.m3u8\r\n\
#EXTINF:-1,Simple Channel\r\n\
#EXTGRP:Deportes\r\n\
http://stream.example.com/sports.ts\r\n";

        let channels = parse_m3u(sample, None);
        assert_eq!(channels.len(), 2);

        assert_eq!(channels[0].name, "Canal Noticias HD");
        assert_eq!(channels[0].group, "Noticias");
        assert_eq!(channels[0].tvg_id.as_deref(), Some("ch1"));
        assert_eq!(channels[0].tvg_name.as_deref(), Some("News, 24/7"));
        assert_eq!(channels[0].logo.as_deref(), Some("https://example.com/logo.png"));
        assert_eq!(channels[0].user_agent.as_deref(), Some("CustomUA/1.0"));
        assert_eq!(channels[0].referrer.as_deref(), Some("https://ref.example.com/"));
        assert_eq!(channels[0].url, "https://stream.example.com/live/ch1.m3u8");

        assert_eq!(channels[1].name, "Simple Channel");
        assert_eq!(channels[1].group, "Deportes");
        assert_eq!(channels[1].url, "http://stream.example.com/sports.ts");
    }

    #[test]
    fn parses_demo_playlist() {
        let channels = parse_m3u(demo_sample_m3u(), None);
        assert!(channels.len() >= 5);
        assert!(channels.iter().any(|c| c.group == "Pruebas Audio y Subtítulos"));
    }
}
