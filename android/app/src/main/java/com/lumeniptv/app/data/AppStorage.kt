package com.lumeniptv.app.data

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class AppStorage(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val stateFile: File
        get() = File(context.filesDir, "lumen_iptv_state.json")

    private val playlistsDir: File
        get() = File(context.filesDir, "playlists").apply { mkdirs() }

    fun loadState(): PersistedState {
        return runCatching {
            if (stateFile.exists()) {
                val parsed = json.decodeFromString<PersistedState>(stateFile.readText())
                if (parsed.playlists.isEmpty()) PersistedState() else parsed
            } else {
                PersistedState()
            }
        }.getOrElse { PersistedState() }
    }

    fun saveState(state: PersistedState) {
        runCatching {
            val encoded = json.encodeToString(state)
            val tmp = File(context.filesDir, "lumen_iptv_state.json.tmp")
            tmp.writeText(encoded)
            if (!tmp.renameTo(stateFile)) {
                stateFile.writeText(encoded)
                tmp.delete()
            }
        }
    }

    fun saveLocalPlaylistContent(id: String, rawContent: String): String {
        val file = File(playlistsDir, "$id.m3u8")
        file.writeText(rawContent)
        return file.absolutePath
    }

    fun readLocalPlaylistContent(path: String): String {
        return File(path).readText()
    }

    fun deleteLocalPlaylistFile(path: String) {
        runCatching { File(path).delete() }
    }
}
