package com.lumeniptv.app.cast

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.mediarouter.media.MediaControlIntent
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.HlsSegmentFormat
import com.google.android.gms.cast.HlsVideoSegmentFormat
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import com.lumeniptv.app.data.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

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
    val isRemoteBuffering: Boolean = false,
    val availableDevices: List<CastDeviceItem> = emptyList(),
    val statusMessage: String? = null
)

class CastController(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val localProxy = LocalCastProxy()

    private val _uiState = MutableStateFlow(CastUiState())
    val uiState: StateFlow<CastUiState> = _uiState.asStateFlow()

    private var castContext: CastContext? = null
    private var mediaRouter: MediaRouter? = null
    private var routeSelector: MediaRouteSelector? = null
    private var pendingChannel: Channel? = null
    private var pendingIsLive: Boolean = true
    private var attachedRemoteClient: RemoteMediaClient? = null
    private var isStarted = false

    private val remoteCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val remote = attachedRemoteClient ?: return
            val status = remote.mediaStatus ?: return
            val state = status.playerState
            val idleReason = status.idleReason

            val msg = when (state) {
                MediaStatus.PLAYER_STATE_PLAYING -> "Reproduciendo en la TV"
                MediaStatus.PLAYER_STATE_BUFFERING -> "Cargando stream en la TV..."
                MediaStatus.PLAYER_STATE_PAUSED -> "En pausa en la TV"
                MediaStatus.PLAYER_STATE_IDLE -> when (idleReason) {
                    MediaStatus.IDLE_REASON_ERROR ->
                        "La TV no pudo decodificar este stream (error ${status.customData ?: "de formato/red"}). Prueba otro enlace o reenviar."
                    MediaStatus.IDLE_REASON_FINISHED -> "Emisión finalizada en la TV"
                    else -> _uiState.value.statusMessage
                }
                else -> _uiState.value.statusMessage
            }

            _uiState.value = _uiState.value.copy(
                isRemotePlaying = state == MediaStatus.PLAYER_STATE_PLAYING,
                isRemoteBuffering = state == MediaStatus.PLAYER_STATE_BUFFERING,
                statusMessage = msg
            )
        }
    }

    private fun attachRemoteCallback(session: CastSession?) {
        val prev = attachedRemoteClient
        val next = session?.remoteMediaClient
        if (prev === next) return
        runCatching { prev?.unregisterCallback(remoteCallback) }
        attachedRemoteClient = next
        runCatching { next?.registerCallback(remoteCallback) }
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            _uiState.value = _uiState.value.copy(
                isConnecting = true,
                statusMessage = "Conectando con ${session.castDevice?.friendlyName ?: "TV"}..."
            )
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            val deviceName = session.castDevice?.friendlyName ?: "TV"
            attachRemoteCallback(session)
            _uiState.value = _uiState.value.copy(
                isConnected = true,
                isConnecting = false,
                connectedDeviceName = deviceName,
                statusMessage = "Conectado a $deviceName"
            )
            refreshRoutes()
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            attachRemoteCallback(null)
            localProxy.stopTsSegmenter()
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
            attachRemoteCallback(null)
            localProxy.stop()
            _uiState.value = _uiState.value.copy(
                isConnected = false,
                isConnecting = false,
                isRemotePlaying = false,
                isRemoteBuffering = false,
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
            attachRemoteCallback(session)
            _uiState.value = _uiState.value.copy(
                isConnected = true,
                isConnecting = false,
                connectedDeviceName = deviceName,
                statusMessage = "Reconectado a $deviceName"
            )
            refreshRoutes()
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            attachRemoteCallback(null)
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
        attachRemoteCallback(activeSession)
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
        attachRemoteCallback(null)
        // Keep proxy alive only while an active Cast session exists; stop if disconnected
        if (castContext?.sessionManager?.currentCastSession?.isConnected != true) {
            localProxy.stop()
        }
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
        attachRemoteCallback(null)
        localProxy.stop()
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
            isRemoteBuffering = false,
            connectedDeviceName = null,
            statusMessage = null
        )
        refreshRoutes()
    }

    private fun loadChannelOnRemote(session: CastSession, channel: Channel, isLive: Boolean) {
        val deviceName = session.castDevice?.friendlyName ?: "TV"
        _uiState.value = _uiState.value.copy(
            isRemoteBuffering = true,
            statusMessage = "Preparando stream para $deviceName..."
        )

        bgExecutor.execute {
            val prepared = runCatching {
                localProxy.prepareChannel(
                    url = channel.url,
                    userAgent = channel.userAgent,
                    referrer = channel.referrer,
                    isLiveHint = isLive
                )
            }

            mainHandler.post {
                val activeSession = castContext?.sessionManager?.currentCastSession
                val remote = activeSession?.remoteMediaClient ?: return@post
                attachRemoteCallback(activeSession)

                val media = prepared.getOrElse { err ->
                    _uiState.value = _uiState.value.copy(
                        isRemoteBuffering = false,
                        statusMessage = err.message ?: "No se pudo preparar el proxy local para la TV."
                    )
                    return@post
                }

                val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_GENERIC).apply {
                    putString(MediaMetadata.KEY_TITLE, channel.name)
                    putString(MediaMetadata.KEY_SUBTITLE, channel.group)
                    channel.logo?.takeIf { it.startsWith("http") }?.let { logoUrl ->
                        addImage(WebImage(Uri.parse(logoUrl)))
                    }
                }

                val streamType = when (media.streamKind) {
                    LocalCastProxy.StreamKind.MPEG_TS_LIVE -> MediaInfo.STREAM_TYPE_LIVE
                    LocalCastProxy.StreamKind.HLS ->
                        if (isLive) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED
                    LocalCastProxy.StreamKind.DIRECT_VOD -> MediaInfo.STREAM_TYPE_BUFFERED
                }

                val mediaInfoBuilder = MediaInfo.Builder(media.proxyUrl)
                    .setStreamType(streamType)
                    .setContentType(media.contentType)
                    .setMetadata(metadata)

                if (media.streamKind == LocalCastProxy.StreamKind.HLS ||
                    media.streamKind == LocalCastProxy.StreamKind.MPEG_TS_LIVE
                ) {
                    mediaInfoBuilder.setHlsSegmentFormat(HlsSegmentFormat.TS)
                    mediaInfoBuilder.setHlsVideoSegmentFormat(HlsVideoSegmentFormat.MPEG2_TS)
                }

                val loadRequest = MediaLoadRequestData.Builder()
                    .setMediaInfo(mediaInfoBuilder.build())
                    .setAutoplay(true)
                    .build()

                val modeLabel = when (media.streamKind) {
                    LocalCastProxy.StreamKind.MPEG_TS_LIVE -> "TS → HLS en vivo"
                    LocalCastProxy.StreamKind.HLS -> "HLS Proxy"
                    LocalCastProxy.StreamKind.DIRECT_VOD -> "VOD Proxy"
                }

                remote.load(loadRequest)
                _uiState.value = _uiState.value.copy(
                    isRemoteBuffering = true,
                    statusMessage = "Enviando ($modeLabel) a $deviceName..."
                )
            }
        }
    }
}
