/**
 * M3U / M3U8 Parser for LumenIPTV Samsung Tizen TV
 * Feature parity with PC (Rust) and Android (Kotlin) parsers.
 */
window.LumenM3U = (function () {
  "use strict";

  const DEMO_M3U = [
    "#EXTM3U",
    '#EXTINF:-1 tvg-id="bbb" group-title="Demos Abiertos (HLS)",Big Buck Bunny — 1080p HLS',
    "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
    '#EXTINF:-1 tvg-id="sintel" group-title="Demos Abiertos (HLS)",Sintel — Demo VOD HLS',
    "https://bitdash-a.akamaihd.net/content/sintel/hls/playlist.m3u8",
    '#EXTINF:-1 tvg-id="tos" group-title="Demos Abiertos (HLS)",Tears of Steel — HD Demo',
    "https://demo.unified-streaming.com/k8s/features/stable/video/tears-of-steel/tears-of-steel.ism/.m3u8",
    '#EXTINF:-1 tvg-id="dw" group-title="Noticias Internacionales",DW Español (En Vivo)',
    "https://dwamdstream104.akamaized.net/hls/live/2015530/dwstream104/index.m3u8",
    '#EXTINF:-1 tvg-id="f24" group-title="Noticias Internacionales",France 24 Español (En Vivo)',
    "https://static.france24.com/live/F24_ES_LO_HLS/live_web.m3u8",
    '#EXTINF:-1 tvg-id="nasa" group-title="Ciencia y Espacio",NASA+ (En Vivo)',
    "https://ntv1.akamaized.net/hls/live/2014075/NASA-NTV1-HLS/master.m3u8"
  ].join("\n");

  function findUnquotedComma(str) {
    let inQuotes = false;
    for (let i = 0; i < str.length; i++) {
      const c = str[i];
      if (c === '"') inQuotes = !inQuotes;
      else if (c === "," && !inQuotes) return i;
    }
    return -1;
  }

  function parseAttrs(metaPart) {
    const attrs = {};
    const re = /([A-Za-z0-9_-]+)\s*=\s*"([^"]*)"/g;
    let m;
    while ((m = re.exec(metaPart)) !== null) {
      attrs[m[1].toLowerCase()] = m[2].trim();
    }
    return attrs;
  }

  function initials(name) {
    const words = (name || "")
      .split(/[^A-Za-z0-9ÁÉÍÓÚÜÑáéíóúüñ]+/)
      .filter(Boolean);
    if (words.length === 0) return "TV";
    if (words.length === 1) return words[0].slice(0, 2).toUpperCase();
    return (words[0][0] + words[1][0]).toUpperCase();
  }

  function parse(rawText) {
    const channels = [];
    const lines = String(rawText || "").replace(/\r/g, "").split("\n");
    let pending = null;
    let extGrp = null;
    let userAgent = null;
    let referrer = null;
    let seq = 1;

    for (let i = 0; i < lines.length; i++) {
      const line = lines[i].trim();
      if (!line) continue;

      if (line.startsWith("#EXTINF:")) {
        const body = line.slice(8);
        const commaIdx = findUnquotedComma(body);
        const metaPart = commaIdx >= 0 ? body.slice(0, commaIdx) : body;
        const titlePart = commaIdx >= 0 ? body.slice(commaIdx + 1).trim() : "";
        const attrs = parseAttrs(metaPart);
        pending = {
          name: titlePart || attrs["tvg-name"] || "Canal " + seq,
          group: attrs["group-title"] || extGrp || "Sin categoría",
          logo: attrs["tvg-logo"] || null,
          tvgId: attrs["tvg-id"] || null
        };
      } else if (line.startsWith("#EXTGRP:")) {
        extGrp = line.slice(8).trim() || null;
        if (pending && (!pending.group || pending.group === "Sin categoría") && extGrp) {
          pending.group = extGrp;
        }
      } else if (line.startsWith("#EXTVLCOPT:")) {
        const opt = line.slice(11).trim();
        const lower = opt.toLowerCase();
        if (lower.startsWith("http-user-agent=")) {
          userAgent = opt.slice(16).trim();
        } else if (lower.startsWith("http-referrer=")) {
          referrer = opt.slice(14).trim();
        }
      } else if (line.startsWith("#")) {
        continue;
      } else {
        const url = line;
        const info = pending || {
          name: "Canal " + seq,
          group: extGrp || "Sin categoría",
          logo: null,
          tvgId: null
        };
        channels.push({
          id: "ch-" + seq + "-" + url.slice(-16),
          name: info.name,
          group: info.group || "Sin categoría",
          logo: info.logo,
          tvgId: info.tvgId,
          url: url,
          userAgent: userAgent,
          referrer: referrer,
          initials: initials(info.name)
        });
        seq++;
        pending = null;
        extGrp = null;
        userAgent = null;
        referrer = null;
      }
    }

    return channels;
  }

  return {
    DEMO_M3U: DEMO_M3U,
    parse: parse
  };
})();
