package com.lumeniptv.app.ui.player

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.provider.Settings
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.lumeniptv.app.R
import com.lumeniptv.app.cast.CastController
import com.lumeniptv.app.data.AspectRatioMode
import com.lumeniptv.app.data.Channel
import com.lumeniptv.app.ui.theme.LumenColors
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.TimeUnit

private data class SelectableTrack(
    val group: TrackGroup,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean
)

private enum class PlayerSheet {
    NONE,
    AUDIO,
    SUBTITLES,
    ASPECT,
    CAST
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@OptIn(UnstableApi::class)
@Composable
fun IptvPlayerScreen(
    channel: Channel,
    isFavorite: Boolean,
    aspectRatio: AspectRatioMode,
    bufferMs: Int,
    isTvMode: Boolean = false,
    isInPipMode: Boolean = false,
    onBack: () -> Unit,
    onPrevChannel: () -> Unit,
    onNextChannel: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAspectRatioChange: (AspectRatioMode) -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var isSeekable by remember { mutableStateOf(false) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekPreviewFraction by remember { mutableFloatStateOf(0f) }

    var audioTracks by remember { mutableStateOf<List<SelectableTrack>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<SelectableTrack>>(emptyList()) }
    var subtitlesDisabled by remember { mutableStateOf(false) }
    var externalSubtitleUri by remember(channel.id) { mutableStateOf<Uri?>(null) }

    var showControls by remember { mutableStateOf(true) }
    var activeSheet by remember { mutableStateOf(PlayerSheet.NONE) }
    var isLandscape by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    // Google Cast / MediaRouter controller
    val castController = remember(context) { CastController(context) }
    val castState by castController.uiState.collectAsState()

    DisposableEffect(castController) {
        castController.start()
        onDispose {
            castController.stop()
        }
    }

    // Immersive full screen & keep screen awake while watching
    DisposableEffect(Unit) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    BackHandler {
        if (activeSheet != PlayerSheet.NONE) {
            activeSheet = PlayerSheet.NONE
        } else {
            onBack()
        }
    }

    // Build ExoPlayer with custom buffer + per-channel OkHttp headers (User-Agent & Referer)
    val exoPlayer = remember(channel.id, bufferMs, reloadNonce) {
        val headers = mutableMapOf<String, String>()
        val ua = channel.userAgent ?: "LumenIPTV-Android/1.0 (ExoPlayer)"
        channel.referrer?.let { headers["Referer"] = it }

        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(ua)
            .setDefaultRequestProperties(headers)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                bufferMs.coerceAtLeast(1000),
                (bufferMs * 4).coerceAtLeast(15000),
                bufferMs.coerceAtMost(2500),
                bufferMs.coerceAtMost(3500)
            )
            .build()

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .build()
    }

    // Load or reload MediaItem (including external subtitle if picked)
    LaunchedEffect(exoPlayer, channel.url, externalSubtitleUri) {
        errorMessage = null
        isBuffering = true
        val builder = MediaItem.Builder().setUri(channel.url)

        externalSubtitleUri?.let { subUri ->
            val path = subUri.toString().lowercase(Locale.ROOT)
            val mime = when {
                path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
                path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            val subConfig = MediaItem.SubtitleConfiguration.Builder(subUri)
                .setMimeType(mime)
                .setLabel("Subtítulo externo")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(subConfig))
        }

        exoPlayer.setMediaItem(builder.build())
        exoPlayer.prepare()
        exoPlayer.playWhenReady = !castState.isConnected
    }

    // Stop local player (frees single-connection IPTV slots) and cast channel when connected to a TV
    LaunchedEffect(castState.isConnected, channel.id) {
        if (castState.isConnected) {
            exoPlayer.stop()
            castController.castChannel(channel, isLive = !isSeekable)
        } else {
            if (exoPlayer.playbackState == Player.STATE_IDLE) {
                exoPlayer.prepare()
            }
            exoPlayer.playWhenReady = true
        }
    }

    // Player event listeners + cleanup
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                isSeekable = exoPlayer.isCurrentMediaItemSeekable && !exoPlayer.isCurrentMediaItemLive
                durationMs = exoPlayer.duration.coerceAtLeast(0L)
                if (playbackState == Player.STATE_ENDED) {
                    errorMessage = "La emisión ha finalizado o este enlace no está disponible."
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) errorMessage = null
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoWidth = videoSize.width
                videoHeight = videoSize.height
            }

