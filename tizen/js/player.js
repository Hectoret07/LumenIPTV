/**
 * Dual-engine Video Player for Samsung Smart TV (Tizen):
 * - Primary: Native Samsung hardware `webapis.avplay` (HLS, MPEG-TS, MP4, audio tracks, subtitles)
 * - Fallback: HTML5 `<video>` for instant testing in desktop browsers
 */
window.LumenPlayer = (function () {
  "use strict";

  const ASPECT_MODES = [
    { id: "auto", label: "Auto", avplay: "PLAYER_DISPLAY_MODE_LETTER_BOX", css: "" },
    { id: "full", label: "Rellenar", avplay: "PLAYER_DISPLAY_MODE_FULL_SCREEN", css: "aspect-fill" },
    { id: "zoom", label: "Zoom", avplay: "PLAYER_DISPLAY_MODE_CROPPED_FULL", css: "aspect-zoom" }
  ];

  let callbacks = {};
  let aspectIdx = 0;
  let isPaused = false;
  let currentChannel = null;
  let audioTracks = [];
  let audioTrackPos = 0;
  let subTracks = [];
  let subTrackPos = -1; // -1 = disabled

  const avObj = document.getElementById("av-player");
  const htmlVideo = document.getElementById("html-video");
  const subtitleBox = document.getElementById("subtitle-box");

  function hasAvPlay() {
    return !!(window.webapis && window.webapis.avplay);
  }

  function engineName() {
    return hasAvPlay() ? "AVPlay HW" : "HTML5 Preview";
  }

  function init(cbs) {
    callbacks = cbs || {};

    // Suspend/restore cleanly on Samsung TV Instant On / multitasking
    document.addEventListener("visibilitychange", function () {
      if (!currentChannel || !hasAvPlay()) return;
      try {
        if (document.hidden) {
          window.webapis.avplay.suspend();
        } else {
          window.webapis.avplay.restore();
        }
      } catch (_) {}
    });

    htmlVideo.addEventListener("playing", function () {
      isPaused = false;
      if (callbacks.onPlaying) callbacks.onPlaying();
    });
    htmlVideo.addEventListener("waiting", function () {
      if (callbacks.onBuffering) callbacks.onBuffering(true, "Cargando búfer...");
    });
    htmlVideo.addEventListener("error", function () {
      if (callbacks.onError) {
        callbacks.onError("El navegador no pudo reproducir este formato (en TV Samsung lo decodifica AVPlay por hardware).");
      }
    });
  }

  function stop() {
    isPaused = false;
    subtitleBox.textContent = "";
    subtitleBox.classList.add("hidden");
    avObj.classList.remove("active");
    htmlVideo.classList.remove("active");

    if (hasAvPlay()) {
      try { window.webapis.avplay.stop(); } catch (_) {}
      try { window.webapis.avplay.close(); } catch (_) {}
    }
    try {
      htmlVideo.pause();
      htmlVideo.removeAttribute("src");
      htmlVideo.load();
    } catch (_) {}
  }

  function play(channel) {
    stop();
    currentChannel = channel;
    audioTracks = [];
    subTracks = [];
    audioTrackPos = 0;
    subTrackPos = -1;

    if (callbacks.onBuffering) callbacks.onBuffering(true, "Conectando " + channel.name + "...");

    if (hasAvPlay()) {
      playWithAvPlay(channel);
    } else {
      playWithHtml5(channel);
    }
  }

  function playWithAvPlay(channel) {
    const av = window.webapis.avplay;
    avObj.classList.add("active");

    try {
      av.open(channel.url);

      if (channel.userAgent) {
        try { av.setStreamingProperty("USER_AGENT", channel.userAgent); } catch (_) {}
      }
      if (channel.referrer) {
        try { av.setStreamingProperty("COOKIE", "Referer=" + channel.referrer); } catch (_) {}
      }

      av.setDisplayRect(0, 0, window.innerWidth || 1920, window.innerHeight || 1080);
      applyAspectAvPlay();

      av.setListener({
        onbufferingstart: function () {
          if (callbacks.onBuffering) callbacks.onBuffering(true, "Cargando búfer...");
        },
        onbufferingprogress: function (percent) {
          if (callbacks.onBuffering) callbacks.onBuffering(true, "Cargando " + percent + "%...");
        },
        onbufferingcomplete: function () {
          if (callbacks.onBuffering) callbacks.onBuffering(false);
          if (callbacks.onPlaying) callbacks.onPlaying();
          refreshAvPlayTracks();
        },
        onstreamcompleted: function () {
          if (callbacks.onError) callbacks.onError("La emisión finalizó o se cortó el servidor.");
        },
        oncurrentplaytime: function () {},
        onerror: function (errType) {
          if (callbacks.onError) callbacks.onError("Error AVPlay: " + errType);
        },
        onsubtitlechange: function (_dur, text) {
          if (subTrackPos >= 0 && text) {
            subtitleBox.textContent = String(text).replace(/<[^>]+>/g, "");
            subtitleBox.classList.remove("hidden");
          } else {
            subtitleBox.textContent = "";
            subtitleBox.classList.add("hidden");
          }
        }
      });

      av.prepareAsync(
        function () {
          try {
            av.play();
            isPaused = false;
            refreshAvPlayTracks();
            if (callbacks.onPlaying) callbacks.onPlaying();
          } catch (e) {
            if (callbacks.onError) callbacks.onError("No se pudo iniciar la reproducción: " + e.message);
          }
        },
        function (err) {
          if (callbacks.onError) callbacks.onError("No se pudo abrir el stream (" + err + ").");
        }
      );
    } catch (e) {
      if (callbacks.onError) callbacks.onError("Error inicializando AVPlay: " + e.message);
    }
  }

  function refreshAvPlayTracks() {
    if (!hasAvPlay()) return;
    try {
      const total = window.webapis.avplay.getTotalTrackInfo() || [];
      audioTracks = total.filter(function (t) { return t.type === "AUDIO"; });
      subTracks = total.filter(function (t) { return t.type === "TEXT"; });
    } catch (_) {}
  }

  function playWithHtml5(channel) {
    htmlVideo.classList.add("active");
    applyAspectHtml5();
    htmlVideo.src = channel.url;
    const p = htmlVideo.play();
    if (p && typeof p.catch === "function") {
      p.catch(function (err) {
        if (callbacks.onError) {
          callbacks.onError("Vista previa navegador: " + (err.message || "formato HLS/TS requiere TV Samsung AVPlay"));
        }
      });
    }
  }

  function togglePause() {
    if (!currentChannel) return false;
    if (hasAvPlay()) {
      try {
        const state = window.webapis.avplay.getState();
        if (state === "PLAYING") {
          window.webapis.avplay.pause();
          isPaused = true;
        } else if (state === "PAUSED") {
          window.webapis.avplay.play();
          isPaused = false;
        }
      } catch (_) {}
    } else {
      if (htmlVideo.paused) {
        htmlVideo.play();
        isPaused = false;
      } else {
        htmlVideo.pause();
        isPaused = true;
      }
    }
    return isPaused;
  }

  function applyAspectAvPlay() {
    if (!hasAvPlay()) return;
    const mode = ASPECT_MODES[aspectIdx];
    try {
      window.webapis.avplay.setDisplayMethod(mode.avplay);
    } catch (_) {
      try {
        window.webapis.avplay.setDisplayMethod("PLAYER_DISPLAY_MODE_AUTO_ASPECT_RATIO");
      } catch (_) {}
    }
  }

  function applyAspectHtml5() {
    htmlVideo.classList.remove("aspect-zoom", "aspect-fill");
    const css = ASPECT_MODES[aspectIdx].css;
    if (css) htmlVideo.classList.add(css);
  }

  function cycleAspect() {
    aspectIdx = (aspectIdx + 1) % ASPECT_MODES.length;
    if (hasAvPlay()) applyAspectAvPlay();
    else applyAspectHtml5();
    return ASPECT_MODES[aspectIdx].label;
  }

  function currentAspectLabel() {
    return ASPECT_MODES[aspectIdx].label;
  }

  function cycleAudioTrack() {
    if (!hasAvPlay() || audioTracks.length <= 1) {
      return audioTracks.length === 1 ? "Audio: pista única" : "Audio: predeterminado";
    }
    audioTrackPos = (audioTrackPos + 1) % audioTracks.length;
    const t = audioTracks[audioTrackPos];
    try {
      window.webapis.avplay.setSelectTrack("AUDIO", t.index);
    } catch (_) {}
    const extra = parseExtraInfo(t.extra_info);
    return "Audio: " + (extra.language || "Pista " + (audioTrackPos + 1));
  }

  function cycleSubtitleTrack() {
    if (!hasAvPlay() || subTracks.length === 0) {
      return "Subtítulos: no disponibles";
    }
    subTrackPos++;
    if (subTrackPos >= subTracks.length) {
      subTrackPos = -1;
      subtitleBox.textContent = "";
      subtitleBox.classList.add("hidden");
      try { window.webapis.avplay.setSilentSubtitle(true); } catch (_) {}
      return "Subtítulos: desactivados";
    }
    const t = subTracks[subTrackPos];
    try {
      window.webapis.avplay.setSilentSubtitle(false);
      window.webapis.avplay.setSelectTrack("TEXT", t.index);
    } catch (_) {}
    const extra = parseExtraInfo(t.extra_info);
    return "Subtítulos: " + (extra.track_lang || "Pista " + (subTrackPos + 1));
  }

  function parseExtraInfo(raw) {
    try { return JSON.parse(raw || "{}"); } catch (_) { return {}; }
  }

  return {
    init: init,
    play: play,
    stop: stop,
    togglePause: togglePause,
    cycleAspect: cycleAspect,
    currentAspectLabel: currentAspectLabel,
    cycleAudioTrack: cycleAudioTrack,
    cycleSubtitleTrack: cycleSubtitleTrack,
    engineName: engineName
  };
})();
