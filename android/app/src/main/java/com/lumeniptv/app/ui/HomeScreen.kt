package com.lumeniptv.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lumeniptv.app.data.NavTab
import com.lumeniptv.app.data.PlaylistType
import com.lumeniptv.app.ui.components.ChannelCard
import com.lumeniptv.app.ui.player.IptvPlayerScreen
import com.lumeniptv.app.ui.theme.LumenColors
import com.lumeniptv.app.viewmodel.MainViewModel

@Composable
fun LumenRootScreen(
    viewModel: MainViewModel,
    isInPipMode: Boolean = false
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showAddUrlDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showPlaylistMenu by remember { mutableStateOf(false) }
    var showCategoryMenu by remember { mutableStateOf(false) }

    val m3uFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalM3u(uri)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    // Full-screen Cinema Player when a channel is active
    val activeChannel = state.activeChannel
    if (activeChannel != null) {
        IptvPlayerScreen(
            channel = activeChannel,
            isFavorite = activeChannel.url in state.persisted.favorites,
            aspectRatio = state.persisted.aspectRatio,
            bufferMs = state.persisted.bufferMs,
            isTvMode = false,
            isInPipMode = isInPipMode,
            onBack = { viewModel.closePlayer() },
            onPrevChannel = { viewModel.playRelativeChannel(-1) },
            onNextChannel = { viewModel.playRelativeChannel(1) },
            onToggleFavorite = { viewModel.toggleFavorite(activeChannel.url) },
            onAspectRatioChange = { viewModel.setAspectRatio(it) }
        )
        return
    }

    Scaffold(
        containerColor = LumenColors.Void,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar(
                containerColor = LumenColors.Rail,
                contentColor = LumenColors.TextPrimary,
                tonalElevation = 0.dp,
                modifier = Modifier.navigationBarsPadding()
            ) {
                NavTab.entries.forEach { tab ->
                    val selected = state.selectedTab == tab
                    val icon = when (tab) {
                        NavTab.ALL -> Icons.Filled.LiveTv
                        NavTab.FAVORITES -> Icons.Filled.Star
                        NavTab.RECENTS -> Icons.Filled.History
                    }
                    NavigationBarItem(
                        selected = selected,
                        onClick = { viewModel.selectTab(tab) },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label, fontSize = 11.5.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = if (tab == NavTab.FAVORITES) LumenColors.Gold else LumenColors.Accent,
                            selectedTextColor = if (tab == NavTab.FAVORITES) LumenColors.Gold else LumenColors.Accent,
                            unselectedIconColor = LumenColors.TextSecondary,
                            unselectedTextColor = LumenColors.TextSecondary,
                            indicatorColor = LumenColors.ActiveTint
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .padding(horizontal = 14.dp)
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            // Top Brand & Quick Actions Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Brand Emblem
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(LumenColors.Accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = LumenColors.Void,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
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
                        text = "${state.filteredChannels.size} canales",
                        color = LumenColors.TextDim,
                        fontSize = 11.5.sp
                    )
                }

                IconButton(onClick = { showAddUrlDialog = true }) {
                    Icon(
                        Icons.Filled.AddLink,
                        contentDescription = "Añadir URL M3U",
                        tint = LumenColors.Accent
                    )
                }
                IconButton(onClick = { m3uFilePicker.launch(arrayOf("*/*")) }) {
                    Icon(
                        Icons.Filled.FolderOpen,
                        contentDescription = "Abrir M3U local",
                        tint = LumenColors.TextPrimary
                    )
                }
                IconButton(onClick = {
                    state.persisted.activePlaylistId?.let { viewModel.loadPlaylist(it) }
                }) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = "Recargar lista",
                        tint = LumenColors.TextSecondary
                    )
                }
                IconButton(onClick = { showSettingsDialog = true }) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = "Ajustes",
                        tint = LumenColors.TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Playlist + Category Selector Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val activePlaylistName = state.persisted.playlists
                    .find { it.id == state.persisted.activePlaylistId }?.name ?: "Lista"

                Box(modifier = Modifier.weight(1f)) {
                    SelectorPill(
                        label = activePlaylistName,
                        highlighted = false,
                        onClick = { showPlaylistMenu = true }
                    )
                    DropdownMenu(
                        expanded = showPlaylistMenu,
                        onDismissRequest = { showPlaylistMenu = false },
                        containerColor = LumenColors.Drawer
                    ) {
                        state.persisted.playlists.forEach { pl ->
                            val tag = when (pl.type) {
                                PlaylistType.DEMO -> "[Demo] "
                                PlaylistType.URL -> "[URL] "
                                PlaylistType.LOCAL_FILE -> "[M3U] "
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "$tag${pl.name}",
                                        color = if (pl.id == state.persisted.activePlaylistId) {
                                            LumenColors.Accent
                                        } else {
                                            LumenColors.TextPrimary
                                        }
                                    )
                                },
                                onClick = {
                                    showPlaylistMenu = false
                                    viewModel.loadPlaylist(pl.id)
                                }
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    val catText = state.selectedCategory ?: "Categorías (${state.categories.size})"
                    SelectorPill(
                        label = catText,
                        highlighted = state.selectedCategory != null,
                        onClick = { showCategoryMenu = true }
                    )
                    DropdownMenu(
                        expanded = showCategoryMenu,
                        onDismissRequest = { showCategoryMenu = false },
                        containerColor = LumenColors.Drawer
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Todas (${state.allChannels.size})",
                                    color = if (state.selectedCategory == null) {
                                        LumenColors.Accent
                                    } else {
                                        LumenColors.TextPrimary
                                    }
                                )
                            },
                            onClick = {
                                showCategoryMenu = false
                                viewModel.selectCategory(null)
                            }
                        )
                        state.categories.forEach { (cat, count) ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "$cat ($count)",
                                        color = if (state.selectedCategory == cat) {
                                            LumenColors.Accent
                                        } else {
                                            LumenColors.TextPrimary
                                        }
                                    )
                                },
                                onClick = {
                                    showCategoryMenu = false
                                    viewModel.selectCategory(cat)
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Compact Cinema Glass Search Pill
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp),
                shape = RoundedCornerShape(11.dp),
                color = LumenColors.Surface,
                border = BorderStroke(1.dp, LumenColors.Hairline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = LumenColors.TextDim,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (state.searchQuery.isEmpty()) {
                            Text(
                                text = "Buscar canal o categoría...",
                                color = LumenColors.TextDim,
                                fontSize = 13.5.sp
                            )
                        }
                        BasicTextField(
                            value = state.searchQuery,
                            onValueChange = { viewModel.updateSearch(it) },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = LumenColors.TextPrimary,
                                fontSize = 13.5.sp
                            ),
                            cursorBrush = SolidColor(LumenColors.Accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.updateSearch("") },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Limpiar",
                                tint = LumenColors.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Main Content Area
            when {
                state.isLoadingPlaylist -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = LumenColors.Accent)
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Cargando lista IPTV...", color = LumenColors.TextSecondary)
                        }
                    }
                }

                state.playlistError != null -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = LumenColors.LiveRose.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, LumenColors.LiveRose.copy(alpha = 0.45f))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                "Error al cargar la lista",
                                color = LumenColors.LiveRose,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                state.playlistError ?: "",
                                color = LumenColors.TextPrimary,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                state.filteredChannels.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = when (state.selectedTab) {
                                NavTab.FAVORITES -> "No tienes favoritos todavía.\nPulsa la estrella en cualquier canal."
                                NavTab.RECENTS -> "Tu historial reciente aparecerá aquí."
                                NavTab.ALL -> "No hay canales que coincidan con el filtro."
                            },
                            color = LumenColors.TextSecondary,
                            fontSize = 14.sp
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(
                            items = state.filteredChannels,
                            key = { _, ch -> ch.id }
                        ) { idx, ch ->
                            ChannelCard(
                                channel = ch,
                                indexNumber = idx + 1,
                                isActive = false,
                                isFavorite = ch.url in state.persisted.favorites,
                                onClick = { viewModel.playChannel(ch) },
                                onToggleFavorite = { viewModel.toggleFavorite(ch.url) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddUrlDialog) {
        AddUrlPlaylistDialog(
            onDismiss = { showAddUrlDialog = false },
            onConfirm = { name, url ->
                viewModel.addUrlPlaylist(name, url)
                showAddUrlDialog = false
            }
        )
    }

    if (showSettingsDialog) {
        val clipboard = LocalClipboardManager.current
        SettingsDialog(
            playlists = state.persisted.playlists,
            bufferMs = state.persisted.bufferMs,
            onSelectBuffer = { viewModel.setBufferMs(it) },
            onCopySource = { name, source ->
                clipboard.setText(AnnotatedString(source))
                viewModel.showMessage("Enlace de «$name» copiado")
            },
            onDeletePlaylist = { viewModel.deletePlaylist(it) },
            onDismiss = { showSettingsDialog = false }
        )
    }
}

@Composable
private fun SelectorPill(
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) LumenColors.ActiveTint else LumenColors.Surface,
        border = BorderStroke(
            1.dp,
            if (highlighted) LumenColors.Accent.copy(alpha = 0.5f) else LumenColors.Hairline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = if (highlighted) LumenColors.Accent else LumenColors.TextPrimary,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = LumenColors.TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun AddUrlPlaylistDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    val valid = url.trim().startsWith("http://") || url.trim().startsWith("https://")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LumenColors.Drawer,
        title = {
            Text(
                "Añadir lista IPTV por URL",
                color = LumenColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre (opcional)") },
                    placeholder = { Text("Ej: TDT España") },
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
                    label = { Text("URL M3U / M3U8") },
                    placeholder = { Text("https://ejemplo.com/lista.m3u8") },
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
            Button(
                onClick = { onConfirm(name, url) },
                enabled = valid,
                colors = ButtonDefaults.buttonColors(
                    containerColor = LumenColors.Accent,
                    contentColor = LumenColors.Void
                )
            ) {
                Text("Cargar lista", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = LumenColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun SettingsDialog(
    playlists: List<com.lumeniptv.app.data.SavedPlaylist>,
    bufferMs: Int,
    onSelectBuffer: (Int) -> Unit,
    onCopySource: (String, String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LumenColors.Drawer,
        title = {
            Text(
                "Ajustes",
                color = LumenColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Búfer de red", color = LumenColors.TextSecondary, fontSize = 12.5.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1500 to "1.5s", 2500 to "2.5s", 5000 to "5.0s").forEach { (ms, lbl) ->
                        val sel = bufferMs == ms
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelectBuffer(ms) },
                            shape = RoundedCornerShape(8.dp),
                            color = if (sel) LumenColors.Accent else LumenColors.Surface
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    lbl,
                                    color = if (sel) LumenColors.Void else LumenColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = LumenColors.Hairline)
                Text("Listas guardadas", color = LumenColors.TextSecondary, fontSize = 12.5.sp)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    playlists.forEach { pl ->
                        val subtitle = when (pl.type) {
                            PlaylistType.DEMO -> "Lista de prueba integrada"
                            PlaylistType.URL -> pl.source
                            PlaylistType.LOCAL_FILE -> "Archivo M3U importado"
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = LumenColors.Surface,
                            border = BorderStroke(1.dp, LumenColors.Hairline)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        pl.name,
                                        color = LumenColors.TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (pl.type == PlaylistType.URL && pl.source.isNotBlank()) {
                                            IconButton(
                                                onClick = { onCopySource(pl.name, pl.source) },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    Icons.Filled.ContentCopy,
                                                    contentDescription = "Copiar enlace",
                                                    tint = LumenColors.Accent,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                        if (pl.type != PlaylistType.DEMO) {
                                            IconButton(
                                                onClick = { onDeletePlaylist(pl.id) },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    Icons.Filled.Delete,
                                                    contentDescription = "Eliminar",
                                                    tint = LumenColors.LiveRose,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = subtitle,
                                    color = LumenColors.TextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cerrar", color = LumenColors.Accent)
            }
        }
    )
}
