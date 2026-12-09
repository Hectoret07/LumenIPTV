package com.lumeniptv.app.tv

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.lumeniptv.app.data.Channel
import com.lumeniptv.app.data.NavTab
import com.lumeniptv.app.data.PlaylistType
import com.lumeniptv.app.ui.player.IptvPlayerScreen
import com.lumeniptv.app.ui.theme.LumenColors
import com.lumeniptv.app.viewmodel.MainViewModel

private enum class TvSection {
    CHANNELS,
    FAVORITES,
    RECENTS,
    PLAYLISTS,
    QR_UPLOAD
}

/**
 * 10-foot Cinema Glass interface dedicated to Android TV / Google TV remote controls (D-Pad).
 */
@Composable
fun TvRootScreen(
    viewModel: MainViewModel,
    isInPipMode: Boolean
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var section by remember { mutableStateOf(TvSection.CHANNELS) }
    var showAddUrlDialog by remember { mutableStateOf(false) }

    // Full-screen player with D-Pad zapping (CH+/CH-, Up/Down, Center/Enter)
    val activeChannel = state.activeChannel
    if (activeChannel != null) {
        IptvPlayerScreen(
            channel = activeChannel,
            isFavorite = activeChannel.url in state.persisted.favorites,
            aspectRatio = state.persisted.aspectRatio,
            bufferMs = state.persisted.bufferMs,
            isTvMode = true,
            isInPipMode = isInPipMode,
            onBack = { viewModel.closePlayer() },
            onPrevChannel = { viewModel.playRelativeChannel(-1) },
            onNextChannel = { viewModel.playRelativeChannel(1) },
            onToggleFavorite = { viewModel.toggleFavorite(activeChannel.url) },
            onAspectRatioChange = { viewModel.setAspectRatio(it) }
        )
        return
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(LumenColors.Void)
    ) {
        // Left 10-foot Navigation Rail
        Column(
            modifier = Modifier
                .width(220.dp)
                .fillMaxHeight()
                .background(LumenColors.Rail)
                .padding(horizontal = 16.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Brand Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LumenColors.Accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = LumenColors.Void,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Row {
                        Text(
                            text = "Lumen",
                            color = LumenColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "IPTV",
                            color = LumenColors.Accent,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Android TV",
                        color = LumenColors.TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            TvRailItem(
                icon = Icons.Filled.LiveTv,
                label = "Canales (${state.allChannels.size})",
                selected = section == TvSection.CHANNELS,
                onClick = {
                    section = TvSection.CHANNELS
                    viewModel.selectTab(NavTab.ALL)
                }
            )
            TvRailItem(
                icon = Icons.Filled.Star,
                label = "Favoritos",
                selected = section == TvSection.FAVORITES,
                accentColor = LumenColors.Gold,
                onClick = {
                    section = TvSection.FAVORITES
                    viewModel.selectTab(NavTab.FAVORITES)
                }
            )
            TvRailItem(
                icon = Icons.Filled.History,
                label = "Recientes",
                selected = section == TvSection.RECENTS,
                onClick = {
                    section = TvSection.RECENTS
                    viewModel.selectTab(NavTab.RECENTS)
                }
            )
            TvRailItem(
                icon = Icons.Filled.AddLink,
                label = "Mis Listas",
                selected = section == TvSection.PLAYLISTS,
                onClick = { section = TvSection.PLAYLISTS }
            )
            TvRailItem(
                icon = Icons.Filled.QrCode2,
                label = "Cargar con QR",
                selected = section == TvSection.QR_UPLOAD,
                onClick = { section = TvSection.QR_UPLOAD }
            )

            Spacer(modifier = Modifier.weight(1f))

            TvRailItem(
                icon = Icons.Filled.Refresh,
                label = "Recargar lista",
                selected = false,
                onClick = {
                    state.persisted.activePlaylistId?.let { viewModel.loadPlaylist(it) }
                }
            )
        }

        // Main TV Content Stage
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 28.dp, vertical = 24.dp)
        ) {
            when (section) {
                TvSection.CHANNELS, TvSection.FAVORITES, TvSection.RECENTS -> {
                    val activePlaylistName = state.persisted.playlists
                        .find { it.id == state.persisted.activePlaylistId }?.name ?: "Canales"

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = when (section) {
                                    TvSection.FAVORITES -> "Canales Favoritos"
                                    TvSection.RECENTS -> "Vistos Recientemente"
                                    else -> activePlaylistName
                                },
                                color = LumenColors.TextPrimary,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${state.filteredChannels.size} canales disponibles · Usa las flechas y OK para reproducir",
                                color = LumenColors.TextSecondary,
                                fontSize = 13.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Category filter row (focusable pills)
                    if (state.categories.size > 1) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 4.dp)
                        ) {
                            item {
                                TvCategoryChip(
                                    label = "Todas (${state.allChannels.size})",
                                    selected = state.selectedCategory == null,
                                    onClick = { viewModel.selectCategory(null) }
                                )
                            }
                            items(state.categories) { (cat, count) ->
                                TvCategoryChip(
                                    label = "$cat ($count)",
                                    selected = state.selectedCategory == cat,
                                    onClick = { viewModel.selectCategory(cat) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    when {
                        state.isLoadingPlaylist -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator(color = LumenColors.Accent)
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text = "Cargando lista IPTV...",
                                        color = LumenColors.TextSecondary,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                        }

                        state.playlistError != null -> {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0x33F43F5E),
                                border = BorderStroke(1.dp, LumenColors.LiveRose.copy(alpha = 0.6f))
                            ) {
                                Text(
                                    text = state.playlistError ?: "Error",
                                    color = LumenColors.TextPrimary,
                                    modifier = Modifier.padding(18.dp),
                                    fontSize = 15.sp
                                )
                            }
                        }

                        state.filteredChannels.isEmpty() -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No hay canales en esta sección.",
                                    color = LumenColors.TextSecondary,
                                    fontSize = 16.sp
                                )
                            }
                        }

                        else -> {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 240.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(bottom = 24.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                itemsIndexed(
                                    items = state.filteredChannels,
                                    key = { _, ch -> ch.id }
                                ) { idx, ch ->
                                    TvChannelTile(
                                        channel = ch,
                                        indexNum = idx + 1,
                                        isFavorite = ch.url in state.persisted.favorites,
                                        onClick = { viewModel.playChannel(ch) }
                                    )
                                }
                            }
                        }
                    }
                }

                TvSection.PLAYLISTS -> {
                    Text(
                        text = "Listas M3U guardadas",
                        color = LumenColors.TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Selecciona una lista o añade una nueva desde el móvil con el código QR.",
                        color = LumenColors.TextSecondary,
                        fontSize = 13.5.sp
                    )
                    Spacer(modifier = Modifier.height(16.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvActionButton(
                            label = "Añadir desde móvil (QR)",
                            primary = true,
                            onClick = { section = TvSection.QR_UPLOAD }
                        )
                        TvActionButton(
                            label = "Escribir URL manualmente",
                            primary = false,
                            onClick = { showAddUrlDialog = true }
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.persisted.playlists, key = { it.id }) { pl ->
                            val isActive = pl.id == state.persisted.activePlaylistId
                            TvPlaylistRow(
                                name = pl.name,
                                subtitle = when (pl.type) {
                                    PlaylistType.DEMO -> "Lista integrada de prueba"
                                    PlaylistType.URL -> pl.source
                                    PlaylistType.LOCAL_FILE -> "Archivo local importado"
                                },
                                isActive = isActive,
                                canDelete = pl.type != PlaylistType.DEMO,
                                onSelect = {
                                    viewModel.loadPlaylist(pl.id)
                                    section = TvSection.CHANNELS
                                },
                                onDelete = { viewModel.deletePlaylist(pl.id) }
                            )
                        }
                    }
                }

                TvSection.QR_UPLOAD -> {
                    TvQrUploadPane(
                        onUrlReceived = { name, url ->
                            viewModel.addUrlPlaylist(name, url)
                            section = TvSection.CHANNELS
                        },
                        onFileReceived = { name, content ->
                            viewModel.addRawM3uContent(name, content)
                            section = TvSection.CHANNELS
                        }
                    )
                }
            }
        }
    }

    if (showAddUrlDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddUrlDialog = false },
            containerColor = LumenColors.Drawer,
            titleContentColor = LumenColors.TextPrimary,
            title = { Text("Añadir lista M3U por URL", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Nombre (opcional)") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LumenColors.Accent,
                            unfocusedBorderColor = LumenColors.HairlineStrong,
                            focusedTextColor = LumenColors.TextPrimary,
                            unfocusedTextColor = LumenColors.TextPrimary
                        )
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("URL http(s)://...m3u8") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LumenColors.Accent,
                            unfocusedBorderColor = LumenColors.HairlineStrong,
                            focusedTextColor = LumenColors.TextPrimary,
                            unfocusedTextColor = LumenColors.TextPrimary
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (url.trim().startsWith("http://") || url.trim().startsWith("https://")) {
                            viewModel.addUrlPlaylist(name, url)
                            showAddUrlDialog = false
                            section = TvSection.CHANNELS
                        }
                    }
                ) {
                    Text("Cargar", color = LumenColors.Accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddUrlDialog = false }) {
                    Text("Cancelar", color = LumenColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun TvQrUploadPane(
    onUrlReceived: (String, String) -> Unit,
    onFileReceived: (String, String) -> Unit
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var serverUrl by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val server = TvPlaylistServer(
            onUrlReceived = { name, url ->
                mainHandler.post { onUrlReceived(name, url) }
            },
            onRawContentReceived = { name, content ->
                mainHandler.post { onFileReceived(name, content) }
            }
        )
        serverUrl = runCatching { server.start() }.getOrNull()
        onDispose {
            server.stop()
        }
    }

    val qrBitmap = remember(serverUrl) {
        serverUrl?.let { generateQrImageBitmap(it, 360) }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = LumenColors.Drawer,
            border = BorderStroke(1.dp, LumenColors.HairlineStrong),
            modifier = Modifier.width(680.dp)
        ) {
            Row(
                modifier = Modifier.padding(30.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(210.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White)
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (qrBitmap != null) {
                        Image(
                            bitmap = qrBitmap,
                            contentDescription = "Código QR para cargar lista",
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = "Sin red Wi-Fi",
                            color = Color.Black,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Añade tu lista desde el móvil",
                        color = LumenColors.TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "1. Conecta tu móvil a la misma red Wi-Fi que la TV.\n" +
                            "2. Escanea este código QR con la cámara del móvil.\n" +
                            "3. Pega tu enlace M3U/M3U8 o sube el archivo: se cargará automáticamente aquí.",
                        color = LumenColors.TextSecondary,
                        fontSize = 14.sp,
                        lineHeight = 22.sp
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = LumenColors.Surface,
                        border = BorderStroke(1.dp, LumenColors.Accent.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = serverUrl ?: "Conecta la TV a una red Wi-Fi / Ethernet",
                            color = LumenColors.Accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvRailItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    accentColor: Color = LumenColors.Accent,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bg = when {
        focused -> LumenColors.Accent.copy(alpha = 0.22f)
        selected -> LumenColors.ActiveTint
        else -> Color.Transparent
    }
    val border = when {
        focused -> BorderStroke(2.dp, LumenColors.Accent)
        selected -> BorderStroke(1.dp, accentColor.copy(alpha = 0.5f))
        else -> BorderStroke(1.dp, Color.Transparent)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = border
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (focused || selected) accentColor else LumenColors.TextSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = label,
                color = if (focused || selected) LumenColors.TextPrimary else LumenColors.TextSecondary,
                fontSize = 14.sp,
                fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TvCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = when {
            focused -> LumenColors.Accent
            selected -> LumenColors.ActiveTint
            else -> LumenColors.Surface
        },
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused || selected) LumenColors.Accent else LumenColors.Hairline
        )
    ) {
        Text(
            text = label,
            color = when {
                focused -> LumenColors.Void
                selected -> LumenColors.Accent
                else -> LumenColors.TextPrimary
            },
            fontSize = 13.sp,
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun TvChannelTile(
    channel: Channel,
    indexNum: Int,
    isFavorite: Boolean,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (focused) LumenColors.SurfaceElevated else LumenColors.Surface,
        border = BorderStroke(
            width = if (focused) 2.5.dp else 1.dp,
            color = if (focused) LumenColors.Accent else LumenColors.Hairline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0A0E16)),
                contentAlignment = Alignment.Center
            ) {
                if (!channel.logo.isNullOrBlank()) {
                    SubcomposeAsyncImage(
                        model = channel.logo,
                        contentDescription = channel.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(5.dp),
                        error = {
                            Text(
                                text = channel.initials(),
                                color = LumenColors.Accent,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                    )
                } else {
                    Text(
                        text = channel.initials(),
                        color = LumenColors.Accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = channel.name,
                    color = if (focused) Color.White else LumenColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "${indexNum.toString().padStart(2, '0')} · ${channel.group}",
                    color = if (focused) LumenColors.Accent else LumenColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isFavorite) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = "Favorito",
                    tint = LumenColors.Gold,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun TvActionButton(
    label: String,
    primary: Boolean,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = when {
            focused -> Color(0xFF67D2FF)
            primary -> LumenColors.Accent
            else -> LumenColors.Surface
        },
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused || primary) LumenColors.Accent else LumenColors.HairlineStrong
        )
    ) {
        Text(
            text = label,
            color = if (focused || primary) LumenColors.Void else LumenColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun TvPlaylistRow(
    name: String,
    subtitle: String,
    isActive: Boolean,
    canDelete: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    var rowFocused by remember { mutableStateOf(false) }
    var delFocused by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { rowFocused = it.isFocused }
                .focusable()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onSelect),
            shape = RoundedCornerShape(12.dp),
            color = when {
                rowFocused -> LumenColors.SurfaceElevated
                isActive -> LumenColors.ActiveTint
                else -> LumenColors.Surface
            },
            border = BorderStroke(
                width = if (rowFocused) 2.dp else 1.dp,
                color = if (rowFocused || isActive) LumenColors.Accent else LumenColors.Hairline
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(
                    text = name,
                    color = LumenColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    color = LumenColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (canDelete) {
            Surface(
                modifier = Modifier
                    .size(48.dp)
                    .onFocusChanged { delFocused = it.isFocused }
                    .focusable()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onDelete),
                shape = RoundedCornerShape(12.dp),
                color = if (delFocused) LumenColors.LiveRose else LumenColors.Surface,
                border = BorderStroke(
                    width = if (delFocused) 2.dp else 1.dp,
                    color = if (delFocused) Color.White else LumenColors.Hairline
                )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Eliminar",
                        tint = if (delFocused) Color.White else LumenColors.LiveRose
                    )
                }
            }
        }
    }
}

private fun generateQrImageBitmap(text: String, sizePx: Int): ImageBitmap? {
    return runCatching {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (y in 0 until sizePx) {
            for (x in 0 until sizePx) {
                bmp.setPixel(
                    x,
                    y,
                    if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                )
            }
        }
        bmp.asImageBitmap()
    }.getOrNull()
}
