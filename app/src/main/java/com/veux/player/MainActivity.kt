package com.veuxplayer.app

import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class EpgMode { DAY, WEEK }
enum class CatalogTab { CHANNELS, CATEGORIES }
enum class ViewMode(val label: String) {
    LIST("Список"),
    TILE("Плитка"),
    GRID("Сетка");

    fun next(): ViewMode = when (this) {
        LIST -> TILE
        TILE -> GRID
        GRID -> LIST
    }
}

data class EpgProgram(
    val id: String,
    val title: String,
    val description: String,
    val startEpochMs: Long,
    val endEpochMs: Long
) {
    fun progressFraction(nowMs: Long = System.currentTimeMillis()): Float {
        val total = (endEpochMs - startEpochMs).coerceAtLeast(1L)
        return ((nowMs - startEpochMs).toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }
}

data class ChannelItem(
    val id: String,
    val number: Int,
    val name: String,
    val group: String,
    val logoUrl: String?,
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val epg: List<EpgProgram> = emptyList()
)

data class AudioBadge(
    val label: String,
    val channelsCount: Int,
    val isSurround: Boolean
)

class MainActivity : ComponentActivity() {

    private val updateManifestUrl = "https://example.com/veuxplayer/update.json"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val updater = AppUpdater(this, updateManifestUrl)

        setContent {
            VeuxMaterialYouTheme {
                VeuxPlayerScreen(
                    updater = updater,
                    onExitApp = { finish() }
                )
            }
        }
    }
}

