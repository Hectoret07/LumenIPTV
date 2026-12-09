package com.lumeniptv.app.cast

import android.content.Context
import android.net.Uri
import androidx.mediarouter.media.MediaControlIntent
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.common.images.WebImage
import com.lumeniptv.app.data.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class CastDeviceItem(
    val id: String,
    val name: String,
    val description: String?,
    val isSelected: Boolean
)

data class CastUiState(
    val isCastFrameworkAvailable: Boolean = false,
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val connectedDeviceName: String? = null,
    val isRemotePlaying: Boolean = false,
    val availableDevices: List<CastDeviceItem> = emptyList(),
    val statusMessage: String? = null
)

class CastController(context: Context) {
    private val appContext = context.applicationContext
    private val _uiState = MutableStateFlow(CastUiState())
    val uiState: StateFlow<CastUiState> = _uiState.asStateFlow()

    private var castContext: CastContext? = null
    private var mediaRouter: MediaRouter? = null
    private var routeSelector: MediaRouteSelector? = null
    private var pendingChannel: Channel? = null
    private var pendingIsLive: Boolean = true
    private var isStarted = false

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            _uiState.value = _uiState.value.copy(
                isConnecting = true,
                statusMessage = "Conectando con ${session.castDevice?.friendlyName ?: "TV"}..."
            )
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            val deviceName = session.castDevice?.friendlyName ?: "TV"
            _uiState.value = _uiState.value.copy(
                isConnected = true,
                isConnecting = false,
                connectedDeviceName = deviceName,
                statusMessage = "Conectado a $deviceName"
            )
            refreshRoutes()
            pendingChannel?.let { ch ->
                loadChannelOnRemote(session, ch, pendingIsLive)
            }
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            _uiState.value = _uiState.value.copy(
                isConnected = false,
                isConnecting = false,
                connectedDeviceName = null,
                statusMessage = "No se pudo conectar con la TV (código $error)."
            )
            refreshRoutes()
        }

        override fun onSessionEnding(session: CastSession) {}

        override fun onSessionEnded(session: CastSession, error: Int) {
            _uiState.value = _uiState.value.copy(
                isConnected = false,
                isConnecting = false,
                isRemotePlaying = false,
                connectedDeviceName = null,
                statusMessage = null
            )
            refreshRoutes()
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {
            _uiState.value = _uiState.value.copy(isConnecting = true)
        }

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            val deviceName = session.castDevice?.friendlyName ?: "TV"
            _uiState.value = _uiState.value.copy(
                isConnected = true,
                isConnecting = false,
                connectedDeviceName = deviceName,
                statusMessage = "Reconectado a $deviceName"
            )
            refreshRoutes()
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            _uiState.value = _uiState.value.copy(isConnecting = false, isConnected = false)
        }

        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
            refreshRoutes()
        }

        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) {
            refreshRoutes()
        }

        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) {
            refreshRoutes()
        }

        override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) {
            refreshRoutes()
        }

        override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) {
            refreshRoutes()
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true

        val ctx = runCatching { CastContext.getSharedInstance(appContext) }.getOrNull()
        castContext = ctx
        if (ctx == null) {
            _uiState.value = _uiState.value.copy(
                isCastFrameworkAvailable = false,
                statusMessage = "Google Cast no disponible en este dispositivo. Puedes usar Miracast o una app externa."
            )
            return
        }

        val selector = ctx.mergedSelector ?: MediaRouteSelector.Builder()
            .addControlCategory(
                CastMediaControlIntent.categoryForCast(
                    CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
                )
            )
            .addControlCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK)
            .build()
        routeSelector = selector

        val router = MediaRouter.getInstance(appContext)
        mediaRouter = router

        runCatching {
            ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
            router.addCallback(
                selector,
                routerCallback,
                MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN
            )
        }

        val activeSession = ctx.sessionManager.currentCastSession
        _uiState.value = _uiState.value.copy(
            isCastFrameworkAvailable = true,
            isConnected = activeSession?.isConnected == true,
            connectedDeviceName = activeSession?.castDevice?.friendlyName,
            isRemotePlaying = activeSession?.remoteMediaClient?.isPlaying == true
        )
        refreshRoutes()
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        runCatching {
            mediaRouter?.removeCallback(routerCallback)
            castContext?.sessionManager?.removeSessionManagerListener(
                sessionListener,
                CastSession::class.java
            )
        }
    }

    fun refreshRoutes() {
        val router = mediaRouter ?: return
        val selector = routeSelector ?: return
        val selectedRoute = router.selectedRoute
        val devices = router.routes
            .filter { route ->
                !route.isDefault &&
                    route.isEnabled &&
                    route.matchesSelector(selector)
            }
            .map { route ->
                CastDeviceItem(
                    id = route.id,
                    name = route.name,
                    description = route.description?.takeIf { it.isNotBlank() },
                    isSelected = route.id == selectedRoute.id
                )
            }
        _uiState.value = _uiState.value.copy(availableDevices = devices)
    }

    fun selectDevice(deviceId: String, channel: Channel, isLive: Boolean) {
        pendingChannel = channel
        pendingIsLive = isLive
        val router = mediaRouter ?: return
        val target = router.routes.firstOrNull { it.id == deviceId } ?: return
        _uiState.value = _uiState.value.copy(
            isConnecting = true,
            statusMessage = "Conectando con ${target.name}..."
        )
        router.selectRoute(target)
    }

    fun castChannel(channel: Channel, isLive: Boolean) {
        pendingChannel = channel
        pendingIsLive = isLive
        val session = castContext?.sessionManager?.currentCastSession ?: return
        if (session.isConnected) {
            loadChannelOnRemote(session, channel, isLive)
        }
    }

    fun toggleRemotePlayPause() {
        val remote = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return
        if (remote.isPlaying) {
            remote.pause()
            _uiState.value = _uiState.value.copy(isRemotePlaying = false)
        } else {
            remote.play()
            _uiState.value = _uiState.value.copy(isRemotePlaying = true)
        }
    }

    fun disconnect() {
        runCatching {
            castContext?.sessionManager?.endCurrentSession(true)
            mediaRouter?.let { router ->
                router.selectRoute(router.defaultRoute)
            }
        }
        _uiState.value = _uiState.value.copy(
            isConnected = false,
            isConnecting = false,
            isRemotePlaying = false,
            connectedDeviceName = null,
            statusMessage = null
        )
        refreshRoutes()
    }

    private fun loadChannelOnRemote(session: CastSession, channel: Channel, isLive: Boolean) {
        val remote = session.remoteMediaClient ?: return
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_GENERIC).apply {
            putString(MediaMetadata.KEY_TITLE, channel.name)
            putString(MediaMetadata.KEY_SUBTITLE, channel.group)
            channel.logo?.takeIf { it.startsWith("http") }?.let { logoUrl ->
                addImage(WebImage(Uri.parse(logoUrl)))
            }
        }

        val contentType = guessCastMimeType(channel.url)
        val streamType = if (isLive) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED

        val mediaInfo = MediaInfo.Builder(channel.url)
            .setStreamType(streamType)
            .setContentType(contentType)
            .setMetadata(metadata)
            .build()

        val loadRequest = MediaLoadRequestData.Builder()
            .setMediaInfo(mediaInfo)
            .setAutoplay(true)
            .build()

        remote.load(loadRequest)
        _uiState.value = _uiState.value.copy(
            isRemotePlaying = true,
            statusMessage = "Transmitiendo ${channel.name} en ${session.castDevice?.friendlyName ?: "TV"}"
        )
    }

    private fun guessCastMimeType(url: String): String {
        val lower = url.lowercase(Locale.ROOT)
        return when {
            lower.contains(".m3u8") || lower.contains("m3u8") -> "application/x-mpegurl"
            lower.contains(".mpd") -> "application/dash+xml"
            lower.contains(".mp4") -> "video/mp4"
            lower.contains(".webm") -> "video/webm"
            lower.contains(".mkv") -> "video/x-matroska"
            lower.contains(".ts") -> "video/mp2t"
            else -> "application/x-mpegurl"
        }
    }
}
