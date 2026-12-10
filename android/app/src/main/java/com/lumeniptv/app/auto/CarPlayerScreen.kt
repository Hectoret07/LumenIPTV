package com.lumeniptv.app.auto

import android.view.Surface
import androidx.annotation.OptIn
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.Speed
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.lumeniptv.app.R
import com.lumeniptv.app.data.Channel
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Full-screen ExoPlayer renderer directly on Android Auto's Car Surface (`SurfaceCallback`).
 *
 * Strictly parked-only: monitors vehicle speed when available and pauses playback automatically
 * if the vehicle starts moving.
 */
@OptIn(UnstableApi::class)
class CarPlayerScreen(
    carContext: CarContext,
    private val repo: CarRepository,
    private val channels: List<Channel>,
    initialIndex: Int
) : Screen(carContext) {

    private var currentIndex: Int = initialIndex.coerceIn(0, (channels.size - 1).coerceAtLeast(0))
    private var exoPlayer: ExoPlayer? = null
    private var activeSurface: Surface? = null

    private var isPlaying: Boolean = true
    private var isBuffering: Boolean = true
    private var errorText: String? = null
    private var isDrivingBlocked: Boolean = false

    private val currentChannel: Channel?
        get() = channels.getOrNull(currentIndex)

    private val surfaceCallback = object : SurfaceCallback {
        override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
            activeSurface = surfaceContainer.surface
            val surface = activeSurface
            if (surface != null && surface.isValid) {
                exoPlayer?.setVideoSurface(surface)
            }
        }

        override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
            val surface = surfaceContainer.surface
            if (surface != null) {
                exoPlayer?.clearVideoSurface(surface)
            }
            if (activeSurface === surface) {
                activeSurface = null
            }
        }
    }

    private val speedListener = OnCarDataAvailableListener<Speed> { speed ->
        val raw = speed.rawSpeedMetersPerSecond.value
        val display = speed.displaySpeedMetersPerSecond.value
        val mps = raw ?: display ?: 0f
        val moving = mps > 1.5f // ~5.4 km/h
        if (moving != isDrivingBlocked) {
            isDrivingBlocked = moving
            if (moving) {
                exoPlayer?.pause()
            }
            invalidate()
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                runCatching {
                    carContext.getCarService(AppManager::class.java)
                        .setSurfaceCallback(surfaceCallback)
                }
                registerSpeedMonitor()
                currentChannel?.let { playChannel(it) }
            }

            override fun onStop(owner: LifecycleOwner) {
                exoPlayer?.pause()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                unregisterSpeedMonitor()
                releasePlayer()
                runCatching {
                    carContext.getCarService(AppManager::class.java)
                        .setSurfaceCallback(null)
                }
            }
        })
    }

    private fun registerSpeedMonitor() {
        if (carContext.carAppApiLevel < 3) return
        runCatching {
            val hw = carContext.getCarService(CarHardwareManager::class.java)
            hw.carInfo.addSpeedListener(
                ContextCompat.getMainExecutor(carContext),
                speedListener
            )
        }
    }

    private fun unregisterSpeedMonitor() {
        if (carContext.carAppApiLevel < 3) return
        runCatching {
            val hw = carContext.getCarService(CarHardwareManager::class.java)
            hw.carInfo.removeSpeedListener(speedListener)
        }
    }

    private fun releasePlayer() {
        exoPlayer?.let { p ->
            p.clearVideoSurface()
            p.release()
        }
        exoPlayer = null
    }

    private fun playChannel(channel: Channel) {
        releasePlayer()
        errorText = null
        isBuffering = true
        repo.recordRecent(channel.url)

        val headers = mutableMapOf<String, String>()
        val ua = channel.userAgent ?: "LumenIPTV-AndroidAuto/1.5 (ExoPlayer)"
        channel.referrer?.let { headers["Referer"] = it }

        val okHttp = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val dataSourceFactory = OkHttpDataSource.Factory(okHttp)
            .setUserAgent(ua)
            .setDefaultRequestProperties(headers)

        val bufferMs = repo.persisted.bufferMs
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                bufferMs.coerceAtLeast(1000),
                (bufferMs * 4).coerceAtLeast(15000),
                bufferMs.coerceAtMost(2500),
                bufferMs.coerceAtMost(3500)
            )
            .build()

        val player = ExoPlayer.Builder(carContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .build()

        player.videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        activeSurface?.takeIf { it.isValid }?.let { player.setVideoSurface(it) }

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED) {
                    errorText = "La emisión finalizó o el enlace no está disponible."
                }
                invalidate()
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) errorText = null
                invalidate()
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                errorText = "Error de reproducción (${error.errorCodeName})"
                invalidate()
            }
        })

        player.setMediaItem(MediaItem.fromUri(channel.url))
        player.prepare()
        player.playWhenReady = !isDrivingBlocked
        exoPlayer = player

        CarToast.makeText(carContext, channel.name, CarToast.LENGTH_SHORT).show()
        invalidate()
    }

    private fun playRelative(delta: Int) {
        if (channels.isEmpty()) return
        currentIndex = ((currentIndex + delta) % channels.size + channels.size) % channels.size
        currentChannel?.let { playChannel(it) }
    }

    private fun carIcon(resId: Int): CarIcon {
        return CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()
    }

    override fun onGetTemplate(): Template {
        val ch = currentChannel
        val isFav = ch?.let { repo.isFavorite(it.url) } == true

        // Primary ActionStrip (up to 4 icon buttons, compatible with Car App API Level 1+)
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_prev))
                    .setOnClickListener { playRelative(-1) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(
                        carIcon(
                            if (isPlaying && !isDrivingBlocked) R.drawable.ic_car_pause
                            else R.drawable.ic_car_play
                        )
                    )
                    .setOnClickListener {
                        if (isDrivingBlocked) {
                            CarToast.makeText(
                                carContext,
                                "Solo disponible estacionado",
                                CarToast.LENGTH_SHORT
                            ).show()
                        } else {
                            exoPlayer?.let { p ->
                                if (p.isPlaying) p.pause() else p.play()
                            }
                        }
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_next))
                    .setOnClickListener { playRelative(1) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(carIcon(R.drawable.ic_car_back))
                    .setOnClickListener { screenManager.pop() }
                    .build()
            )
            .build()

        val navBuilder = NavigationTemplate.Builder()
            .setActionStrip(actionStrip)

        // Secondary map action strip (Car App API Level 2+) for Favorite toggle & Retry
        if (carContext.carAppApiLevel >= 2) {
            val mapActionStrip = ActionStrip.Builder()
                .addAction(
                    Action.Builder()
                        .setIcon(
                            carIcon(
                                if (isFav) R.drawable.ic_car_star_filled else R.drawable.ic_car_star
                            )
                        )
                        .setOnClickListener {
                            ch?.let {
                                val added = repo.toggleFavorite(it.url)
                                CarToast.makeText(
                                    carContext,
                                    if (added) "Guardado en favoritos" else "Eliminado de favoritos",
                                    CarToast.LENGTH_SHORT
                                ).show()
                                invalidate()
                            }
                        }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setIcon(carIcon(R.drawable.ic_car_refresh))
                        .setOnClickListener { ch?.let { playChannel(it) } }
                        .build()
                )
                .build()
            navBuilder.setMapActionStrip(mapActionStrip)
        }

        // Show compact status card ONLY when parked-blocked, error, or buffering (keep full-bleed clean video while playing!)
        when {
            isDrivingBlocked -> {
                navBuilder.setNavigationInfo(
                    MessageInfo.Builder("Solo disponible estacionado")
                        .setText("El vídeo se ha pausado automáticamente al iniciar la marcha.")
                        .build()
                )
            }
            errorText != null -> {
                navBuilder.setNavigationInfo(
                    MessageInfo.Builder(ch?.name ?: "Error")
                        .setText(errorText!!)
                        .build()
                )
            }
            isBuffering -> {
                navBuilder.setNavigationInfo(
                    MessageInfo.Builder(ch?.name ?: "LumenIPTV")
                        .setText("Conectando stream...")
                        .build()
                )
            }
        }

        return navBuilder.build()
    }
}