            override fun onTracksChanged(tracks: Tracks) {
                audioTracks = extractTracks(tracks, C.TRACK_TYPE_AUDIO)
                subtitleTracks = extractTracks(tracks, C.TRACK_TYPE_TEXT)
                subtitlesDisabled =
                    exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                errorMessage = "No se pudo reproducir el canal (${error.errorCodeName}). Prueba otro enlace o reintenta."
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Periodic progress ticker for seekable VOD streams
    LaunchedEffect(exoPlayer, isPlaying, isSeekable) {
        while (true) {
            if (!isSeeking && exoPlayer.duration > 0) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                durationMs = exoPlayer.duration.coerceAtLeast(0L)
            }
            delay(400)
        }
    }

    // Auto-hide controls after 3.5s while playing
    LaunchedEffect(showControls, isPlaying, activeSheet) {
        if (showControls && isPlaying && activeSheet == PlayerSheet.NONE && errorMessage == null) {
            delay(3500)
            showControls = false
        }
    }

    val subtitleFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            externalSubtitleUri = uri
            subtitlesDisabled = false
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        }
    }

    // Pause local playback when app goes to background (unless in PiP or casting to TV)
    var wasPlayingBeforeStop by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, exoPlayer, isInPipMode, castState.isConnected) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!isInPipMode && !castState.isConnected) {
                        wasPlayingBeforeStop = exoPlayer.isPlaying
                        exoPlayer.pause()
                    }
                }
                Lifecycle.Event.ON_START -> {
                    if (wasPlayingBeforeStop && !castState.isConnected) {
                        wasPlayingBeforeStop = false
                        exoPlayer.play()
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Main Video Stage
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(LumenColors.Void)
            .clipToBounds()
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (keyEvent.key) {
                    Key.ChannelUp, Key.PageUp -> {
                        onNextChannel()
                        showControls = true
                        true
                    }
                    Key.ChannelDown, Key.PageDown -> {
                        onPrevChannel()
                        showControls = true
                        true
                    }
                    Key.DirectionUp -> {
                        if (!showControls && activeSheet == PlayerSheet.NONE) {
                            onNextChannel()
                            showControls = true
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionDown -> {
                        if (!showControls && activeSheet == PlayerSheet.NONE) {
                            onPrevChannel()
                            showControls = true
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        if (!showControls && activeSheet == PlayerSheet.NONE) {
                            showControls = true
                            true
                        } else {
                            false
                        }
                    }
                    Key.MediaPlayPause, Key.Spacebar -> {
                        if (castState.isConnected) {
                            castController.toggleRemotePlayPause()
                        } else if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                        } else {
                            exoPlayer.play()
                        }
                        showControls = true
                        true
                    }
                    else -> false
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                showControls = !showControls
            },
        contentAlignment = Alignment.Center
    ) {
        // Aspect Ratio Wrapper + TextureView-backed Media3 PlayerView (prevents SurfaceView vertical stretch)
        val stageW = maxWidth.value.coerceAtLeast(1f)
        val stageH = maxHeight.value.coerceAtLeast(1f)
        val stageRatio = stageW / stageH

        val videoModifier = when (aspectRatio) {
            AspectRatioMode.RATIO_16_9 -> {
                val target = 16f / 9f
                if (stageRatio > target) {
                    Modifier.fillMaxHeight().aspectRatio(target).clipToBounds()
                } else {
                    Modifier.fillMaxWidth().aspectRatio(target).clipToBounds()
                }
            }
            AspectRatioMode.RATIO_4_3 -> {
                val target = 4f / 3f
                if (stageRatio > target) {
                    Modifier.fillMaxHeight().aspectRatio(target).clipToBounds()
                } else {
                    Modifier.fillMaxWidth().aspectRatio(target).clipToBounds()
                }
            }
            else -> Modifier.fillMaxSize().clipToBounds()
        }

        AndroidView(
            modifier = videoModifier,
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.lumen_player_view, null, false) as PlayerView).apply {
                    useController = false
                    clipChildren = true
                    clipToPadding = true
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    player = exoPlayer
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
                view.resizeMode = when (aspectRatio) {
                    AspectRatioMode.AUTO -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    AspectRatioMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    AspectRatioMode.STRETCH,
                    AspectRatioMode.RATIO_16_9,
                    AspectRatioMode.RATIO_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
            }
        )

        // Casting Active Overlay Card
        if (castState.isConnected) {
            Surface(
                modifier = Modifier
                    .padding(24.dp)
                    .fillMaxWidth(0.86f),
                shape = RoundedCornerShape(18.dp),
                color = Color(0xEC0C101A),
                border = BorderStroke(1.dp, LumenColors.Accent.copy(alpha = 0.65f))
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Filled.CastConnected,
                        contentDescription = "Transmitiendo",
                        tint = LumenColors.Accent,
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Transmitiendo a ${castState.connectedDeviceName ?: "TV"}",
                        color = LumenColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = channel.name,
                        color = LumenColors.Accent,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    castState.statusMessage?.let { statusMsg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = statusMsg,
                            color = LumenColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { castController.toggleRemotePlayPause() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LumenColors.Accent,
                                contentColor = LumenColors.Void
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                if (castState.isRemotePlaying) "Pausar TV" else "Reanudar TV",
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Button(
                            onClick = {
                                castController.castChannel(channel, isLive = !isSeekable)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LumenColors.Surface,
                                contentColor = LumenColors.Accent
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Reenviar")
                        }
                        Button(
                            onClick = { castController.disconnect() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LumenColors.Surface,
                                contentColor = LumenColors.TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Desconectar")
                        }
                    }
                }
            }
        }

        // Buffering Spinner
        if (isBuffering && errorMessage == null && !castState.isConnected) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xD90C101A),
                border = BorderStroke(1.dp, LumenColors.HairlineStrong)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        color = LumenColors.Accent,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(30.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = channel.name,
                        color = LumenColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                    Text(
                        text = "Conectando stream...",
                        color = LumenColors.Accent,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // Error / Ended Overlay
        errorMessage?.let { err ->
            Surface(
                modifier = Modifier
                    .padding(24.dp)
                    .fillMaxWidth(0.88f),
                shape = RoundedCornerShape(16.dp),
                color = Color(0xEE180C12),
                border = BorderStroke(1.dp, LumenColors.LiveRose.copy(alpha = 0.6f))
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Stream no disponible",
                        color = LumenColors.LiveRose,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = channel.name,
                        color = LumenColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = err,
                        color = LumenColors.TextSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { reloadNonce++ },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LumenColors.Accent,
                                contentColor = LumenColors.Void
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Reintentar", fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = onNextChannel,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LumenColors.Surface,
                                contentColor = LumenColors.TextPrimary
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Siguiente canal")
                        }
                    }
                }
            }
        }

        // Floating Cinema Glass HUD (Top + Bottom Scrims & Controls) — hidden automatically in PiP
        AnimatedVisibility(
            visible = !isInPipMode && (showControls || errorMessage != null),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top Gradient Vignette + Header
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xD804060A), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Volver",
                                tint = LumenColors.TextPrimary
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!isSeekable) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = LumenColors.LiveRose.copy(alpha = 0.22f),
                                        border = BorderStroke(
                                            1.dp,
                                            LumenColors.LiveRose.copy(alpha = 0.7f)
                                        )
                                    ) {
                                        Text(
                                            text = "● EN VIVO",
                                            color = Color(0xFFFFC3CD),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                }
                                Text(
                                    text = channel.name,
                                    color = LumenColors.TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = channel.group,
                                color = LumenColors.TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (videoWidth > 0 && videoHeight > 0) {
                            val quality = when {
                                videoHeight >= 2160 -> "4K"
                                videoHeight >= 1080 -> "FHD"
                                videoHeight >= 720 -> "HD"
                                else -> "SD"
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xCC0C101A),
                                border = BorderStroke(1.dp, LumenColors.HairlineStrong)
                            ) {
                                Text(
                                    text = "$quality ${videoWidth}×${videoHeight}",
                                    color = LumenColors.Accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                        }

                        if (!isTvMode) {
                            IconButton(
                                onClick = {
                                    castController.refreshRoutes()
                                    activeSheet = PlayerSheet.CAST
                                }
                            ) {
                                Icon(
                                    imageVector = if (castState.isConnected) {
                                        Icons.Filled.CastConnected
                                    } else {
                                        Icons.Filled.Cast
                                    },
                                    contentDescription = "Transmitir a la TV",
                                    tint = if (castState.isConnected) LumenColors.Accent else LumenColors.TextPrimary
                                )
                            }
                        }

                        IconButton(onClick = onToggleFavorite) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = "Favorito",
                                tint = if (isFavorite) LumenColors.Gold else LumenColors.TextPrimary
                            )
                        }
                    }
                }

                // Bottom Gradient Vignette + Frosted Control Capsule
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xE004060A))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xDF0C101A),
                        border = BorderStroke(1.dp, LumenColors.HairlineStrong)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            // Seek bar (VOD / rewindable streams)
                            if (isSeekable && durationMs > 0) {
                                val fraction = if (isSeeking) {
                                    seekPreviewFraction
                                } else {
                                    (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formatDuration((fraction * durationMs).toLong()),
                                        color = LumenColors.TextPrimary,
                                        fontSize = 11.sp
                                    )
                                    Slider(
                                        value = fraction,
                                        onValueChange = {
                                            isSeeking = true
                                            seekPreviewFraction = it
                                        },
                                        onValueChangeFinished = {
                                            isSeeking = false
                                            exoPlayer.seekTo((seekPreviewFraction * durationMs).toLong())
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 8.dp),
                                        colors = SliderDefaults.colors(
                                            thumbColor = Color.White,
                                            activeTrackColor = LumenColors.Accent,
                                            inactiveTrackColor = Color(0x33FFFFFF)
                                        )
                                    )
                                    Text(
                                        text = formatDuration(durationMs),
                                        color = LumenColors.TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            // Transport Row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = onPrevChannel) {
                                        Icon(
                                            Icons.Filled.SkipPrevious,
                                            contentDescription = "Canal anterior",
                                            tint = LumenColors.TextPrimary
                                        )
                                    }

                                    // Glowing Circular Play/Pause Button
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(LumenColors.Accent)
                                            .clickable {
                                                if (exoPlayer.isPlaying) {
                                                    exoPlayer.pause()
                                                } else {
                                                    exoPlayer.play()
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                            contentDescription = "Reproducir / Pausar",
                                            tint = LumenColors.Void,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }

                                    IconButton(onClick = onNextChannel) {
                                        Icon(
                                            Icons.Filled.SkipNext,
                                            contentDescription = "Canal siguiente",
                                            tint = LumenColors.TextPrimary
                                        )
                                    }

                                    IconButton(onClick = { reloadNonce++ }) {
                                        Icon(
                                            Icons.Filled.Refresh,
                                            contentDescription = "Reconectar",
                                            tint = LumenColors.TextSecondary
                                        )
                                    }
                                }

                                // Advanced Control Pills: Audio, CC, Aspect, Rotate
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    HudPillButton(
                                        icon = Icons.Filled.GraphicEq,
                                        label = "Audio",
                                        highlighted = audioTracks.size > 1,
                                        onClick = { activeSheet = PlayerSheet.AUDIO }
                                    )
                                    HudPillButton(
                                        icon = Icons.Filled.ClosedCaption,
                                        label = "CC",
                                        highlighted = !subtitlesDisabled && subtitleTracks.any { it.isSelected },
                                        onClick = { activeSheet = PlayerSheet.SUBTITLES }
                                    )
                                    HudPillButton(
                                        icon = Icons.Filled.AspectRatio,
                                        label = aspectRatio.shortLabel,
                                        highlighted = aspectRatio != AspectRatioMode.AUTO,
                                        onClick = { activeSheet = PlayerSheet.ASPECT }
                                    )
                                    if (!isTvMode) {
                                        IconButton(
                                            onClick = {
                                                isLandscape = !isLandscape
                                                activity?.requestedOrientation = if (isLandscape) {
                                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                                } else {
                                                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                                }
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ScreenRotation,
                                                contentDescription = "Rotar pantalla",
                                                tint = LumenColors.TextPrimary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Bottom Sheets for Audio, Subtitles, Aspect Ratio
    if (activeSheet != PlayerSheet.NONE) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { activeSheet = PlayerSheet.NONE },
            sheetState = sheetState,
            containerColor = LumenColors.Drawer,
            contentColor = LumenColors.TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding()
            ) {
                when (activeSheet) {
                    PlayerSheet.AUDIO -> {
                        Text(
                            text = "Pistas de audio",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = LumenColors.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        if (audioTracks.isEmpty()) {
                            Text(
                                text = "No se han detectado pistas de audio todavía.",
                                color = LumenColors.TextSecondary,
                                fontSize = 13.sp
                            )
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(audioTracks) { track ->
                                    TrackOptionRow(
                                        label = track.label,
                                        selected = track.isSelected,
                                        onClick = {
                                            exoPlayer.trackSelectionParameters =
                                                exoPlayer.trackSelectionParameters
                                                    .buildUpon()
                                                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                                    .setOverrideForType(
                                                        TrackSelectionOverride(
                                                            track.group,
                                                            listOf(track.trackIndex)
                                                        )
                                                    )
                                                    .build()
                                            activeSheet = PlayerSheet.NONE
                                        }
                                    )
                                }
                            }
                        }
                    }

                    PlayerSheet.SUBTITLES -> {
                        Text(
                            text = "Subtítulos",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = LumenColors.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        TrackOptionRow(
                            label = "Desactivados",
                            selected = subtitlesDisabled || subtitleTracks.none { it.isSelected },
                            onClick = {
                                subtitlesDisabled = true
                                exoPlayer.trackSelectionParameters =
                                    exoPlayer.trackSelectionParameters
                                        .buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                        .build()
                                activeSheet = PlayerSheet.NONE
                            }
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(subtitleTracks) { track ->
                                TrackOptionRow(
                                    label = track.label,
                                    selected = !subtitlesDisabled && track.isSelected,
                                    onClick = {
                                        subtitlesDisabled = false
                                        exoPlayer.trackSelectionParameters =
                                            exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                .setOverrideForType(
                                                    TrackSelectionOverride(
                                                        track.group,
                                                        listOf(track.trackIndex)
                                                    )
                                                )
                                                .build()
                                        activeSheet = PlayerSheet.NONE
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = LumenColors.Hairline)
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = {
                                activeSheet = PlayerSheet.NONE
                                subtitleFilePicker.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = LumenColors.Surface,
                                contentColor = LumenColors.Accent
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Cargar subtítulos externos (.srt / .vtt / .ass)")
                        }
                    }

                    PlayerSheet.ASPECT -> {
                        Text(
                            text = "Relación de aspecto",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = LumenColors.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            AspectRatioMode.entries.forEach { mode ->
                                TrackOptionRow(
                                    label = mode.label,
                                    selected = mode == aspectRatio,
                                    onClick = {
                                        onAspectRatioChange(mode)
                                        activeSheet = PlayerSheet.NONE
                                    }
                                )
                            }
                        }
                    }

                    PlayerSheet.CAST -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Transmitir a la TV",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = LumenColors.TextPrimary
                            )
                            IconButton(onClick = { castController.refreshRoutes() }) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Buscar dispositivos",
                                    tint = LumenColors.Accent
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))

                        if (castState.isConnected) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = LumenColors.ActiveTint,
                                border = BorderStroke(1.dp, LumenColors.Accent.copy(alpha = 0.65f))
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = "Conectado a ${castState.connectedDeviceName ?: "TV"}",
                                        color = LumenColors.Accent,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                castController.castChannel(channel, isLive = !isSeekable)
                                                activeSheet = PlayerSheet.NONE
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = LumenColors.Accent,
                                                contentColor = LumenColors.Void
                                            ),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("Enviar canal", fontWeight = FontWeight.Bold)
                                        }
                                        Button(
                                            onClick = {
                                                castController.disconnect()
                                                activeSheet = PlayerSheet.NONE
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = LumenColors.Surface,
                                                contentColor = LumenColors.TextPrimary
                                            ),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Text("Desconectar")
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        if (castState.availableDevices.isNotEmpty()) {
                            Text(
                                text = "Chromecast / Google TV en tu red Wi-Fi",
                                color = LumenColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                castState.availableDevices.forEach { device ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                exoPlayer.stop()
                                                castController.selectDevice(
                                                    deviceId = device.id,
                                                    channel = channel,
                                                    isLive = !isSeekable
                                                )
                                                activeSheet = PlayerSheet.NONE
                                            },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (device.isSelected) LumenColors.ActiveTint else LumenColors.Surface,
                                        border = BorderStroke(
                                            1.dp,
                                            if (device.isSelected) LumenColors.Accent.copy(alpha = 0.6f) else LumenColors.Hairline
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Tv,
                                                contentDescription = null,
                                                tint = if (device.isSelected) LumenColors.Accent else LumenColors.TextPrimary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = device.name,
                                                    color = if (device.isSelected) LumenColors.Accent else LumenColors.TextPrimary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 14.sp
                                                )
                                                device.description?.let { desc ->
                                                    Text(
                                                        text = desc,
                                                        color = LumenColors.TextSecondary,
                                                        fontSize = 11.5.sp
                                                    )
                                                }
                                            }
                                            if (device.isSelected) {
                                                Icon(
                                                    imageVector = Icons.Filled.Check,
                                                    contentDescription = "Conectado",
                                                    tint = LumenColors.Accent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                color = LumenColors.Surface,
                                border = BorderStroke(1.dp, LumenColors.Hairline)
                            ) {
                                Text(
                                    text = castState.statusMessage
                                        ?: "Buscando dispositivos Chromecast / Google TV en tu Wi-Fi... Asegúrate de que el móvil y la TV estén en la misma red.",
                                    color = LumenColors.TextSecondary,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(color = LumenColors.Hairline)
                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = "Otras formas de enviar a la TV",
                            color = LumenColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        // System Wireless Display / Miracast / Smart View
                        CastActionRow(
                            icon = Icons.Filled.Tv,
                            title = "Transmitir pantalla (Miracast / Smart View)",
                            subtitle = "Abre los ajustes de pantalla inalámbrica de Android",
                            onClick = {
                                activeSheet = PlayerSheet.NONE
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS))
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        "Este dispositivo no expone ajustes de Cast del sistema.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        // External TV/DLNA/Cast app (Web Video Cast, BubbleUPnP, VLC...)
                        CastActionRow(
                            icon = Icons.AutoMirrored.Filled.OpenInNew,
                            title = "Abrir en app de TV / reproductor externo",
                            subtitle = "Envía el enlace a Web Video Cast, BubbleUPnP, VLC u otra app",
                            onClick = {
                                activeSheet = PlayerSheet.NONE
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(Uri.parse(channel.url), "video/*")
                                        putExtra("title", channel.name)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(intent, "Enviar stream con...")
                                    )
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        "No se encontró ninguna app externa compatible.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        // Copy stream URL
                        CastActionRow(
                            icon = Icons.Filled.ContentCopy,
                            title = "Copiar enlace del canal",
                            subtitle = channel.url,
                            onClick = {
                                val clipboard =
                                    context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText(channel.name, channel.url)
                                )
                                Toast.makeText(context, "Enlace copiado", Toast.LENGTH_SHORT).show()
                                activeSheet = PlayerSheet.NONE
                            }
                        )
                    }

                    PlayerSheet.NONE -> {}
                }
                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun HudPillButton(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (highlighted) LumenColors.Accent.copy(alpha = 0.2f) else Color(0x1AFFFFFF),
        border = BorderStroke(
            1.dp,
            if (highlighted) LumenColors.Accent.copy(alpha = 0.65f) else LumenColors.Hairline
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (highlighted) LumenColors.Accent else LumenColors.TextPrimary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                color = if (highlighted) LumenColors.Accent else LumenColors.TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun TrackOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) LumenColors.ActiveTint else LumenColors.Surface,
        border = BorderStroke(
            1.dp,
            if (selected) LumenColors.Accent.copy(alpha = 0.6f) else LumenColors.Hairline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = if (selected) LumenColors.Accent else LumenColors.TextPrimary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                fontSize = 14.sp
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "Seleccionado",
                    tint = LumenColors.Accent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun CastActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = LumenColors.Surface,
        border = BorderStroke(1.dp, LumenColors.Hairline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = LumenColors.Accent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = LumenColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp
                )
                Text(
                    text = subtitle,
                    color = LumenColors.TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun extractTracks(tracks: Tracks, trackType: Int): List<SelectableTrack> {
    val result = mutableListOf<SelectableTrack>()
    var counter = 1
    for (group in tracks.groups) {
        if (group.type != trackType) continue
        val mediaGroup = group.mediaTrackGroup
        for (i in 0 until group.length) {
            if (!group.isTrackSupported(i)) continue
            val fmt = group.getTrackFormat(i)
            val lang = fmt.language?.let { code ->
                Locale.forLanguageTag(code).getDisplayLanguage(Locale("es")).replaceFirstChar {
                    it.uppercase()
                }
            }
            val label = buildString {
                if (!fmt.label.isNullOrBlank()) {
                    append(fmt.label)
                } else if (!lang.isNullOrBlank() && lang != "Und") {
                    append(lang)
                } else {
                    append("Pista $counter")
                }
                if (trackType == C.TRACK_TYPE_AUDIO && fmt.channelCount > 0) {
                    append(" (${fmt.channelCount}ch)")
                }
            }
            result.add(
                SelectableTrack(
                    group = mediaGroup,
                    trackIndex = i,
                    label = label,
                    isSelected = group.isTrackSelected(i)
                )
            )
            counter++
        }
    }
    return result
}

private fun formatDuration(ms: Long): String {
    val totalSecs = (ms.coerceAtLeast(0L)) / 1000L
    val h = totalSecs / 3600L
    val m = (totalSecs % 3600L) / 60L
    val s = totalSecs % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
