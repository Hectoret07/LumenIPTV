package com.lumeniptv.app.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.lumeniptv.app.data.Channel
import com.lumeniptv.app.data.PlaylistType

private fun CarContext.safeListLimit(): Int {
    return runCatching {
        getCarService(ConstraintManager::class.java)
            .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
    }.getOrDefault(6).coerceAtLeast(6)
}

/**
 * Root menu screen in Android Auto: Favorites, Recents, Categories, All Channels, and Saved Playlists.
 */
class CarHomeScreen(
    carContext: CarContext,
    private val repo: CarRepository
) : Screen(carContext) {

    private val repoListener: () -> Unit = { invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                repo.addListener(repoListener)
                invalidate()
            }

            override fun onStop(owner: LifecycleOwner) {
                repo.removeListener(repoListener)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle("Recargar")
                    .setOnClickListener { repo.reloadActivePlaylist() }
                    .build()
            )
            .build()

        val builder = ListTemplate.Builder()
            .setTitle("LumenIPTV · Estacionado")
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(actionStrip)

        if (repo.isLoading) {
            return builder.setLoading(true).build()
        }

        val err = repo.errorMessage
        if (err != null) {
            val list = ItemList.Builder()
                .addItem(
                    Row.Builder()
                        .setTitle("Error al cargar lista")
                        .addText(err)
                        .setOnClickListener { repo.reloadActivePlaylist() }
                        .build()
                )
                .addItem(
                    Row.Builder()
                        .setTitle("Cambiar lista M3U")
                        .addText("${repo.persisted.playlists.size} listas guardadas")
                        .setBrowsable(true)
                        .setOnClickListener {
                            screenManager.push(CarPlaylistPickerScreen(carContext, repo))
                        }
                        .build()
                )
                .build()
            return builder.setSingleList(list).build()
        }

        val favs = repo.favoriteChannels()
        val recents = repo.recentChannels()
        val activeName = repo.activePlaylist()?.name ?: "Lista IPTV"

        val listBuilder = ItemList.Builder()
            .addItem(
                Row.Builder()
                    .setTitle("★ Favoritos (${favs.size})")
                    .addText(
                        if (favs.isEmpty()) "Marca favoritos desde el móvil o el reproductor"
                        else "Tus canales favoritos listos en 1 toque"
                    )
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(
                            CarChannelListScreen(
                                carContext = carContext,
                                repo = repo,
                                screenTitle = "Favoritos",
                                channelsProvider = { repo.favoriteChannels() }
                            )
                        )
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle("⏱ Recientes (${recents.size})")
                    .addText("Últimos canales reproducidos")
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(
                            CarChannelListScreen(
                                carContext = carContext,
                                repo = repo,
                                screenTitle = "Recientes",
                                channelsProvider = { repo.recentChannels() }
                            )
                        )
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle("📺 Todos los canales (${repo.allChannels.size})")
                    .addText(activeName)
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(
                            CarChannelListScreen(
                                carContext = carContext,
                                repo = repo,
                                screenTitle = activeName,
                                channelsProvider = { repo.allChannels }
                            )
                        )
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle("📂 Categorías (${repo.categories.size})")
                    .addText("Explorar por grupo")
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(CarCategoryListScreen(carContext, repo))
                    }
                    .build()
            )
            .addItem(
                Row.Builder()
                    .setTitle("🔗 Mis listas (${repo.persisted.playlists.size})")
                    .addText("Activa: $activeName")
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(CarPlaylistPickerScreen(carContext, repo))
                    }
                    .build()
            )

        return builder.setSingleList(listBuilder.build()).build()
    }
}

class CarCategoryListScreen(
    carContext: CarContext,
    private val repo: CarRepository,
    private var page: Int = 0
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val paged = CarRepository.paginateForCar(repo.categories, page, carContext.safeListLimit())
        val listBuilder = ItemList.Builder()
            .setNoItemsMessage("No hay categorías disponibles.")

        if (paged.hasPrev) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("◀ Categorías anteriores")
                    .setOnClickListener {
                        page = (page - 1).coerceAtLeast(0)
                        invalidate()
                    }
                    .build()
            )
        }

        paged.slice.forEach { (catName, count) ->
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(catName)
                    .addText("$count canales")
                    .setBrowsable(true)
                    .setOnClickListener {
                        screenManager.push(
                            CarChannelListScreen(
                                carContext = carContext,
                                repo = repo,
                                screenTitle = catName,
                                channelsProvider = { repo.channelsInCategory(catName) }
                            )
                        )
                    }
                    .build()
            )
        }

        if (paged.hasNext) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Más categorías ▶")
                    .setOnClickListener {
                        page++
                        invalidate()
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .setTitle("Categorías")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

class CarChannelListScreen(
    carContext: CarContext,
    private val repo: CarRepository,
    private val screenTitle: String,
    private val channelsProvider: () -> List<Channel>,
    private var page: Int = 0
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val channels = channelsProvider()
        val paged = CarRepository.paginateForCar(channels, page, carContext.safeListLimit())
        val listBuilder = ItemList.Builder()
            .setNoItemsMessage("No hay canales en esta sección.")

        if (paged.hasPrev) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("◀ Página anterior")
                    .setOnClickListener {
                        page = (page - 1).coerceAtLeast(0)
                        invalidate()
                    }
                    .build()
            )
        }

        paged.slice.forEachIndexed { localIdx, channel ->
            val absoluteIdx = paged.startIndex + localIdx
            val favMark = if (repo.isFavorite(channel.url)) " ★" else ""
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("${channel.name}$favMark")
                    .addText(channel.group)
                    .setOnClickListener {
                        screenManager.push(
                            CarPlayerScreen(
                                carContext = carContext,
                                repo = repo,
                                channels = channels,
                                initialIndex = absoluteIdx
                            )
                        )
                    }
                    .build()
            )
        }

        if (paged.hasNext) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Siguiente página ▶")
                    .setOnClickListener {
                        page++
                        invalidate()
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .setTitle(screenTitle)
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}

class CarPlaylistPickerScreen(
    carContext: CarContext,
    private val repo: CarRepository
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val playlists = repo.persisted.playlists
        val activeId = repo.persisted.activePlaylistId
        val paged = CarRepository.paginateForCar(playlists, 0, carContext.safeListLimit())

        val listBuilder = ItemList.Builder()
            .setNoItemsMessage("No hay listas guardadas.")

        paged.slice.forEach { pl ->
            val activeTag = if (pl.id == activeId) " (Activa)" else ""
            val subtitle = when (pl.type) {
                PlaylistType.DEMO -> "Lista integrada de prueba"
                PlaylistType.URL -> pl.source
                PlaylistType.LOCAL_FILE -> "Archivo local importado"
            }
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("${pl.name}$activeTag")
                    .addText(subtitle)
                    .setOnClickListener {
                        repo.loadPlaylist(pl.id)
                        screenManager.pop()
                    }
                    .build()
            )
        }

        return ListTemplate.Builder()
            .setTitle("Mis listas M3U")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}
