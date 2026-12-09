package com.lumeniptv.app.data

import kotlinx.serialization.Serializable

@Serializable
data class Channel(
    val id: String,
    val name: String,
    val url: String,
    val group: String = "Sin categoría",
    val logo: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null
) {
    fun initials(): String {
        val words = name.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        return when {
            words.isEmpty() -> "TV"
            words.size == 1 -> words[0].take(2).uppercase()
            else -> "${words[0].first()}${words[1].first()}".uppercase()
        }
    }

    fun sourceHost(): String? {
        return runCatching { java.net.URI(url).host }.getOrNull()
    }
}

@Serializable
enum class PlaylistType {
    DEMO,
    URL,
    LOCAL_FILE
}

@Serializable
data class SavedPlaylist(
    val id: String,
    val name: String,
    val type: PlaylistType,
    val source: String = ""
)

@Serializable
enum class AspectRatioMode(val label: String, val shortLabel: String) {
    AUTO("Automático (Ajustar)", "Auto"),
    ZOOM("Zoom (Recortar)", "Zoom"),
    STRETCH("Rellenar (Estirar)", "Estirar"),
    RATIO_16_9("16:9", "16:9"),
    RATIO_4_3("4:3", "4:3");

    fun next(): AspectRatioMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

@Serializable
data class PersistedState(
    val playlists: List<SavedPlaylist> = listOf(
        SavedPlaylist(
            id = "builtin-demo",
            name = "Canales de Prueba (Demo)",
            type = PlaylistType.DEMO
        )
    ),
    val activePlaylistId: String? = "builtin-demo",
    val favorites: Set<String> = emptySet(),
    val recents: List<String> = emptyList(),
    val aspectRatio: AspectRatioMode = AspectRatioMode.AUTO,
    val bufferMs: Int = 2500
)

enum class NavTab(val label: String) {
    ALL("Canales"),
    FAVORITES("Favoritos"),
    RECENTS("Recientes")
}