@Composable
private fun VeuxMaterialYouTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> darkColorScheme()
        else -> lightColorScheme()
    }

    MaterialTheme(colorScheme = colorScheme, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VeuxPlayerScreen(
    updater: AppUpdater,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val prefs = remember { context.getSharedPreferences("veux_iptv_prefs", Context.MODE_PRIVATE) }
    var playlistUrl by remember {
        mutableStateOf(prefs.getString("playlist_url", "https://iptv-org.github.io/iptv/index.m3u") ?: "")
    }

    val playlistLoader = remember { IptvPlaylistLoader(context) }
    var allChannels by remember { mutableStateOf<List<ChannelItem>>(emptyList()) }
    var activeTab by remember { mutableStateOf(CatalogTab.CATEGORIES) }
    var viewMode by remember { mutableStateOf(ViewMode.LIST) }
    var selectedGroup by remember { mutableStateOf("Все") }
    var searchQuery by remember { mutableStateOf("") }
    var isLoadingPlaylist by remember { mutableStateOf(false) }
    var playlistError by remember { mutableStateOf<String?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }

    var isFullscreen by remember { mutableStateOf(false) }
    var showDrawer by remember { mutableStateOf(false) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var pipEnabled by remember { mutableStateOf(true) }
    var menuExpanded by remember { mutableStateOf(false) }

    var clockText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val formatter = DateTimeFormatter.ofPattern("HH:mm")
        while (true) {
            clockText = LocalTime.now().format(formatter)
            delay(15_000L)
        }
    }

    val shelves = remember(allChannels) {
        allChannels.groupBy { it.group.ifBlank { "Без группы" } }
    }

    val visibleChannels = remember(allChannels, selectedGroup, searchQuery) {
        allChannels.filter { ch ->
            val groupMatch = selectedGroup == "Все" || ch.group == selectedGroup
            val queryMatch = searchQuery.isBlank() ||
                ch.name.contains(searchQuery, ignoreCase = true) ||
                ch.number.toString() == searchQuery.trim()
            groupMatch && queryMatch
        }
    }

    var activeChannelIndex by remember { mutableIntStateOf(0) }
    var epgMode by remember { mutableStateOf(EpgMode.DAY) }
    var selectedProgram by remember { mutableStateOf<EpgProgram?>(null) }

    var showExitDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showPlaylistDialog by remember { mutableStateOf(false) }
    var updateInterval by remember { mutableStateOf(UpdaterPrefs.getInterval(context)) }
    var pendingRelease by remember { mutableStateOf<ReleaseInfo?>(null) }

    var isPlaying by remember { mutableStateOf(true) }
    var audioBadge by remember { mutableStateOf(AudioBadge("Stereo", 2, false)) }

    val httpDataSourceFactory = remember {
        DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(20_000)
    }

    val exoPlayer = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpDataSourceFactory))
            .build()
            .apply { playWhenReady = true }
    }

    fun playChannel(channel: ChannelItem, openFullscreen: Boolean = isFullscreen) {
        playbackError = null
        isFullscreen = openFullscreen
        val headers = channel.headers.ifEmpty { mapOf("User-Agent" to "VeuxPlayer/1.0 (Android)") }
        httpDataSourceFactory.setDefaultRequestProperties(headers)
        exoPlayer.setMediaItem(MediaItem.fromUri(channel.streamUrl))
        exoPlayer.prepare()
        exoPlayer.play()
    }

    fun switchChannel(newIndex: Int) {
        if (visibleChannels.isEmpty()) return
        val wrapped = ((newIndex % visibleChannels.size) + visibleChannels.size) % visibleChannels.size
        activeChannelIndex = wrapped
        playChannel(visibleChannels[wrapped], openFullscreen = true)
    }

    suspend fun loadPlaylist(url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) {
            playlistError = "Укажите ссылку на M3U-плейлист"
            return
        }
        isLoadingPlaylist = true
        playlistError = null
        prefs.edit().putString("playlist_url", cleanUrl).apply()
        try {
            val loaded = playlistLoader.loadFromUrl(cleanUrl, useCacheOnError = true)
            val mapped = loaded.mapIndexed { idx, ch ->
                ChannelItem(
                    id = ch.id,
                    number = if (ch.number > 0) ch.number else idx + 1,
                    name = ch.name,
                    group = ch.group.ifBlank { "Без группы" },
                    logoUrl = ch.logoUrl,
                    streamUrl = ch.streamUrl,
                    headers = ch.headers
                )
            }
            allChannels = mapped
            selectedGroup = "Все"
            activeChannelIndex = 0
            if (mapped.isEmpty()) {
                playlistError = "Плейлист пуст или не содержит потоков"
            }
        } catch (e: Exception) {
            playlistError = e.message ?: "Ошибка загрузки плейлиста"
        } finally {
            isLoadingPlaylist = false
        }
    }

    LaunchedEffect(Unit) {
        loadPlaylist(playlistUrl)
        updater.checkForUpdate(force = false)
            .onSuccess { release -> pendingRelease = release }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onTracksChanged(tracks: Tracks) {
                audioBadge = detectAudioBadge(tracks)
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.errorCodeName
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    BackHandler {
        when {
            showDrawer -> showDrawer = false
            isFullscreen -> isFullscreen = false
            else -> showExitDialog = true
        }
    }

    val currentChannel = visibleChannels.getOrNull(activeChannelIndex) ?: allChannels.firstOrNull()
    val filteredEpg = remember(currentChannel, epgMode) {
        val ch = currentChannel ?: return@remember emptyList()
        val now = System.currentTimeMillis()
        val windowMs = if (epgMode == EpgMode.DAY) 24L * 60L * 60L * 1000L else 7L * 24L * 60L * 60L * 1000L
        ch.epg.filter { it.endEpochMs >= now - 2 * 60 * 60 * 1000L && it.startEpochMs <= now + windowMs }
    }

    if (isFullscreen && currentChannel != null) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false
                        this.resizeMode = resizeMode
                    }
                },
                update = { view -> view.resizeMode = resizeMode },
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { showDrawer = !showDrawer }
            )

            // Верхний оверлей
            Surface(
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!currentChannel.logoUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = currentChannel.logoUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${currentChannel.number}. ${currentChannel.name}",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = filteredEpg.firstOrNull()?.title ?: currentChannel.group,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    AssistChip(
                        onClick = { pipEnabled = !pipEnabled },
                        label = { Text(if (pipEnabled) "PiP ON" else "PiP OFF") },
                        leadingIcon = { Icon(Icons.Default.PictureInPictureAlt, contentDescription = null) }
                    )
                    AssistChip(
                        onClick = {
                            resizeMode = if (resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            } else {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                        },
                        label = {
                            Text(if (resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT) "FIT" else "FILL")
                        },
                        leadingIcon = { Icon(Icons.Default.AspectRatio, contentDescription = null) }
                    )
                    IconButton(onClick = { isFullscreen = false }) {
                        Icon(Icons.Default.FullscreenExit, contentDescription = "Свернуть")
                    }
                }
            }

            // Боковой ТВ-ящик каналов
            if (showDrawer) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(300.dp)
                        .align(Alignment.CenterStart)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("Каналы в эфире", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            itemsIndexed(visibleChannels) { index, ch ->
                                Card(
                                    onClick = {
                                        activeChannelIndex = index
                                        showDrawer = false
                                        playChannel(ch, openFullscreen = true)
                                    },
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (index == activeChannelIndex) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        }
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("${ch.number}.", fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.width(8.dp))
                                        Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Нижняя панель переключения
            Surface(
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(onClick = { switchChannel(activeChannelIndex - 1) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Назад")
                    }
                    Spacer(Modifier.width(12.dp))
                    IconButton(onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() }) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Пауза/Пуск"
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Button(onClick = { switchChannel(activeChannelIndex + 1) }) {
                        Text("Вперёд")
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
                    }
                }
            }

            playbackError?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Text("Ошибка потока: $err", modifier = Modifier.padding(14.dp))
                }
            }
        }
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Tv, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("VeuxPlayer", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = {
                    Text(clockText, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 6.dp))
                    AssistChip(onClick = { viewMode = viewMode.next() }, label = { Text(viewMode.label) })
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Меню")
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Плейлист M3U") },
                                onClick = { menuExpanded = false; showPlaylistDialog = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Обновить плейлист") },
                                onClick = { menuExpanded = false; scope.launch { loadPlaylist(playlistUrl) } }
                            )
                            DropdownMenuItem(
                                text = { Text("Настройки") },
                                leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                onClick = { menuExpanded = false; showSettingsSheet = true }
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = activeTab == CatalogTab.CHANNELS,
                    onClick = { activeTab = CatalogTab.CHANNELS },
                    label = { Text("Каналы") },
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = activeTab == CatalogTab.CATEGORIES,
                    onClick = { activeTab = CatalogTab.CATEGORIES },
                    label = { Text("Категории") },
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                label = { Text("Поиск канала или номера") }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isLoadingPlaylist) "Загрузка плейлиста..."
                    else playlistError ?: "Каналов: ${visibleChannels.size} • ${audioBadge.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (playlistError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isLoadingPlaylist) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }

            if (activeTab == CatalogTab.CATEGORIES) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(shelves.entries.toList(), key = { it.key }) { (groupName, channelsInGroup) ->
                        val filtered = if (searchQuery.isBlank()) channelsInGroup else {
                            channelsInGroup.filter {
                                it.name.contains(searchQuery, ignoreCase = true) ||
                                    it.number.toString() == searchQuery.trim()
                            }
                        }
                        if (filtered.isEmpty()) return@items

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(groupName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                TextButton(onClick = {
                                    selectedGroup = groupName
                                    activeTab = CatalogTab.CHANNELS
                                }) {
                                    Text("Список каналов")
                                }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(filtered) { _, ch ->
                                    ChannelShelfCard(
                                        channel = ch,
                                        onClick = {
                                            val globalIdx = visibleChannels.indexOfFirst { it.id == ch.id }.coerceAtLeast(0)
                                            activeChannelIndex = globalIdx
                                            playChannel(ch, openFullscreen = true)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Все") + shelves.keys.toList()) { group ->
                        FilterChip(
                            selected = selectedGroup == group,
                            onClick = { selectedGroup = group },
                            label = { Text(group) }
                        )
                    }
                }

                when (viewMode) {
                    ViewMode.LIST -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(visibleChannels, key = { _, ch -> ch.id }) { idx, ch ->
                            Card(
                                onClick = {
                                    activeChannelIndex = idx
                                    playChannel(ch, openFullscreen = true)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AsyncImage(
                                        model = ch.logoUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(44.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${ch.number}. ${ch.name}", fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text(ch.group, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    ViewMode.TILE, ViewMode.GRID -> LazyVerticalGrid(
                        columns = GridCells.Fixed(if (viewMode == ViewMode.TILE) 2 else 3),
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(visibleChannels, key = { _, ch -> ch.id }) { idx, ch ->
                            ChannelShelfCard(
                                channel = ch,
                                onClick = {
                                    activeChannelIndex = idx
                                    playChannel(ch, openFullscreen = true)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPlaylistDialog) {
        var draftUrl by remember(playlistUrl) { mutableStateOf(playlistUrl) }
        AlertDialog(
            onDismissRequest = { showPlaylistDialog = false },
            title = { Text("Плейлист M3U / M3U8") },
            text = {
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("URL плейлиста") }
                )
            },
            confirmButton = {
                Button(onClick = {
                    playlistUrl = draftUrl
                    showPlaylistDialog = false
                    scope.launch { loadPlaylist(draftUrl) }
                }) { Text("Загрузить") }
            },
            dismissButton = { TextButton(onClick = { showPlaylistDialog = false }) { Text("Отмена") } }
        )
    }

    selectedProgram?.let { program ->
        AlertDialog(
            onDismissRequest = { selectedProgram = null },
            title = { Text(program.title) },
            text = {
                Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Text("${formatDateTime(program.startEpochMs)} – ${formatTime(program.endEpochMs)}")
                    Spacer(Modifier.height(6.dp))
                    Text(program.description.ifBlank { "Описание отсутствует." })
                }
            },
            confirmButton = { TextButton(onClick = { selectedProgram = null }) { Text("Закрыть") } }
        )
    }

    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text("Выйти из VeuxPlayer?") },
            text = { Text("Воспроизведение будет остановлено.") },
            confirmButton = {
                Button(onClick = { showExitDialog = false; onExitApp() }) { Text("Выйти") }
            },
            dismissButton = { TextButton(onClick = { showExitDialog = false }) { Text("Отмена") } }
        )
    }

    pendingRelease?.let { release ->
        AlertDialog(
            onDismissRequest = { pendingRelease = null },
            title = { Text("Доступно обновление ${release.versionName}") },
            text = { Text(release.changelog) },
            confirmButton = {
                Button(onClick = {
                    updater.enqueueDownload(release)
                    pendingRelease = null
                    scope.launch { snackbarHostState.showSnackbar("Загрузка обновления запущена") }
                }) { Text("Скачать") }
            },
            dismissButton = { TextButton(onClick = { pendingRelease = null }) { Text("Позже") } }
        )
    }

    if (showSettingsSheet) {
        ModalBottomSheet(onDismissRequest = { showSettingsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Период автообновлений", style = MaterialTheme.typography.titleMedium)
                UpdateInterval.entries.forEach { interval ->
                    FilterChip(
                        selected = updateInterval == interval,
                        onClick = {
                            updateInterval = interval
                            UpdaterPrefs.setInterval(context, interval)
                        },
                        label = { Text(interval.label) }
                    )
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            updater.checkForUpdate(force = true)
                                .onSuccess { release ->
                                    if (release != null) {
                                        pendingRelease = release
                                        showSettingsSheet = false
                                    } else {
                                        snackbarHostState.showSnackbar("Установлена актуальная версия")
                                    }
                                }
                                .onFailure { snackbarHostState.showSnackbar("Не удалось проверить обновления") }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Проверить сейчас") }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ChannelShelfCard(
    channel: ChannelItem,
    onClick: () -> Unit
) {
    val currentProgram = channel.epg.firstOrNull()
    Card(
        onClick = onClick,
        modifier = Modifier.width(152.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = channel.logoUrl,
                    contentDescription = channel.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                )
                if (currentProgram != null) {
                    LinearProgressIndicator(
                        progress = { currentProgram.progressFraction() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.BottomCenter)
                    )
                }
            }
            Text(
                text = "${channel.number}. ${channel.name}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
            Text(
                text = currentProgram?.title ?: channel.group,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
            )
        }
    }
}

private fun detectAudioBadge(tracks: Tracks): AudioBadge {
    var maxChannels = 2
    var mimeSample = ""

    for (group in tracks.groups) {
        if (group.type == C.TRACK_TYPE_AUDIO && group.isSelected) {
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                if (format.channelCount > maxChannels) maxChannels = format.channelCount
                mimeSample = format.sampleMimeType.orEmpty()
            }
        }
    }

    return when {
        mimeSample.contains("eac3-joc", ignoreCase = true) -> AudioBadge("Atmos", maxChannels, true)
        maxChannels >= 6 -> AudioBadge("Surround", maxChannels, true)
        else -> AudioBadge("Stereo", 2, false)
    }
}

private fun formatTime(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

private fun formatDateTime(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))
