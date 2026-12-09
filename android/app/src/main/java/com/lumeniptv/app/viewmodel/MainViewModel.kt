package com.lumeniptv.app.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lumeniptv.app.data.AppStorage
import com.lumeniptv.app.data.AspectRatioMode
import com.lumeniptv.app.data.Channel
import com.lumeniptv.app.data.M3uParser
import com.lumeniptv.app.data.NavTab
import com.lumeniptv.app.data.PersistedState
import com.lumeniptv.app.data.PlaylistType
import com.lumeniptv.app.data.SavedPlaylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

data class MainUiState(
    val persisted: PersistedState = PersistedState(),
    val allChannels: List<Channel> = emptyList(),
    val categories: List<Pair<String, Int>> = emptyList(),
    val filteredChannels: List<Channel> = emptyList(),
    val selectedTab: NavTab = NavTab.ALL,
    val selectedCategory: String? = null,
    val searchQuery: String = "",
    val activeChannel: Channel? = null,
    val isLoadingPlaylist: Boolean = false,
    val playlistError: String? = null,
    val statusMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val storage = AppStorage(application)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _uiState = MutableStateFlow(MainUiState(persisted = storage.loadState()))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    private var loadJob: Job? = null

    init {
        val activeId = _uiState.value.persisted.activePlaylistId
            ?: _uiState.value.persisted.playlists.firstOrNull()?.id
        if (activeId != null) {
            loadPlaylist(activeId)
        }
    }

    fun loadPlaylist(playlistId: String) {
        val playlist = _uiState.value.persisted.playlists.find { it.id == playlistId } ?: return
        loadJob?.cancel()
        updatePersisted { it.copy(activePlaylistId = playlistId) }
        _uiState.update {
            it.copy(
                selectedCategory = null,
                playlistError = null,
                isLoadingPlaylist = playlist.type != PlaylistType.DEMO
            )
        }

        loadJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = when (playlist.type) {
                        PlaylistType.DEMO -> M3uParser.demoSampleM3u()
                        PlaylistType.LOCAL_FILE -> storage.readLocalPlaylistContent(playlist.source)
                        PlaylistType.URL -> fetchRemotePlaylist(playlist.source)
                    }
                    val parsed = M3uParser.parse(raw)
                    if (parsed.isEmpty()) {
                        error("La lista no contiene canales M3U válidos.")
                    }
                    parsed
                }
            }

            result.onSuccess { channels ->
                val counts = channels.groupingBy { it.group }.eachCount()
                    .toSortedMap()
                    .map { it.key to it.value }
                _uiState.update { state ->
                    val next = state.copy(
                        allChannels = channels,
                        categories = counts,
                        isLoadingPlaylist = false,
                        playlistError = null,
                        statusMessage = "${channels.size} canales cargados"
                    )
                    next.copy(filteredChannels = computeFiltered(next))
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        allChannels = emptyList(),
                        categories = emptyList(),
                        filteredChannels = emptyList(),
                        isLoadingPlaylist = false,
                        playlistError = err.message ?: "Error al cargar la lista IPTV."
                    )
                }
            }
        }
    }

    fun addUrlPlaylist(nameInput: String, urlInput: String) {
        val url = urlInput.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val name = nameInput.trim().ifEmpty {
            runCatching { URI(url).host }.getOrNull() ?: "Lista IPTV"
        }
        val id = "url-${System.currentTimeMillis()}"
        val entry = SavedPlaylist(id = id, name = name, type = PlaylistType.URL, source = url)
        updatePersisted { it.copy(playlists = it.playlists + entry, activePlaylistId = id) }
        loadPlaylist(id)
    }

    fun importLocalM3u(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPlaylist = true, playlistError = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val content = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                        it.readText()
                    } ?: error("No se pudo leer el archivo seleccionado.")
                    val displayName = resolveFileName(uri)
                        .removeSuffix(".m3u8")
                        .removeSuffix(".m3u")
                        .ifBlank { "Lista local" }
                    val id = "file-${System.currentTimeMillis()}"
                    val savedPath = storage.saveLocalPlaylistContent(id, content)
                    SavedPlaylist(
                        id = id,
                        name = displayName,
                        type = PlaylistType.LOCAL_FILE,
                        source = savedPath
                    )
                }
            }

            result.onSuccess { entry ->
                updatePersisted { it.copy(playlists = it.playlists + entry, activePlaylistId = entry.id) }
                loadPlaylist(entry.id)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingPlaylist = false,
                        playlistError = err.message ?: "No se pudo importar el archivo M3U."
                    )
                }
            }
        }
    }

    fun addRawM3uContent(nameInput: String, rawContent: String) {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) return
        val name = nameInput.trim().removeSuffix(".m3u8").removeSuffix(".m3u").ifBlank { "Lista TV" }
        viewModelScope.launch {
            val entry = withContext(Dispatchers.IO) {
                val id = "file-${System.currentTimeMillis()}"
                val savedPath = storage.saveLocalPlaylistContent(id, trimmed)
                SavedPlaylist(
                    id = id,
                    name = name,
                    type = PlaylistType.LOCAL_FILE,
                    source = savedPath
                )
            }
            updatePersisted { it.copy(playlists = it.playlists + entry, activePlaylistId = entry.id) }
            loadPlaylist(entry.id)
        }
    }

    fun deletePlaylist(id: String) {
        val target = _uiState.value.persisted.playlists.find { it.id == id } ?: return
        if (target.type == PlaylistType.DEMO) return
        val wasActive = _uiState.value.persisted.activePlaylistId == id
        if (target.type == PlaylistType.LOCAL_FILE) {
            storage.deleteLocalPlaylistFile(target.source)
        }
        val remaining = _uiState.value.persisted.playlists.filterNot { it.id == id }
        val nextActive = if (wasActive) {
            remaining.firstOrNull()?.id
        } else {
            _uiState.value.persisted.activePlaylistId
        }
        updatePersisted { it.copy(playlists = remaining, activePlaylistId = nextActive) }
        if (wasActive && nextActive != null) {
            loadPlaylist(nextActive)
        }
    }

    fun selectTab(tab: NavTab) {
        _uiState.update { state ->
            val next = state.copy(selectedTab = tab)
            next.copy(filteredChannels = computeFiltered(next))
        }
    }

    fun selectCategory(category: String?) {
        _uiState.update { state ->
            val next = state.copy(selectedCategory = category)
            next.copy(filteredChannels = computeFiltered(next))
        }
    }

    fun updateSearch(query: String) {
        _uiState.update { state ->
            val next = state.copy(searchQuery = query)
            next.copy(filteredChannels = computeFiltered(next))
        }
    }

    fun playChannel(channel: Channel) {
        updatePersisted { p ->
            val updatedRecents = (listOf(channel.url) + p.recents.filterNot { it == channel.url }).take(30)
            p.copy(recents = updatedRecents)
        }
        _uiState.update { state ->
            val next = state.copy(activeChannel = channel)
            if (next.selectedTab == NavTab.RECENTS) {
                next.copy(filteredChannels = computeFiltered(next))
            } else {
                next
            }
        }
    }

    fun closePlayer() {
        _uiState.update { it.copy(activeChannel = null) }
    }

    fun playRelativeChannel(delta: Int) {
        val state = _uiState.value
        val list = state.filteredChannels.ifEmpty { state.allChannels }
        if (list.isEmpty()) return
        val curIdx = state.activeChannel?.let { cur -> list.indexOfFirst { it.id == cur.id } } ?: -1
        val nextIdx = if (curIdx < 0) 0 else ((curIdx + delta) % list.size + list.size) % list.size
        playChannel(list[nextIdx])
    }

    fun toggleFavorite(channelUrl: String) {
        val isFav = channelUrl in _uiState.value.persisted.favorites
        updatePersisted { p ->
            val updated = if (isFav) p.favorites - channelUrl else p.favorites + channelUrl
            p.copy(favorites = updated)
        }
        _uiState.update { state ->
            val next = state.copy(
                statusMessage = if (isFav) "Eliminado de favoritos" else "Guardado en favoritos"
            )
            if (next.selectedTab == NavTab.FAVORITES) {
                next.copy(filteredChannels = computeFiltered(next))
            } else {
                next
            }
        }
    }

    fun setAspectRatio(mode: AspectRatioMode) {
        updatePersisted { it.copy(aspectRatio = mode) }
    }

    fun setBufferMs(ms: Int) {
        updatePersisted { it.copy(bufferMs = ms) }
    }

    fun showMessage(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun updatePersisted(transform: (PersistedState) -> PersistedState) {
        val updated = transform(_uiState.value.persisted)
        _uiState.update { it.copy(persisted = updated) }
        viewModelScope.launch(Dispatchers.IO) {
            storage.saveState(updated)
        }
    }

    private fun computeFiltered(state: MainUiState): List<Channel> {
        val query = state.searchQuery.trim().lowercase()
        val cat = state.selectedCategory
        val base = when (state.selectedTab) {
            NavTab.ALL -> state.allChannels
            NavTab.FAVORITES -> state.allChannels.filter { it.url in state.persisted.favorites }
            NavTab.RECENTS -> state.persisted.recents.mapNotNull { url ->
                state.allChannels.firstOrNull { it.url == url }
            }
        }
        return base.filter { ch ->
            (cat == null || ch.group == cat) &&
                (query.isEmpty() ||
                    ch.name.lowercase().contains(query) ||
                    ch.group.lowercase().contains(query))
        }
    }

    private fun fetchRemotePlaylist(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "LumenIPTV-Android/1.0")
            .build()
        httpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("El servidor respondió HTTP ${resp.code}")
            }
            return resp.body?.string() ?: error("Respuesta vacía del servidor")
        }
    }

    private fun resolveFileName(uri: Uri): String {
        val ctx = getApplication<Application>()
        ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx) ?: "Lista local"
            }
        }
        return uri.lastPathSegment ?: "Lista local"
    }
}
