package com.lumeniptv.app.auto

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.lumeniptv.app.data.AppStorage
import com.lumeniptv.app.data.Channel
import com.lumeniptv.app.data.M3uParser
import com.lumeniptv.app.data.PersistedState
import com.lumeniptv.app.data.PlaylistType
import com.lumeniptv.app.data.SavedPlaylist
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared playlist/favorites/recents repository for Android Auto screens.
 * Uses the exact same persisted JSON storage as the phone & Android TV UI.
 */
class CarRepository(context: Context) {

    private val storage = AppStorage(context.applicationContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val loadGeneration = AtomicInteger(0)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Volatile
    var persisted: PersistedState = storage.loadState()
        private set

    @Volatile
    var allChannels: List<Channel> = emptyList()
        private set

    @Volatile
    var categories: List<Pair<String, Int>> = emptyList()
        private set

    @Volatile
    var isLoading: Boolean = false
        private set

    @Volatile
    var errorMessage: String? = null
        private set

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        mainHandler.post {
            listeners.forEach { it() }
        }
    }

    fun activePlaylist(): SavedPlaylist? {
        return persisted.playlists.find { it.id == persisted.activePlaylistId }
            ?: persisted.playlists.firstOrNull()
    }

    fun favoriteChannels(): List<Channel> {
        val favs = persisted.favorites
        return allChannels.filter { it.url in favs }
    }

    fun recentChannels(): List<Channel> {
        val byUrl = allChannels.associateBy { it.url }
        return persisted.recents.mapNotNull { byUrl[it] }
    }

    fun channelsInCategory(category: String): List<Channel> {
        return allChannels.filter { it.group == category }
    }

    fun isFavorite(url: String): Boolean = url in persisted.favorites

    fun toggleFavorite(url: String): Boolean {
        val added = url !in persisted.favorites
        val updatedFavs = if (added) persisted.favorites + url else persisted.favorites - url
        persisted = persisted.copy(favorites = updatedFavs)
        executor.execute { storage.saveState(persisted) }
        notifyListeners()
        return added
    }

    fun recordRecent(url: String) {
        val updated = (listOf(url) + persisted.recents.filterNot { it == url }).take(30)
        persisted = persisted.copy(recents = updated)
        executor.execute { storage.saveState(persisted) }
        notifyListeners()
    }

    fun reloadActivePlaylist() {
        persisted = storage.loadState()
        val pl = activePlaylist() ?: return
        loadPlaylist(pl.id)
    }

    fun loadPlaylist(playlistId: String) {
        val playlist = persisted.playlists.find { it.id == playlistId } ?: return
        if (persisted.activePlaylistId != playlistId) {
            persisted = persisted.copy(activePlaylistId = playlistId)
            executor.execute { storage.saveState(persisted) }
        }

        val gen = loadGeneration.incrementAndGet()
        isLoading = true
        errorMessage = null
        notifyListeners()

        executor.execute {
            val result = runCatching {
                val raw = when (playlist.type) {
                    PlaylistType.DEMO -> M3uParser.demoSampleM3u()
                    PlaylistType.LOCAL_FILE -> storage.readLocalPlaylistContent(playlist.source)
                    PlaylistType.URL -> {
                        val req = Request.Builder()
                            .url(playlist.source)
                            .header("User-Agent", "LumenIPTV-AndroidAuto/1.5")
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code}")
                            resp.body?.string() ?: error("Respuesta vacía")
                        }
                    }
                }
                val parsed = M3uParser.parse(raw)
                if (parsed.isEmpty()) error("La lista no contiene canales M3U válidos.")
                parsed
            }

            if (loadGeneration.get() != gen) return@execute

            result.onSuccess { channels ->
                allChannels = channels
                categories = channels.groupingBy { it.group }.eachCount()
                    .toSortedMap()
                    .map { it.key to it.value }
                isLoading = false
                errorMessage = null
            }.onFailure { err ->
                allChannels = emptyList()
                categories = emptyList()
                isLoading = false
                errorMessage = err.message ?: "Error al cargar la lista IPTV"
            }
            notifyListeners()
        }
    }

    fun shutdown() {
        listeners.clear()
        executor.shutdownNow()
    }

    companion object {
        /**
         * Safely slices any channel/category list for Android Auto's strict ItemList limits.
         * Leaves up to 2 slots for Previous/Next page rows when pagination is needed.
         */
        fun <T> paginateForCar(
            items: List<T>,
            page: Int,
            carLimit: Int
        ): CarPage<T> {
            val maxItems = carLimit.coerceAtLeast(6)
            if (items.size <= maxItems) {
                return CarPage(
                    slice = items,
                    startIndex = 0,
                    page = 0,
                    hasPrev = false,
                    hasNext = false
                )
            }
            val perPage = (maxItems - 2).coerceAtLeast(4)
            val totalPages = ((items.size - 1) / perPage) + 1
            val safePage = page.coerceIn(0, totalPages - 1)
            val start = safePage * perPage
            val end = (start + perPage).coerceAtMost(items.size)
            return CarPage(
                slice = items.subList(start, end),
                startIndex = start,
                page = safePage,
                hasPrev = safePage > 0,
                hasNext = end < items.size
            )
        }
    }
}

data class CarPage<T>(
    val slice: List<T>,
    val startIndex: Int,
    val page: Int,
    val hasPrev: Boolean,
    val hasNext: Boolean
)
