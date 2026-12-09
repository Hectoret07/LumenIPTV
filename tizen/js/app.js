/**
 * Main controller & Samsung TV Remote D-Pad navigation for LumenIPTV Tizen
 */
(function () {
  "use strict";

  const STORAGE_KEY = "lumen_iptv_tizen_v1";
  const DEFAULT_PLAYLIST = {
    id: "builtin-demo",
    name: "Canales de Prueba (Demo)",
    type: "demo",
    source: ""
  };

  let state = loadState();
  let allChannels = [];
  let filteredChannels = [];
  let categories = [];
  let activeTab = "all"; // all | favorites | recents | playlists
  let selectedCategory = null;
  let searchQuery = "";
  let playingChannel = null;
  let hudVisible = false;
  let hudTimer = null;
  let toastTimer = null;
  let focusedEl = null;

  // DOM refs
  const viewChannels = document.getElementById("view-channels");
  const viewPlaylists = document.getElementById("view-playlists");
  const stageTitle = document.getElementById("stage-title");
  const stageSubtitle = document.getElementById("stage-subtitle");
  const categoryBar = document.getElementById("category-bar");
  const channelGrid = document.getElementById("channel-grid");
  const playlistList = document.getElementById("playlist-list");
  const searchInput = document.getElementById("search-input");
  const plNameInput = document.getElementById("pl-name");
  const plUrlInput = document.getElementById("pl-url");
  const btnAddUrl = document.getElementById("btn-add-url");

  const playerHud = document.getElementById("player-hud");
  const hudChannelName = document.getElementById("hud-channel-name");
  const hudChannelGroup = document.getElementById("hud-channel-group");
  const hudEngineBadge = document.getElementById("hud-engine-badge");
  const hudAspectBadge = document.getElementById("hud-aspect-badge");
  const hudLoader = document.getElementById("hud-loader");
  const hudLoaderText = document.getElementById("hud-loader-text");
  const hudError = document.getElementById("hud-error");
  const hudErrorText = document.getElementById("hud-error-text");
  const btnPlayPause = document.getElementById("btn-playpause");
  const toastEl = document.getElementById("toast");

  function loadState() {
    try {
      const parsed = JSON.parse(localStorage.getItem(STORAGE_KEY) || "null");
      if (parsed && Array.isArray(parsed.playlists) && parsed.playlists.length > 0) {
        return {
          playlists: parsed.playlists,
          activePlaylistId: parsed.activePlaylistId || parsed.playlists[0].id,
          favorites: Array.isArray(parsed.favorites) ? parsed.favorites : [],
          recents: Array.isArray(parsed.recents) ? parsed.recents : []
        };
      }
    } catch (_) {}
    return {
      playlists: [DEFAULT_PLAYLIST],
      activePlaylistId: DEFAULT_PLAYLIST.id,
      favorites: [],
      recents: []
    };
  }

  function saveState() {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    } catch (_) {}
  }

  function showToast(msg) {
    toastEl.textContent = msg;
    toastEl.classList.remove("hidden");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      toastEl.classList.add("hidden");
    }, 2800);
  }

  function registerSamsungRemoteKeys() {
    if (!window.tizen || !window.tizen.tvinputdevice) return;
    const keys = [
      "ChannelUp", "ChannelDown",
      "MediaPlayPause", "MediaPlay", "MediaPause", "MediaStop",
      "ColorF0Red", "ColorF1Green", "ColorF2Yellow", "ColorF3Blue"
    ];
    keys.forEach(function (k) {
      try { window.tizen.tvinputdevice.registerKey(k); } catch (_) {}
    });
  }

  function setFocus(el) {
    if (!el) return;
    if (focusedEl && focusedEl !== el) {
      focusedEl.classList.remove("focused");
      if (focusedEl.tagName === "INPUT") focusedEl.blur();
    }
    focusedEl = el;
    el.classList.add("focused");
    if (typeof el.focus === "function") el.focus();
    if (typeof el.scrollIntoView === "function") {
      try { el.scrollIntoView({ block: "nearest", inline: "nearest" }); } catch (_) {}
    }
  }

  function loadActivePlaylist() {
    const pl = state.playlists.find(function (p) { return p.id === state.activePlaylistId; }) || state.playlists[0];
    if (!pl) return;
    state.activePlaylistId = pl.id;
    saveState();

    stageTitle.textContent = pl.name;
    stageSubtitle.textContent = "Cargando canales...";
    selectedCategory = null;

    if (pl.type === "demo") {
      applyChannels(window.LumenM3U.parse(window.LumenM3U.DEMO_M3U));
      return;
    }

    httpGetText(pl.source, function (err, text) {
      if (err) {
        allChannels = [];
        filteredChannels = [];
        categories = [];
        stageSubtitle.textContent = "Error al cargar la lista: " + err;
        renderCategories();
        renderChannelGrid();
        return;
      }
      const parsed = window.LumenM3U.parse(text);
      if (!parsed.length) {
        allChannels = [];
        filteredChannels = [];
        categories = [];
        stageSubtitle.textContent = "Error: la lista no contiene canales M3U válidos.";
        renderCategories();
        renderChannelGrid();
        return;
      }
      applyChannels(parsed);
      showToast(parsed.length + " canales cargados");
    });
  }

  function httpGetText(url, cb) {
    try {
      const xhr = new XMLHttpRequest();
      xhr.open("GET", url, true);
      xhr.timeout = 20000;
      xhr.onreadystatechange = function () {
        if (xhr.readyState !== 4) return;
        if (xhr.status >= 200 && xhr.status < 300) {
          cb(null, xhr.responseText || "");
        } else {
          cb("HTTP " + (xhr.status || "error de red"));
        }
      };
      xhr.onerror = function () { cb("error de red"); };
      xhr.ontimeout = function () { cb("tiempo de espera agotado"); };
      xhr.send();
    } catch (e) {
      cb(e.message || "error");
    }
  }

  function applyChannels(list) {
    allChannels = list;
    const map = {};
    list.forEach(function (c) {
      map[c.group] = (map[c.group] || 0) + 1;
    });
    categories = Object.keys(map).sort().map(function (k) {
      return { name: k, count: map[k] };
    });
    rebuildFiltered();
    renderCategories();
    renderChannelGrid();
  }

  function rebuildFiltered() {
    const q = searchQuery.trim().toLowerCase();
    let base = allChannels;
    if (activeTab === "favorites") {
      base = allChannels.filter(function (c) { return state.favorites.indexOf(c.url) >= 0; });
    } else if (activeTab === "recents") {
      base = state.recents
        .map(function (u) { return allChannels.find(function (c) { return c.url === u; }); })
        .filter(Boolean);
    }

    filteredChannels = base.filter(function (c) {
      const okCat = !selectedCategory || c.group === selectedCategory;
      const okQ = !q || c.name.toLowerCase().indexOf(q) >= 0 || c.group.toLowerCase().indexOf(q) >= 0;
      return okCat && okQ;
    });

    const pl = state.playlists.find(function (p) { return p.id === state.activePlaylistId; });
    stageTitle.textContent =
      activeTab === "favorites" ? "Canales Favoritos" :
      activeTab === "recents" ? "Vistos Recientemente" :
      (pl ? pl.name : "Canales");
    stageSubtitle.textContent = filteredChannels.length + " canales disponibles · Pulsa OK para reproducir";
  }

  function renderCategories() {
    categoryBar.innerHTML = "";
    if (categories.length <= 1) return;

    const allBtn = document.createElement("button");
    allBtn.className = "cat-chip focusable" + (selectedCategory === null ? " active" : "");
    allBtn.dataset.zone = "categories";
    allBtn.textContent = "Todas (" + allChannels.length + ")";
    allBtn.onclick = function () {
      selectedCategory = null;
      rebuildFiltered();
      renderCategories();
      renderChannelGrid();
      setFocus(categoryBar.firstChild);
    };
    categoryBar.appendChild(allBtn);

    categories.forEach(function (cat) {
      const btn = document.createElement("button");
      btn.className = "cat-chip focusable" + (selectedCategory === cat.name ? " active" : "");
      btn.dataset.zone = "categories";
      btn.textContent = cat.name + " (" + cat.count + ")";
      btn.onclick = function () {
        selectedCategory = cat.name;
        rebuildFiltered();
        renderCategories();
        renderChannelGrid();
      };
      categoryBar.appendChild(btn);
    });
  }

  function renderChannelGrid() {
    channelGrid.innerHTML = "";
    if (!filteredChannels.length) {
      const empty = document.createElement("div");
      empty.style.gridColumn = "1 / -1";
      empty.style.padding = "60px 0";
      empty.style.textAlign = "center";
      empty.style.color = "#94a3b8";
      empty.style.fontSize = "22px";
      empty.textContent = "No hay canales en esta vista.";
      channelGrid.appendChild(empty);
      return;
    }

    // Cap rendered DOM nodes to 300 at once for ultra-snappy Tizen TV scrolling
    const slice = filteredChannels.slice(0, 300);
    slice.forEach(function (ch, idx) {
      const card = document.createElement("button");
      card.className = "ch-card focusable";
      card.dataset.zone = "grid";
      card.dataset.index = String(idx);

      const logo = document.createElement("div");
      logo.className = "ch-logo";
      if (ch.logo) {
        const img = document.createElement("img");
        img.src = ch.logo;
        img.alt = ch.name;
        img.onerror = function () { logo.textContent = ch.initials; };
        logo.appendChild(img);
      } else {
        logo.textContent = ch.initials;
      }

      const meta = document.createElement("div");
      meta.className = "ch-meta";
      const nameEl = document.createElement("div");
      nameEl.className = "ch-name";
      nameEl.textContent = ch.name;
      const grpEl = document.createElement("div");
      grpEl.className = "ch-group";
      const numLabel = (idx + 1 < 10 ? "0" : "") + (idx + 1);
      grpEl.textContent = numLabel + " · " + ch.group;
      meta.appendChild(nameEl);
      meta.appendChild(grpEl);

      card.appendChild(logo);
      card.appendChild(meta);

      if (state.favorites.indexOf(ch.url) >= 0) {
        const fav = document.createElement("span");
        fav.className = "ch-fav";
        fav.textContent = "★";
        card.appendChild(fav);
      }

      card.onclick = function () { openPlayer(ch); };
      channelGrid.appendChild(card);
    });
  }

  function renderPlaylists() {
    playlistList.innerHTML = "";
    state.playlists.forEach(function (pl) {
      const row = document.createElement("div");
      row.className = "pl-row";

      const item = document.createElement("button");
      item.className = "pl-item focusable" + (pl.id === state.activePlaylistId ? " active" : "");
      item.dataset.zone = "playlists";
      const title = document.createElement("div");
      title.className = "pl-title";
      title.textContent = pl.name;
      const src = document.createElement("div");
      src.className = "pl-src";
      src.textContent = pl.type === "demo" ? "Lista integrada de prueba" : pl.source;
      item.appendChild(title);
      item.appendChild(src);
      item.onclick = function () {
        state.activePlaylistId = pl.id;
        saveState();
        switchTab("all");
        loadActivePlaylist();
      };
      row.appendChild(item);

      if (pl.type !== "demo") {
        const del = document.createElement("button");
        del.className = "pl-del focusable";
        del.dataset.zone = "playlists";
        del.textContent = "Eliminar";
        del.onclick = function () {
          const wasActive = state.activePlaylistId === pl.id;
          state.playlists = state.playlists.filter(function (x) { return x.id !== pl.id; });
          if (wasActive) {
            state.activePlaylistId = state.playlists[0].id;
            loadActivePlaylist();
          }
          saveState();
          renderPlaylists();
          showToast("Lista eliminada");
        };
        row.appendChild(del);
      }

      playlistList.appendChild(row);
    });
  }

  function switchTab(tab) {
    activeTab = tab;
    document.querySelectorAll(".rail-btn").forEach(function (b) {
      b.classList.toggle("active", b.dataset.action === "tab-" + tab);
    });

    if (tab === "playlists") {
      viewChannels.classList.add("hidden");
      viewPlaylists.classList.remove("hidden");
      renderPlaylists();
    } else {
      viewPlaylists.classList.add("hidden");
      viewChannels.classList.remove("hidden");
      rebuildFiltered();
      renderChannelGrid();
    }
  }

  function openPlayer(ch) {
    playingChannel = ch;
    state.recents = [ch.url].concat(state.recents.filter(function (u) { return u !== ch.url; })).slice(0, 30);
    saveState();

    document.body.classList.add("playing-mode");
    hudChannelName.textContent = ch.name;
    hudChannelGroup.textContent = ch.group;
    hudEngineBadge.textContent = window.LumenPlayer.engineName();
    hudAspectBadge.textContent = window.LumenPlayer.currentAspectLabel();
    hudError.classList.add("hidden");
    hudLoader.classList.remove("hidden");
    btnPlayPause.textContent = "⏸ Pausa";

    showHud(true);
    window.LumenPlayer.play(ch);
  }

  function closePlayer() {
    window.LumenPlayer.stop();
    playingChannel = null;
    clearTimeout(hudTimer);
    hudVisible = false;
    playerHud.classList.add("hidden");
    document.body.classList.remove("playing-mode");
    rebuildFiltered();
    renderChannelGrid();
    const firstCard = channelGrid.querySelector(".ch-card") || document.querySelector(".rail-btn.active");
    setFocus(firstCard);
  }

  function showHud(autoHide) {
    hudVisible = true;
    playerHud.classList.remove("hidden");
    setFocus(btnPlayPause);
    clearTimeout(hudTimer);
    if (autoHide) {
      hudTimer = setTimeout(function () {
        if (playingChannel && hudError.classList.contains("hidden")) {
          hudVisible = false;
          playerHud.classList.add("hidden");
        }
      }, 4500);
    }
  }

  function playRelative(delta) {
    const list = filteredChannels.length ? filteredChannels : allChannels;
    if (!list.length) return;
    const idx = playingChannel ? list.findIndex(function (c) { return c.id === playingChannel.id; }) : -1;
    const nextIdx = idx < 0 ? 0 : ((idx + delta) % list.length + list.length) % list.length;
    openPlayer(list[nextIdx]);
  }

  function toggleCurrentFavorite() {
    if (!playingChannel) return;
    const exists = state.favorites.indexOf(playingChannel.url) >= 0;
    if (exists) {
      state.favorites = state.favorites.filter(function (u) { return u !== playingChannel.url; });
      showToast("Eliminado de favoritos");
    } else {
      state.favorites.push(playingChannel.url);
      showToast("Guardado en favoritos ★");
    }
    saveState();
  }

  // Spatial D-Pad navigation helper
  function moveSpatial(dir) {
    const focusables = Array.from(document.querySelectorAll(".focusable")).filter(function (el) {
      return el.offsetParent !== null && !el.closest(".hidden");
    });
    if (!focusables.length) return;
    if (!focusedEl || focusables.indexOf(focusedEl) < 0) {
      setFocus(focusables[0]);
      return;
    }

    const cur = focusedEl.getBoundingClientRect();
    const cx = cur.left + cur.width / 2;
    const cy = cur.top + cur.height / 2;

    let best = null;
    let bestScore = Infinity;

    for (let i = 0; i < focusables.length; i++) {
      const cand = focusables[i];
      if (cand === focusedEl) continue;
      const r = cand.getBoundingClientRect();
      const tx = r.left + r.width / 2;
      const ty = r.top + r.height / 2;
      const dx = tx - cx;
      const dy = ty - cy;

      if (dir === "left" && dx >= -10) continue;
      if (dir === "right" && dx <= 10) continue;
      if (dir === "up" && dy >= -10) continue;
      if (dir === "down" && dy <= 10) continue;

      const primary = (dir === "left" || dir === "right") ? Math.abs(dx) : Math.abs(dy);
      const secondary = (dir === "left" || dir === "right") ? Math.abs(dy) : Math.abs(dx);
      const score = primary + secondary * 2.4;

      if (score < bestScore) {
        bestScore = score;
        best = cand;
      }
    }

    if (best) setFocus(best);
  }

  // Samsung TV Remote & Keyboard Handler
  document.addEventListener("keydown", function (e) {
    const code = e.keyCode;
    const inInput = document.activeElement && document.activeElement.tagName === "INPUT";

    // Player mode keys
    if (playingChannel) {
      if (code === 10009 || code === 27) { // Return / Esc
        e.preventDefault();
        if (hudVisible && hudError.classList.contains("hidden")) {
          hudVisible = false;
          playerHud.classList.add("hidden");
        } else {
          closePlayer();
        }
        return;
      }
      if (code === 427 || (!hudVisible && code === 38)) { // CH+ or Up
        e.preventDefault();
        playRelative(1);
        return;
      }
      if (code === 428 || (!hudVisible && code === 40)) { // CH- or Down
        e.preventDefault();
        playRelative(-1);
        return;
      }
      if (code === 10252 || code === 415 || code === 19 || code === 32) { // Play/Pause / Space
        e.preventDefault();
        const paused = window.LumenPlayer.togglePause();
        btnPlayPause.textContent = paused ? "▶ Reanudar" : "⏸ Pausa";
        showHud(!paused);
        return;
      }
      if (code === 413) { // Stop
        e.preventDefault();
        closePlayer();
        return;
      }
      if (code === 403) { // Red: Favorite
        e.preventDefault();
        toggleCurrentFavorite();
        return;
      }
      if (code === 404) { // Green: Audio
        e.preventDefault();
        showToast(window.LumenPlayer.cycleAudioTrack());
        return;
      }
      if (code === 405) { // Yellow: Subtitles
        e.preventDefault();
        showToast(window.LumenPlayer.cycleSubtitleTrack());
        return;
      }
      if (code === 406) { // Blue: Aspect
        e.preventDefault();
        const lbl = window.LumenPlayer.cycleAspect();
        hudAspectBadge.textContent = lbl;
        showToast("Aspecto: " + lbl);
        return;
      }
      if (code === 13) { // Enter/OK
        e.preventDefault();
        if (!hudVisible) {
          showHud(true);
        } else if (focusedEl) {
          focusedEl.click();
        }
        return;
      }
      if (hudVisible) {
        if (code === 37) { e.preventDefault(); moveSpatial("left"); showHud(true); }
        else if (code === 39) { e.preventDefault(); moveSpatial("right"); showHud(true); }
        else if (code === 38) { e.preventDefault(); moveSpatial("up"); showHud(true); }
        else if (code === 40) { e.preventDefault(); moveSpatial("down"); showHud(true); }
      }
      return;
    }

    // Guide mode keys
    if (code === 10009 || code === 27) { // Return / Esc
      e.preventDefault();
      if (inInput) {
        document.activeElement.blur();
        return;
      }
      if (activeTab !== "all") {
        switchTab("all");
        setFocus(document.querySelector('.rail-btn[data-action="tab-all"]'));
      } else if (window.tizen && window.tizen.application) {
        try { window.tizen.application.getCurrentApplication().exit(); } catch (_) {}
      }
      return;
    }

    if (inInput && (code === 37 || code === 39)) {
      return; // allow cursor movement inside text inputs
    }

    if (code === 37) { e.preventDefault(); moveSpatial("left"); }
    else if (code === 39) { e.preventDefault(); moveSpatial("right"); }
    else if (code === 38) { e.preventDefault(); moveSpatial("up"); }
    else if (code === 40) { e.preventDefault(); moveSpatial("down"); }
    else if (code === 13 && focusedEl && focusedEl.tagName !== "INPUT") {
      e.preventDefault();
      focusedEl.click();
    }
  });

  // Wire UI buttons
  document.querySelectorAll(".rail-btn").forEach(function (btn) {
    btn.onclick = function () {
      const action = btn.dataset.action;
      if (action === "tab-all") switchTab("all");
      else if (action === "tab-favorites") switchTab("favorites");
      else if (action === "tab-recents") switchTab("recents");
      else if (action === "tab-playlists") switchTab("playlists");
      else if (action === "reload") loadActivePlaylist();
    };
  });

  searchInput.addEventListener("input", function () {
    searchQuery = searchInput.value;
    rebuildFiltered();
    renderChannelGrid();
  });

  btnAddUrl.onclick = function () {
    const url = plUrlInput.value.trim();
    if (!url.startsWith("http://") && !url.startsWith("https://")) {
      showToast("La URL debe empezar por http:// o https://");
      return;
    }
    let name = plNameInput.value.trim();
    if (!name) {
      try { name = new URL(url).hostname; } catch (_) { name = "Lista IPTV"; }
    }
    const id = "url-" + Date.now();
    state.playlists.push({ id: id, name: name, type: "url", source: url });
    state.activePlaylistId = id;
    saveState();
    plNameInput.value = "";
    plUrlInput.value = "";
    switchTab("all");
    loadActivePlaylist();
  };

  // Player HUD buttons
  document.getElementById("btn-prev").onclick = function () { playRelative(-1); };
  document.getElementById("btn-next").onclick = function () { playRelative(1); };
  btnPlayPause.onclick = function () {
    const paused = window.LumenPlayer.togglePause();
    btnPlayPause.textContent = paused ? "▶ Reanudar" : "⏸ Pausa";
    showHud(!paused);
  };
  document.getElementById("btn-fav").onclick = function () { toggleCurrentFavorite(); showHud(true); };
  document.getElementById("btn-audio").onclick = function () { showToast(window.LumenPlayer.cycleAudioTrack()); showHud(true); };
  document.getElementById("btn-subs").onclick = function () { showToast(window.LumenPlayer.cycleSubtitleTrack()); showHud(true); };
  document.getElementById("btn-aspect").onclick = function () {
    const lbl = window.LumenPlayer.cycleAspect();
    hudAspectBadge.textContent = lbl;
    showToast("Aspecto: " + lbl);
    showHud(true);
  };
  document.getElementById("btn-back-guide").onclick = function () { closePlayer(); };
  document.getElementById("btn-retry").onclick = function () { if (playingChannel) openPlayer(playingChannel); };
  document.getElementById("btn-err-next").onclick = function () { playRelative(1); };

  // Initialize player & boot app
  registerSamsungRemoteKeys();
  window.LumenPlayer.init({
    onBuffering: function (loading, text) {
      if (loading) {
        hudLoaderText.textContent = text || "Cargando...";
        hudLoader.classList.remove("hidden");
      } else {
        hudLoader.classList.add("hidden");
      }
    },
    onPlaying: function () {
      hudLoader.classList.add("hidden");
      hudError.classList.add("hidden");
      btnPlayPause.textContent = "⏸ Pausa";
    },
    onError: function (msg) {
      hudLoader.classList.add("hidden");
      hudErrorText.textContent = msg || "Error de reproducción";
      hudError.classList.remove("hidden");
      showHud(false);
      setFocus(document.getElementById("btn-retry"));
    }
  });

  loadActivePlaylist();
  setFocus(document.querySelector(".rail-btn.active"));
})();
